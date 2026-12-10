package com.courier.modules.auth.application;

import com.courier.modules.auth.domain.LoginEventType;
import com.courier.modules.auth.domain.LoginFailureReason;
import com.courier.modules.auth.domain.LoginHistory;
import com.courier.modules.auth.domain.LoginHistoryRepository;
import com.courier.modules.auth.domain.User;
import com.courier.modules.auth.domain.UserRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.useragent.UserAgentParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Brute-force defence and the login audit trail.
 *
 * <p>Two independent mechanisms, on purpose:
 * <ul>
 *   <li><b>Account lock</b> — after N consecutive failures the account locks for a
 *       window. Protects one account from targeted guessing.</li>
 *   <li><b>Email+IP throttle</b> — counts recent failures in {@code login_history}.
 *       Protects the endpoint from being used as an oracle and from spraying.</li>
 * </ul>
 *
 * <p>Keeping them separate matters: if only the account lock existed, an attacker
 * could cheaply deny service to any user whose email they know. The throttle is
 * keyed by IP as well, so the attacker rate-limits themselves first.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginAttemptService {

    private final LoginHistoryRepository loginHistoryRepository;
    private final UserRepository userRepository;
    private final AuthProperties properties;
    private final AuditService auditService;

    /**
     * @throws BusinessRuleException with {@link ErrorCode#RATE_LIMIT_EXCEEDED} when
     *         this email+IP pair has failed too often recently
     */
    @Transactional(readOnly = true)
    public void assertNotThrottled(String email, String ipAddress) {
        if (ipAddress == null) {
            return;
        }
        Instant since = Instant.now().minus(properties.getThrottleWindow());
        // An admin's "Reset sign-in attempts" on this user: failures before it no longer count.
        UUID companyId = CompanyContext.getCompanyId().orElse(null);
        if (companyId != null && email != null) {
            Instant resetAt = userRepository.findLoginFailuresResetAt(email, companyId).orElse(null);
            if (resetAt != null && resetAt.isAfter(since)) {
                since = resetAt;
            }
        }
        long failures = loginHistoryRepository.countRecentFailures(email, ipAddress, since);

        if (failures >= properties.getThrottleMaxAttempts()) {
            log.warn("Login throttled for {} from {} — {} failures in the last {}",
                    email, ipAddress, failures, properties.getThrottleWindow());
            throw new BusinessRuleException(ErrorCode.RATE_LIMIT_EXCEEDED,
                    "Too many failed sign-in attempts. Try again later.");
        }
    }

    /**
     * Records a failure and, when the user is known, advances the lock counter.
     *
     * <p>{@code REQUIRES_NEW} so the record survives the rollback of the failed
     * login transaction — otherwise every failed attempt would erase its own
     * evidence, and the throttle would never trigger.
     *
     * <p>Takes a {@code userId}, not a {@code User} — re-fetches its own copy in
     * this (new) persistence context rather than mutating one the caller may have
     * loaded in {@code AuthService.login}'s own, still-active transaction. Found via
     * a k6 load test hammering {@link #recordSuccess}'s identical shape: mutating a
     * caller-owned entity from inside a {@code REQUIRES_NEW} transaction makes the
     * caller's own persistence context see it as dirty too, so it gets flushed a
     * <em>second</em> time at the caller's own commit — racing this transaction's
     * already-committed update of the exact same row.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID companyId,
                              UUID userId,
                              String attemptedEmail,
                              LoginFailureReason reason,
                              String ipAddress,
                              String userAgent) {

        UserAgentParser.Parsed agent = UserAgentParser.parse(userAgent);
        loginHistoryRepository.save(LoginHistory.builder()
                .userId(userId)
                .attemptedEmail(attemptedEmail)
                .success(false)
                .failureReason(reason)
                .eventType(LoginEventType.LOGIN_FAILED)
                .ipAddress(ipAddress)
                .userAgent(userAgent)
                .device(agent.device())
                .browser(agent.browser())
                .os(agent.os())
                .occurredAt(Instant.now())
                .build());

        if (userId != null && reason == LoginFailureReason.BAD_PASSWORD) {
            userRepository.findById(userId).ifPresent(user -> {
                boolean wasLocked = user.isTemporarilyLocked();
                user.registerFailedAttempt(properties.getLockoutThreshold(), properties.getLockoutDuration());
                userRepository.save(user);

                if (!wasLocked && user.isTemporarilyLocked()) {
                    log.warn("Account {} locked until {} after {} failed attempts",
                            user.getId(), user.getLockedUntil(), user.getFailedAttempts());
                    auditService.record(AuditAction.ACCOUNT_LOCKED, "User", user.getId(),
                            Map.of("failedAttempts", user.getFailedAttempts(),
                                    "lockedUntil", String.valueOf(user.getLockedUntil()),
                                    "ipAddress", String.valueOf(ipAddress)));
                }
            });
        }

        Map<String, Object> details = new HashMap<>();
        details.put("reason", reason.name());
        details.put("email", attemptedEmail);
        details.put("ipAddress", ipAddress);
        auditService.record(AuditAction.LOGIN_FAILURE, "User", userId, details, false);
    }

    /**
     * Records the successful attempt and clears the failure counters.
     *
     * <p>{@code REQUIRES_NEW} (not just {@code @Transactional}) so this flushes and
     * commits <em>before</em> returning to {@code AuthService.login} — that method is
     * itself {@code @Transactional}, and without an isolated commit here a lost
     * optimistic-lock race (or a genuine InnoDB deadlock — two concurrent logins to
     * the same account both updating {@code last_login_at}/{@code failed_attempts})
     * would only surface at {@code login}'s own outer commit, too late for its own
     * try/catch around this call to do anything about it. Takes a {@code userId},
     * not a {@code User}, for the same caller-owned-entity reason {@link
     * #recordFailure} does.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(UUID userId, UUID sessionId, String ipAddress, String userAgent) {
        User user = userRepository.findById(userId).orElseThrow();
        boolean wasLocked = user.getLockedUntil() != null;

        user.registerSuccessfulLogin(ipAddress);
        userRepository.save(user);

        UserAgentParser.Parsed agent = UserAgentParser.parse(userAgent);
        loginHistoryRepository.save(LoginHistory.builder()
                .userId(user.getId())
                .attemptedEmail(user.getEmail())
                .success(true)
                .eventType(LoginEventType.LOGIN_SUCCESS)
                .sessionId(sessionId)
                .ipAddress(ipAddress)
                .userAgent(userAgent)
                .device(agent.device())
                .browser(agent.browser())
                .os(agent.os())
                .occurredAt(Instant.now())
                .build());

        if (wasLocked) {
            // The lock had lapsed and a valid password arrived: the account is
            // effectively unlocked, which is worth its own audit line.
            auditService.record(AuditAction.ACCOUNT_UNLOCKED, "User", user.getId(),
                    Map.of("trigger", "SUCCESSFUL_LOGIN_AFTER_LOCK_EXPIRY"));
        }

        auditService.record(AuditAction.LOGIN_SUCCESS, "User", user.getId(),
                Map.of("sessionId", String.valueOf(sessionId), "ipAddress", String.valueOf(ipAddress)));
    }

    /**
     * Records a LOGOUT event and, best-effort, closes out the session's own
     * LOGIN_SUCCESS row's {@code logoutAt}. {@code REQUIRES_NEW} for the same reason
     * {@link #recordSuccess} is: this must not be lost if the caller's own logout
     * transaction rolls back for an unrelated reason downstream.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordLogout(UUID userId, String email, UUID sessionId, String ipAddress, String userAgent) {
        recordSessionEnd(LoginEventType.LOGOUT, userId, email, sessionId, ipAddress, userAgent);
        auditService.record(AuditAction.LOGOUT, "User", userId, Map.of("sessionId", String.valueOf(sessionId)));
    }

    /**
     * Records a SESSION_EXPIRED event — a refresh was attempted against a session that
     * is no longer active (past its TTL, or revoked). See {@code AuthService#refresh}
     * for the one call site: the natural point this is discovered.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSessionExpired(UUID userId, String email, UUID sessionId, String ipAddress, String userAgent) {
        recordSessionEnd(LoginEventType.SESSION_EXPIRED, userId, email, sessionId, ipAddress, userAgent);
        auditService.record(AuditAction.SESSION_EXPIRED, "User", userId, Map.of("sessionId", String.valueOf(sessionId)));
    }

    private void recordSessionEnd(LoginEventType eventType, UUID userId, String email, UUID sessionId,
                                  String ipAddress, String userAgent) {
        UserAgentParser.Parsed agent = UserAgentParser.parse(userAgent);
        Instant now = Instant.now();

        loginHistoryRepository.save(LoginHistory.builder()
                .userId(userId)
                .attemptedEmail(email)
                .success(eventType == LoginEventType.LOGOUT)
                .eventType(eventType)
                .sessionId(sessionId)
                .ipAddress(ipAddress)
                .userAgent(userAgent)
                .device(agent.device())
                .browser(agent.browser())
                .os(agent.os())
                .occurredAt(now)
                .build());

        if (sessionId != null) {
            loginHistoryRepository.findFirstByUserIdAndSessionIdAndEventTypeOrderByOccurredAtDesc(
                            userId, sessionId, LoginEventType.LOGIN_SUCCESS)
                    .ifPresent(original -> {
                        original.setLogoutAt(now);
                        loginHistoryRepository.save(original);
                    });
        }
    }
}
