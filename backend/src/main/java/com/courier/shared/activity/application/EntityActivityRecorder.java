package com.courier.shared.activity.application;

import com.courier.shared.activity.domain.ActivityStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.SecurityUtils;
import com.courier.shared.useragent.UserAgentParser;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Writes one activity row <i>about a specific record</i> (a shipment, manifest or DRS) —
 * who did it, when, from which IP/device, and the old and new values. The automatic
 * request filter already logs every call, but it can only infer the record from the URL; this
 * recorder is for the business events that know exactly which record changed and how
 * (field edits, weight/rate changes, tracking lookups, DRS and manifest events), so a record's
 * Activity Timeline is complete. Never throws: logging must not break the action it describes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EntityActivityRecorder {

    public static final String SHIPMENT = "Shipment";
    public static final String MANIFEST = "Manifest";
    public static final String DRS = "Drs";

    private final ActivityLogService activityLogService;
    private final com.courier.shared.activity.domain.ActivityLogRepository repository;
    private final org.springframework.beans.factory.ObjectProvider<ActivityActorResolver> actorResolver;

    /** A DRS has no row of its own (it is a group of delivery assignments), so its activity is
     *  keyed by the DRS number itself. */
    public void recordDrs(String drsNumber, String action, String description,
                          Map<String, Object> oldValue, Map<String, Object> newValue) {
        record(DRS, drsNumber, action, description, oldValue, newValue, null);
    }

    public void record(String entityType, UUID entityId, String action, String description,
                       Map<String, Object> oldValue, Map<String, Object> newValue) {
        record(entityType, entityId, action, description, oldValue, newValue, null);
    }

    /** {@code fallbackCompanyId} is for anonymous callers (public tracking), who have no
     *  authenticated company; the record's own company is used instead. */
    public void record(String entityType, UUID entityId, String action, String description,
                       Map<String, Object> oldValue, Map<String, Object> newValue, UUID fallbackCompanyId) {
        record(entityType, Objects.toString(entityId, null), action, description, oldValue, newValue, fallbackCompanyId);
    }

    public void record(String entityType, String entityId, String action, String description,
                       Map<String, Object> oldValue, Map<String, Object> newValue, UUID fallbackCompanyId) {
        try {
            AuthenticatedUser user = SecurityUtils.getCurrentUser().orElse(null);
            HttpServletRequest request = currentRequest();
            UUID companyId = user != null ? user.companyId()
                    : CompanyContext.getCompanyId().orElse(fallbackCompanyId);
            UserAgentParser.Parsed agent = request == null ? null : UserAgentParser.parse(request.getHeader("User-Agent"));
            ActivityActorResolver.ActivityActor actor = user == null ? null : actorOf(user.userId());
            activityLogService.log(entityType, null, action, entityType,
                    entityId, description, oldValue, newValue, companyId,
                    user != null ? user.userId() : null, user != null ? user.email() : "anonymous",
                    request == null ? null : clientIp(request),
                    agent == null ? null : agent.device(), agent == null ? null : agent.browser(),
                    agent == null ? null : agent.os(), null,
                    request == null ? null : request.getMethod(),
                    request == null ? null : request.getRequestURI(), ActivityStatus.SUCCESS, null,
                    actor == null ? null : actor.fullName(), actor == null ? null : actor.branchName());
        } catch (Exception e) {
            log.warn("Could not record {} {} activity for {}", entityType, action, entityId, e);
        }
    }

    /** The person's name and branch now — stamped on the row so it outlives later moves. */
    private ActivityActorResolver.ActivityActor actorOf(UUID userId) {
        try {
            ActivityActorResolver resolver = actorResolver.getIfAvailable();
            return resolver == null ? null : resolver.resolve(java.util.List.of(userId)).get(userId);
        } catch (Exception e) {
            log.warn("Could not resolve actor {} for activity", userId, e);
            return null;
        }
    }

    /**
     * Like {@link #record} but skipped when the same person (same IP for anonymous callers) already
     * logged the same action on the same record within {@code window} — tracking a shipment is
     * a read that can repeat many times, and the timeline wants "who looked and when", not every refresh.
     */
    public void recordOncePer(java.time.Duration window, String entityType, UUID entityId, String action,
                              String description, Map<String, Object> newValue, UUID fallbackCompanyId) {
        try {
            AuthenticatedUser user = SecurityUtils.getCurrentUser().orElse(null);
            HttpServletRequest request = currentRequest();
            String username = user != null ? user.email() : "anonymous";
            String ip = request == null ? null : clientIp(request);
            if (repository.existsByEntityTypeAndEntityIdAndActionAndUsernameAndIpAddressAndOccurredAtAfter(
                    entityType, Objects.toString(entityId, null), action, username, ip,
                    java.time.Instant.now().minus(window))) {
                return;
            }
        } catch (Exception e) {
            log.warn("Could not check recent {} activity for {}", action, entityId, e);
        }
        record(entityType, entityId, action, description, null, newValue, fallbackCompanyId);
    }

    /** Old/new maps holding only the fields whose value actually changed; empty when nothing did. */
    public static Map<String, Map<String, Object>> diff(Map<String, Object> before, Map<String, Object> after) {
        Map<String, Object> o = new LinkedHashMap<>();
        Map<String, Object> n = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : after.entrySet()) {
            Object prev = before.get(e.getKey());
            if (!same(prev, e.getValue())) {
                o.put(e.getKey(), prev);
                n.put(e.getKey(), e.getValue());
            }
        }
        return Map.of("old", o, "new", n);
    }

    private static boolean same(Object a, Object b) {
        if (a instanceof java.math.BigDecimal x && b instanceof java.math.BigDecimal y) {
            return x.compareTo(y) == 0;
        }
        return Objects.equals(a, b);
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes s ? s.getRequest() : null;
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim();
            return first.length() <= 45 ? first : first.substring(0, 45);
        }
        String remote = request.getRemoteAddr();
        return remote != null && remote.length() > 45 ? remote.substring(0, 45) : remote;
    }
}
