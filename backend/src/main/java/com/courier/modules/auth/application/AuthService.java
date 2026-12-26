package com.courier.modules.auth.application;

import com.courier.modules.auth.application.port.BranchDirectoryPort;
import com.courier.modules.auth.application.port.CompanyDirectoryPort;
import com.courier.modules.auth.application.port.UserPermissionsPort;
import com.courier.modules.auth.domain.LoginFailureReason;
import com.courier.modules.auth.domain.RefreshToken;
import com.courier.modules.auth.domain.RefreshTokenRepository;
import com.courier.modules.auth.domain.Role;
import com.courier.modules.auth.domain.User;
import com.courier.modules.auth.domain.UserRepository;
import com.courier.modules.auth.domain.UserSession;
import com.courier.modules.auth.domain.UserStatus;
import com.courier.modules.auth.infrastructure.security.AuthUserDetails;
import com.courier.modules.security.application.GeoCountryService;
import com.courier.modules.security.application.IncidentRequest;
import com.courier.modules.security.application.SecurityIncidentService;
import com.courier.modules.security.domain.GeoVerdict;
import com.courier.modules.security.domain.IncidentRule;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.exception.UnauthorizedException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.JwtTokenProvider;
import com.courier.shared.security.MobileOperations;
import com.courier.shared.security.SecurityUtils;
import com.courier.shared.company.CompanyContext;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The authentication use cases: login, refresh, logout, and current-user lookup.
 *
 * <p>Credential verification is delegated to Spring Security's
 * {@code AuthenticationManager} rather than hand-rolled. That is not ceremony:
 * {@code DaoAuthenticationProvider} performs a dummy BCrypt comparison when the
 * user does not exist, which removes the timing oracle that would otherwise let an
 * attacker enumerate valid email addresses by response latency.
 *
 * <p>All credential failures — unknown email, wrong password — surface as the
 * identical {@code 401 INVALID_CREDENTIALS}. Only lock, disable and verification
 * states differ, and those are states the legitimate user must be told about.
 *
 * <p>{@code LoginCommand#email} accepts a mobile number too, resolved to its
 * account's real email before authentication — see {@link #resolveLoginEmail}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final CompanyDirectoryPort companyDirectory;
    private final BranchDirectoryPort branchDirectory;
    private final UserPermissionsPort userPermissionsPort;
    private final SessionService sessionService;
    private final TokenIssuer tokenIssuer;
    private final LoginAttemptService loginAttemptService;
    private final TokenRevocationService tokenRevocationService;
    private final JwtTokenProvider jwtTokenProvider;
    private final AuthProperties properties;
    private final AuditService auditService;
    private final PasswordEncoder passwordEncoder;
    private final GeoCountryService geoCountryService;
    private final SecurityIncidentService securityIncidentService;

    /** Same message for every foreign outcome, so the response never reveals whether the password was right. */
    static final String GEO_RESTRICTED_MESSAGE = "Sign-in is not available from your location.";

    /** Lazily encoded hash compared against when a foreign attempt names no real user (timing parity). */
    private volatile String dummyPasswordHash;

    /**
     * Deliberately short — this is an impersonation session, not a normal login, and
     * carries no refresh token to extend it. See {@link #impersonateCompany}.
     */
    private static final Duration IMPERSONATION_TTL = Duration.ofMinutes(15);

    @PostConstruct
    void validateConfiguration() {
        // Fails the context rather than letting a nonsensical policy reach production.
        properties.validate();
    }

    // ------------------------------------------------------------------- login

    /**
     * Authenticates a user within a company and opens a session.
     *
     * <p>Ordering is deliberate: the company is validated and bound <em>before</em>
     * any user lookup, so the Hibernate company filter is active and a user in
     * another company is not merely rejected but invisible.
     *
     * <p><b>Deliberately not {@code @Transactional}</b> — every DB-writing step this
     * method calls already manages its own transaction independently
     * ({@code sessionService.openSession}, {@code tokenIssuer.issueForNewSession},
     * {@code loginAttemptService.recordSuccess}/{@code recordFailure}, the last two
     * {@code REQUIRES_NEW} specifically), so a blanket transaction here was never
     * load-bearing for atomicity — it only ever held one Hikari connection open for
     * this whole method's duration, including the {@code authenticationManager
     * .authenticate(...)} call below, which does BCrypt(12) password verification: a
     * deliberately CPU-expensive step (see {@code SecurityConfig}), not a DB one.
     * Found running a k6 load test: at ~60+ concurrent logins that connection-hold
     * time (not real DB load) exhausted the whole pool and collapsed every endpoint
     * sharing it, not just login — see {@code perf-tests/ISSUES.md} ISSUE-005 for the
     * full evidence (100 VUs went from ~100% request failure to 0% purely from a
     * larger pool, before this fix even existed — this closes the actual root cause
     * rather than just buying more headroom against it).
     */
    public AuthResult login(LoginCommand command) {
        String identifier = command.email() == null ? null : command.email().trim();

        // First, before any write: the foreign branch raises a REQUIRES_NEW incident that
        // row-locks the user and may revoke its sessions, so nothing here may hold such
        // locks yet (this method is not transactional, see above). UNKNOWN/ALLOWED and a
        // disabled geo check fall through to the normal flow untouched.
        Optional<String> country = geoCountryService.countryOf(command.ipAddress());
        if (geoCountryService.verdictFor(country) == GeoVerdict.FOREIGN) {
            rejectForeignLogin(command, identifier, country.orElse(null));
        }

        UUID companyId = resolveCompany(command, User.normaliseEmail(identifier));

        // Bind before the first repository call — everything below is company-scoped.
        CompanyContext.setCompanyId(companyId);

        String email = resolveLoginEmail(identifier, command.password());

        loginAttemptService.assertNotThrottled(email, command.ipAddress());

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, command.password()));

        } catch (LockedException e) {
            User locked = userRepository.findByEmail(email).orElse(null);
            loginAttemptService.recordFailure(companyId, null, email,
                    LoginFailureReason.ACCOUNT_LOCKED, command.ipAddress(), command.userAgent());
            throw new ForbiddenException(ErrorCode.ACCOUNT_LOCKED, lockMessage(locked));

        } catch (DisabledException e) {
            loginAttemptService.recordFailure(companyId, null, email,
                    LoginFailureReason.ACCOUNT_DISABLED, command.ipAddress(), command.userAgent());
            throw new ForbiddenException(ErrorCode.ACCOUNT_DISABLED,
                    "This account has been disabled. Contact your administrator.");

        } catch (CredentialsExpiredException e) {
            loginAttemptService.recordFailure(companyId, null, email,
                    LoginFailureReason.PASSWORD_EXPIRED, command.ipAddress(), command.userAgent());
            throw new ForbiddenException(ErrorCode.PASSWORD_EXPIRED,
                    "Your password has expired. Reset it to continue.");

        } catch (BadCredentialsException e) {
            // Look the user up only to advance the lock counter. The response is
            // identical whether or not this finds anything.
            User candidate = userRepository.findByEmail(email).orElse(null);
            try {
                loginAttemptService.recordFailure(companyId, candidate == null ? null : candidate.getId(), email,
                        candidate == null ? LoginFailureReason.UNKNOWN_USER : LoginFailureReason.BAD_PASSWORD,
                        command.ipAddress(), command.userAgent());
            } catch (RuntimeException bookkeeping) {
                // This lookup runs outside any @Transactional boundary (see this
                // method's own class javadoc), so the company filter that would
                // normally hide another company's row is not guaranteed active —
                // `candidate` can resolve to a platform-role user genuinely anchored
                // to a different company than the one this login attempt resolved
                // (e.g. a SUPER_ADMIN signing in on a company-mapped domain). Bumping
                // that row's lockout counter then trips CompanyIsolationException
                // (Sev-1, logged here at ERROR for the same alerting reason) — but a
                // bookkeeping failure must never turn an otherwise-correct "invalid
                // credentials" response into a 500, same principle as recordSuccess's
                // own race-swallow below.
                log.error("Login-failure bookkeeping blocked for {} (company {}): {}",
                        email, companyId, bookkeeping.getMessage(), bookkeeping);
            }
            throw new UnauthorizedException(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password");
        }

        User user = ((AuthUserDetails) authentication.getPrincipal()).user();

        Duration refreshTtl = command.rememberMe()
                ? properties.getRememberMeDuration()
                : jwtTokenProvider.refreshTokenTtl();

        UserSession session = sessionService.openSession(
                user.getId(), refreshTtl, command.rememberMe(), command.device());

        TokenIssuer.TokenPair tokens = tokenIssuer.issueForNewSession(
                user, session, refreshTtl, command.ipAddress(), command.userAgent());

        // Best-effort bookkeeping (last-login timestamp, failed-attempt reset, audit
        // trail) — never lets a race on the User row's own optimistic lock turn an
        // already-successful login (credentials verified, session and tokens already
        // issued above) into a 409 the client never asked for. Found running a k6 load
        // test with more virtual users than distinct accounts, so two VUs legitimately
        // logged into the same account within the same millisecond — a real client can
        // hit this too (e.g. two browser tabs signing in at once).
        try {
            loginAttemptService.recordSuccess(user.getId(), session.getId(), command.ipAddress(), command.userAgent());
        } catch (org.springframework.dao.ConcurrencyFailureException e) {
            // Covers both an optimistic-lock version mismatch and a genuine InnoDB
            // deadlock/lock-wait timeout on the users row — both are real outcomes of
            // two concurrent logins to the same account (found running a k6 load
            // test), not just the optimistic case.
            log.warn("Login bookkeeping lost a race for user {} (concurrent login to the same account) "
                    + "— the login itself still succeeded", user.getId());
        } catch (com.courier.shared.exception.CompanyIsolationException e) {
            // Same scenario the BadCredentials catch above already documents: a
            // platform-role user (SUPER_ADMIN/PLATFORM_ADMIN) genuinely anchored to a
            // different company than the one this login resolved (companyId came from
            // a companyCode the caller supplied/had prefilled, not from the user's own
            // row). Password verified correctly and the session/tokens are already
            // issued — found in prod 2026-09-02 when this crashed SUPER_ADMIN login as
            // an unhandled 500 instead of failing open the same way the bad-password
            // path already does.
            log.error("Login bookkeeping blocked by company isolation for user {} (resolved company {}) "
                    + "— the login itself still succeeded", user.getId(), companyId, e);
        }

        log.info("User {} signed in to company {} (session {}, rememberMe={})",
                user.getId(), companyId, session.getId(), command.rememberMe());

        return new AuthResult(user, tokens, session, companyBrand(companyId), sessionPermissions(user, session));
    }

    /**
     * A sign-in from outside the allowed country. Never opens a session or issues tokens,
     * and always ends in the same {@code 403 GEO_RESTRICTED} whatever the password —
     * except when the email+IP is throttled, which answers {@code RATE_LIMIT_EXCEEDED}
     * (that depends only on the failure count, never on the password).
     *
     * <p>A correct password from abroad means the credentials are in someone else's hands,
     * so it raises the auto-banning {@code FOREIGN_LOGIN_CORRECT_PASSWORD} and writes no
     * failure row. A wrong password, or an unknown user, writes one {@code login_history}
     * failure with reason {@link LoginFailureReason#GEO_RESTRICTED}. That row feeds the
     * throttle and the credential-attack detector but never advances the account lock
     * counter (only {@code BAD_PASSWORD} does), so an attacker abroad cannot lock the real
     * user out. A wrong password against a real user also raises the flag-only
     * {@code FOREIGN_LOGIN_ATTEMPT}. The password is checked with the encoder directly,
     * after the throttle, so a throttled attempt costs no BCrypt.
     *
     * <p>Locks and transactions: {@code login} has no outer transaction, and everything
     * before the writes is a plain read. {@code recordFailure} is {@code REQUIRES_NEW},
     * writes only a {@code login_history} row for this reason and commits before
     * returning, so it holds nothing on the user row when {@code raise} (also
     * {@code REQUIRES_NEW}, row-locks the user) runs after it. Both writes are
     * best-effort: a failure is logged and swallowed and the client gets the same
     * {@code GEO_RESTRICTED}. The final exception rolls nothing back.
     */
    private void rejectForeignLogin(LoginCommand command, String identifier, String country) {
        UUID companyId = null;
        String throttleKey = null;
        try {
            companyId = resolveCompany(command, User.normaliseEmail(identifier));
            CompanyContext.setCompanyId(companyId);
            // Password-blind resolution: no BCrypt before the throttle check below.
            throttleKey = resolveLoginEmail(identifier, null);
        } catch (RuntimeException e) {
            // Unknown/inactive company or a non-platform email without one: same answer.
            log.debug("Foreign login could not resolve a company: {}", e.toString());
        }

        // Outside the catch on purpose: a throttled attempt answers RATE_LIMIT_EXCEEDED.
        if (throttleKey != null) {
            loginAttemptService.assertNotThrottled(throttleKey, command.ipAddress());
        }

        String email = throttleKey;
        User candidate = null;
        if (companyId != null) {
            try {
                email = resolveLoginEmail(identifier, command.password());
                candidate = userRepository.findByEmailWithinCompany(email, companyId).orElse(null);
            } catch (RuntimeException e) {
                log.debug("Foreign login could not resolve a user: {}", e.toString());
            }
        }

        boolean passwordCorrect = false;
        if (candidate != null && candidate.getPasswordHash() != null && command.password() != null) {
            passwordCorrect = passwordEncoder.matches(command.password(), candidate.getPasswordHash());
        } else if (command.password() != null) {
            // Same BCrypt cost as a real check, so response time does not reveal the email exists.
            String dummy = dummyPasswordHash();
            if (dummy != null) {
                passwordEncoder.matches(command.password(), dummy);
            }
        }

        // login_history.company_id is NOT NULL, so an unknown company has nothing to attribute to.
        // Runs before raise(): its REQUIRES_NEW commit releases the user-row FK lock first.
        if (!passwordCorrect && companyId != null && email != null) {
            try {
                loginAttemptService.recordFailure(companyId, candidate == null ? null : candidate.getId(), email,
                        LoginFailureReason.GEO_RESTRICTED, command.ipAddress(), command.userAgent());
            } catch (RuntimeException e) {
                log.error("Foreign login-failure bookkeeping failed for {} (company {}): {}",
                        email, companyId, e.getMessage(), e);
            }
        }

        if (candidate != null) {
            IncidentRule rule = passwordCorrect
                    ? IncidentRule.FOREIGN_LOGIN_CORRECT_PASSWORD
                    : IncidentRule.FOREIGN_LOGIN_ATTEMPT;
            Map<String, Object> evidence = new java.util.LinkedHashMap<>();
            putIfPresent(evidence, "ip", command.ipAddress());
            putIfPresent(evidence, "country", country);
            putIfPresent(evidence, "userAgent", truncate(command.userAgent(), MAX_EVIDENCE_USER_AGENT));
            putIfPresent(evidence, "attemptedEmail", identifier);
            try {
                securityIncidentService.raise(new IncidentRequest(
                        candidate.getCompanyId(), candidate.getId(), rule, evidence));
            } catch (RuntimeException e) {
                log.error("Could not raise {} for user {}: {}", rule, candidate.getId(), e.getMessage(), e);
            }
            log.warn("Foreign sign-in refused for user {} from {} ({})", candidate.getId(), command.ipAddress(), rule);
        }

        throw new ForbiddenException(ErrorCode.GEO_RESTRICTED, GEO_RESTRICTED_MESSAGE);
    }

    private static final int MAX_EVIDENCE_USER_AGENT = 255;

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private String dummyPasswordHash() {
        String hash = dummyPasswordHash;
        if (hash == null) {
            hash = passwordEncoder.encode("foreign-login-timing-parity");
            dummyPasswordHash = hash;
        }
        return hash;
    }

    private static void putIfPresent(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    /**
     * Resolves the typed login identifier to the account's own email — the only
     * identifier {@link com.courier.modules.auth.infrastructure.security.AuthUserDetailsService}
     * and every downstream bookkeeping call (lock counters, audit, login history)
     * understands. Direct request ("user able to login using there contact number
     * as well"): when the identifier is mobile-shaped, the matching account's
     * mobile number — {@code company.User}'s own column, read here as a
     * shared-kernel field the same way {@link User#getBranchId()}/{@link
     * User#getHubId()} already are — is looked up within the company just bound
     * above, and its email substituted for {@code authenticate(...)} below.
     *
     * <p>An unmatched or non-mobile-shaped identifier is returned unchanged, which
     * naturally fails the email lookup in {@code AuthUserDetailsService} with the
     * same generic {@code INVALID_CREDENTIALS} the wrong-email path already gives
     * — no separate error branch, and no timing difference between "no such
     * mobile" and "no such email" for an attacker to distinguish.
     */
    private String resolveLoginEmail(String identifier, String rawPassword) {
        String digits = mobileDigits(identifier);
        if (digits == null) {
            return User.normaliseEmail(identifier);
        }
        List<User> matches = userRepository.findByMobileDigitsLike(mobileDigitsPattern(digits));
        if (matches.isEmpty()) {
            return identifier;
        }
        // One number can belong to several accounts: a branch manager is created with
        // the branch's number, which is often the owner's own. Sign in to the account
        // whose password matches; with none matching, the oldest takes the normal
        // failure path (attempt counter, lock) exactly as a single match would.
        if (matches.size() > 1 && rawPassword != null) {
            for (User candidate : matches.subList(0, Math.min(matches.size(), MAX_MOBILE_CANDIDATES))) {
                if (candidate.getPasswordHash() != null
                        && passwordEncoder.matches(rawPassword, candidate.getPasswordHash())) {
                    return candidate.getEmail();
                }
            }
        }
        return matches.get(0).getEmail();
    }

    /** Caps the BCrypt checks one mobile login can trigger when a number is shared. */
    private static final int MAX_MOBILE_CANDIDATES = 5;

    /** The digits of a mobile-shaped identifier — digits, spaces, dashes, brackets
     *  and an optional leading {@code +}, at least 7 digits, no {@code @} — or null.
     *  Deliberately loose since an unmatched identifier degrades gracefully (see
     *  {@link #resolveLoginEmail}) rather than needing to reject anything up front. */
    static String mobileDigits(String identifier) {
        if (identifier == null || identifier.isBlank() || identifier.contains("@")) {
            return null;
        }
        String trimmed = identifier.strip();
        if (!trimmed.matches("\\+?[0-9 ()\\-]+")) {
            return null;
        }
        String digits = trimmed.replaceAll("[^0-9]", "");
        return digits.length() >= 7 ? digits : null;
    }

    /** Ten or more digits match on the last ten (the national number), so a
     *  {@code +91} / {@code 0} prefix on either side does not matter; shorter
     *  numbers must match exactly. */
    static String mobileDigitsPattern(String digits) {
        return digits.length() >= 10 ? "%" + digits.substring(digits.length() - 10) : digits;
    }

    private String lockMessage(User user) {
        if (user != null && user.isTemporarilyLocked()) {
            return "Account temporarily locked after repeated failed attempts. Try again after %s."
                    .formatted(user.getLockedUntil());
        }
        return "This account is locked. Contact your administrator.";
    }

    /**
     * Validates the company through the port.
     *
     * <p>Either identifier works: {@code companyCode} — what a user actually types —
     * or the {@code companyId} the token will carry. An unknown code and an inactive
     * company give the same answer, so neither confirms that a company exists.
     */
    private UUID resolveCompany(LoginCommand command, String email) {
        if (command.companyId() == null) {
            if (command.companyCode() != null && !command.companyCode().isBlank()) {
                return companyDirectory.findByCode(command.companyCode())
                        .filter(CompanyDirectoryPort.CompanyRef::active)
                        .map(CompanyDirectoryPort.CompanyRef::id)
                        .orElseThrow(() -> new ForbiddenException(
                                ErrorCode.COMPANY_INACTIVE, "Unknown or inactive company"));
            }
            // No company supplied: only a platform-level admin may sign in this way.
            // Their home company is derived server-side; anyone else fails as a normal
            // bad credential, so this reveals nothing about ordinary accounts.
            return resolvePlatformCompany(email);
        }

        return companyDirectory.findById(command.companyId())
                .filter(CompanyDirectoryPort.CompanyRef::active)
                .map(CompanyDirectoryPort.CompanyRef::id)
                .orElseThrow(() -> new ForbiddenException(
                        ErrorCode.COMPANY_INACTIVE, "Unknown or inactive company"));
    }

    /** Roles that own the platform rather than a single company, so may sign in without one. */
    private static final Set<Role> PLATFORM_ROLES = EnumSet.of(Role.SUPER_ADMIN, Role.PLATFORM_ADMIN);

    /**
     * Resolves the home company of a platform admin signing in without a company code.
     *
     * <p>Runs with no company bound, so the cross-company lookup is intentional and
     * restricted to platform roles (see {@code UserRepository#findPlatformUsersByEmail}).
     * A non-platform email, or an ambiguous match, is indistinguishable from a wrong
     * password: it throws the same {@code 401 INVALID_CREDENTIALS}. The password itself
     * is still verified afterwards by the normal {@code AuthenticationManager} flow once
     * this company is bound.
     */
    private UUID resolvePlatformCompany(String email) {
        List<User> matches = userRepository.findPlatformUsersByEmail(email, PLATFORM_ROLES);
        if (matches.size() != 1) {
            throw new UnauthorizedException(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password");
        }
        return matches.get(0).getCompanyId();
    }

    // ------------------------------------------------------------ impersonate

    /**
     * Opens a short-lived, company-scoped session on behalf of a SUPER_ADMIN — "login
     * as company" without knowing (or resetting) any of that company's passwords.
     *
     * <p>Three deliberate design choices, each pinned down by a direct product
     * decision rather than assumed:
     * <ol>
     *   <li><b>Step-up auth.</b> The caller is already authenticated as SUPER_ADMIN,
     *       but this re-verifies their own current password anyway — defence in depth
     *       against a hijacked or left-open SUPER_ADMIN session being used to reach
     *       into every company on the platform.</li>
     *   <li><b>Acts as the company's real {@code COMPANY_ADMIN}</b>, not a synthetic
     *       token still tagged as the super admin — so anything done while
     *       impersonating (e.g. "created by") resolves to a real user in that
     *       company's own table, not a dangling cross-company id.</li>
     *   <li><b>No refresh token.</b> {@link #IMPERSONATION_TTL} hard-caps the session;
     *       the frontend must fall back to the super admin's own stashed session (or
     *       force a fresh impersonation) once it expires, rather than silently
     *       extending a company-impersonating session for hours.</li>
     * </ol>
     *
     * <p>Every call is audited ({@link AuditAction#COMPANY_IMPERSONATED}) with both
     * identities — the acting super admin and the company user assumed.
     */
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public ImpersonationResult impersonateCompany(UUID targetCompanyId, String password, String ipAddress) {
        AuthenticatedUser principal = SecurityUtils.requireCurrentUser();

        User superAdmin = userRepository.findByIdWithinCompany(principal.userId(), principal.companyId())
                .orElseThrow(() -> new UnauthorizedException(
                        ErrorCode.INVALID_CREDENTIALS, "Session is no longer valid"));

        // Same email+IP throttle login uses — bounds repeated step-up guesses without
        // touching the super admin's own account-lock counters (a mistyped confirmation
        // must not be able to lock the super admin out of their own account).
        loginAttemptService.assertNotThrottled(superAdmin.getEmail(), ipAddress);

        if (!passwordEncoder.matches(password, superAdmin.getPasswordHash())) {
            throw new UnauthorizedException(ErrorCode.INVALID_CREDENTIALS, "Incorrect password");
        }

        CompanyDirectoryPort.CompanyRef company = companyDirectory.findById(targetCompanyId)
                .filter(CompanyDirectoryPort.CompanyRef::active)
                .orElseThrow(() -> new ResourceNotFoundException("Company", targetCompanyId));

        List<User> admins = CompanyContext.runAs(targetCompanyId, () ->
                userRepository.findByCompanyIdAndRoleAndStatus(targetCompanyId, Role.COMPANY_ADMIN, UserStatus.ACTIVE));

        if (admins.isEmpty()) {
            throw new ResourceNotFoundException("This company has no active admin user to impersonate");
        }
        User target = admins.get(0);

        String accessToken = jwtTokenProvider.generateImpersonationAccessToken(
                target.getId(), targetCompanyId, target.getEmail(), tokenIssuer.effectiveRoles(target),
                userPermissionsPort.resolveEffectivePermissions(target.getId(), tokenIssuer.effectiveRoles(target)),
                target.getBranchId(), target.getHubId(), company.name(), company.logo(),
                superAdmin.getId(), superAdmin.getEmail(), IMPERSONATION_TTL);

        auditService.record(AuditAction.COMPANY_IMPERSONATED, "Company", targetCompanyId,
                Map.of("impersonatorId", superAdmin.getId().toString(),
                        "impersonatorEmail", superAdmin.getEmail(),
                        "impersonatedUserId", target.getId().toString(),
                        "impersonatedUserEmail", target.getEmail(),
                        "ipAddress", String.valueOf(ipAddress)));

        log.warn("SUPER_ADMIN {} ({}) started impersonating company {} ({}) as {} ({})",
                superAdmin.getId(), superAdmin.getEmail(), targetCompanyId, company.name(),
                target.getId(), target.getEmail());

        return new ImpersonationResult(target, company, accessToken, IMPERSONATION_TTL, superAdmin);
    }

    /** Outcome of {@link #impersonateCompany} or {@link #impersonateBranch}. */
    public record ImpersonationResult(User impersonatedUser,
                                      CompanyDirectoryPort.CompanyRef company,
                                      String accessToken,
                                      Duration accessTokenTtl,
                                      User impersonator) {
    }

    /**
     * Opens a short-lived, branch-scoped session on behalf of a COMPANY_ADMIN — "login as
     * branch" without knowing (or resetting) that branch manager's password.
     *
     * <p>Deliberately <b>no step-up password re-entry</b>, unlike {@link #impersonateCompany}:
     * the caller is already the company's own admin acting inside their own company (no
     * cross-tenant reach), and this is the product's own explicit call for this feature.
     * Every other safeguard from company impersonation still applies unchanged — a real
     * {@code BRANCH_MANAGER} of that branch is assumed (never a synthetic still-admin
     * token), the session issues no refresh token so it hard-expires at
     * {@link #IMPERSONATION_TTL}, and every call is audited
     * ({@link AuditAction#BRANCH_IMPERSONATED}) with both identities.
     */
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @Transactional
    public ImpersonationResult impersonateBranch(UUID targetBranchId, String ipAddress) {
        AuthenticatedUser principal = SecurityUtils.requireCurrentUser();

        User companyAdmin = userRepository.findByIdWithinCompany(principal.userId(), principal.companyId())
                .orElseThrow(() -> new UnauthorizedException(
                        ErrorCode.INVALID_CREDENTIALS, "Session is no longer valid"));

        BranchDirectoryPort.BranchRef branch = branchDirectory.findById(targetBranchId, principal.companyId())
                .filter(BranchDirectoryPort.BranchRef::active)
                .orElseThrow(() -> new ResourceNotFoundException("Branch", targetBranchId));

        List<User> managers = userRepository.findByCompanyIdAndBranchIdAndRoleAndStatus(
                principal.companyId(), targetBranchId, Role.BRANCH_MANAGER, UserStatus.ACTIVE);

        if (managers.isEmpty()) {
            throw new ResourceNotFoundException("This branch has no active manager to log in as");
        }
        User target = managers.get(0);

        CompanyDirectoryPort.CompanyRef company = companyBrand(principal.companyId());

        String accessToken = jwtTokenProvider.generateImpersonationAccessToken(
                target.getId(), principal.companyId(), target.getEmail(), tokenIssuer.effectiveRoles(target),
                userPermissionsPort.resolveEffectivePermissions(target.getId(), tokenIssuer.effectiveRoles(target)),
                target.getBranchId(), target.getHubId(),
                company != null ? company.name() : null, company != null ? company.logo() : null,
                companyAdmin.getId(), companyAdmin.getEmail(), IMPERSONATION_TTL);

        auditService.record(AuditAction.BRANCH_IMPERSONATED, "Branch", targetBranchId,
                Map.of("impersonatorId", companyAdmin.getId().toString(),
                        "impersonatorEmail", companyAdmin.getEmail(),
                        "impersonatedUserId", target.getId().toString(),
                        "impersonatedUserEmail", target.getEmail(),
                        "branchName", branch.name(),
                        "ipAddress", String.valueOf(ipAddress)));

        log.warn("COMPANY_ADMIN {} ({}) started impersonating branch {} ({}) as {} ({})",
                companyAdmin.getId(), companyAdmin.getEmail(), targetBranchId, branch.name(),
                target.getId(), target.getEmail());

        return new ImpersonationResult(target, company, accessToken, IMPERSONATION_TTL, companyAdmin);
    }

    // ----------------------------------------------------------------- refresh

    /**
     * Rotates a refresh token and returns a new pair.
     *
     * <p>The company is bound from the token's own {@code cid} claim, so a refresh
     * cannot be redeemed against a different company even with a valid signature.
     */
    @Transactional
    public AuthResult refresh(String rawRefreshToken, String ipAddress, String userAgent) {
        UUID companyId = jwtTokenProvider.parseRefreshToken(rawRefreshToken)
                .map(jwtTokenProvider::companyClaim)
                .filter(claim -> claim != null && !claim.isBlank())
                .map(UUID::fromString)
                .orElseThrow(() -> new UnauthorizedException(
                        ErrorCode.INVALID_REFRESH_TOKEN, "Refresh token is invalid or has already been used"));

        CompanyContext.setCompanyId(companyId);

        TokenIssuer.RotationResult rotation = tokenIssuer.rotate(rawRefreshToken, ipAddress, userAgent);
        RefreshToken presented = rotation.storedToken();

        User user = userRepository.findByIdWithinCompany(rotation.userId(), companyId)
                .orElseThrow(() -> new UnauthorizedException(
                        ErrorCode.INVALID_REFRESH_TOKEN, "Refresh token is invalid or has already been used"));

        if (user.isDisabled()) {
            // A refresh must not resurrect an account that was disabled mid-session.
            sessionService.revokeAllSessions(user.getId(), "ACCOUNT_DISABLED");
            throw new ForbiddenException(ErrorCode.ACCOUNT_DISABLED, "This account has been disabled.");
        }

        UserSession session = sessionService.findActive(presented.getSessionId(), user.getId())
                .orElseGet(() -> {
                    loginAttemptService.recordSessionExpired(user.getId(), user.getEmail(),
                            presented.getSessionId(), ipAddress, userAgent);
                    throw new UnauthorizedException(
                            ErrorCode.SESSION_EXPIRED, "Session has expired. Sign in again.");
                });

        Duration refreshTtl = session.isRememberMe()
                ? properties.getRememberMeDuration()
                : jwtTokenProvider.refreshTokenTtl();

        // Slide the session's own deadline with each refresh. It was fixed at login, so an
        // actively-working user still got SESSION_EXPIRED when login + refresh TTL elapsed.
        session.slideExpiry(refreshTtl);
        sessionService.touch(session);

        TokenIssuer.TokenPair tokens = tokenIssuer.completeRotation(
                user, session, presented, refreshTtl, ipAddress, userAgent);

        return new AuthResult(user, tokens, session, companyBrand(companyId), sessionPermissions(user, session));
    }

    /** The permissions the client is told about: the same ones {@link TokenIssuer} puts in the token. */
    private Set<String> sessionPermissions(User user, UserSession session) {
        return MobileOperations.addTo(
                userPermissionsPort.resolveEffectivePermissions(user.getId(), user.roleNames()),
                session.getDeviceName(), user.roleNames(), user.getBranchId(), user.getHubId());
    }

    /** Display name and logo for the session's brand — best-effort, null when unresolvable. */
    private CompanyDirectoryPort.CompanyRef companyBrand(UUID companyId) {
        return companyDirectory.findById(companyId).orElse(null);
    }

    // ------------------------------------------------------------------ logout

    /**
     * Ends the current session, or every session when {@code allDevices} is set.
     *
     * <p>The presented access token is denylisted so it stops working immediately
     * rather than remaining valid for the rest of its 15 minutes.
     */
    @Transactional
    public void logout(String rawRefreshToken, boolean allDevices) {
        AuthenticatedUser principal = SecurityUtils.requireCurrentUser();

        tokenRevocationService.revokeCurrentAccessToken(principal);

        if (allDevices) {
            int sessions = sessionService.revokeAllSessions(
                    principal.userId(), RefreshToken.RevokeReason.LOGOUT_ALL);
            auditService.record(AuditAction.LOGOUT_ALL_DEVICES, "User", principal.userId(),
                    Map.of("sessionsRevoked", sessions));
            return;
        }

        // Without the refresh token we can still kill the access token, but the
        // session itself can only be identified via the refresh token it issued.
        UUID sessionId = null;
        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            sessionId = refreshTokenRepository.findByTokenHash(TokenHasher.hash(rawRefreshToken))
                    .filter(token -> token.getUserId().equals(principal.userId()))
                    .flatMap(token -> sessionService.findActive(token.getSessionId(), principal.userId())
                            .map(session -> {
                                sessionService.revokeSession(
                                        session.getId(), "UserSession", RefreshToken.RevokeReason.LOGOUT);
                                return session.getId();
                            }))
                    .orElse(null);
        }

        loginAttemptService.recordLogout(principal.userId(), principal.email(), sessionId,
                clientIp(), userAgent());

        auditService.record(AuditAction.LOGOUT, "User", principal.userId(),
                Map.of("allDevices", false));
    }

    /** Best-effort request metadata for the login-history event log — see the two
     *  {@code loginAttemptService.record*} calls in this class. Null outside an HTTP
     *  request (there is none in practice; logout/refresh are always request-bound). */
    private String clientIp() {
        return currentRequest().map(req -> {
            String forwarded = req.getHeader("X-Forwarded-For");
            return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : req.getRemoteAddr();
        }).orElse(null);
    }

    private String userAgent() {
        return currentRequest().map(req -> req.getHeader("User-Agent")).orElse(null);
    }

    private java.util.Optional<jakarta.servlet.http.HttpServletRequest> currentRequest() {
        return org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                instanceof org.springframework.web.context.request.ServletRequestAttributes attrs
                ? java.util.Optional.of(attrs.getRequest())
                : java.util.Optional.empty();
    }

    // ---------------------------------------------------------------------- me

    /**
     * Current user, read from the database rather than from token claims.
     *
     * <p>Claims are a 15-minute-old snapshot; reading through means a role change or
     * a disabled account is reflected on the next call instead of at the next refresh.
     */
    @Transactional(readOnly = true)
    public User currentUser() {
        AuthenticatedUser principal = SecurityUtils.requireCurrentUser();
        return userRepository.findByIdWithinCompany(principal.userId(), principal.companyId())
                .orElseThrow(() -> new ResourceNotFoundException("User", principal.userId()));
    }

    // ---------------------------------------------------------------- commands

    /** Everything the login use case needs, assembled by the controller. */
    public record LoginCommand(UUID companyId,
                               String companyCode,
                               String email,
                               String password,
                               boolean rememberMe,
                               String ipAddress,
                               String userAgent,
                               SessionService.DeviceInfo device) {
    }

    /**
     * Outcome of a successful login or refresh.
     *
     * @param company display name/logo of the signed-in company, for session branding;
     *                null in the unexpected case the company row cannot be resolved
     */
    public record AuthResult(User user, TokenIssuer.TokenPair tokens, UserSession session,
                             CompanyDirectoryPort.CompanyRef company,
                             java.util.Set<String> permissions) {
    }
}
