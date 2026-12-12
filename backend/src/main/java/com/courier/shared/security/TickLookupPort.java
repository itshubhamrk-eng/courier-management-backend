package com.courier.shared.security;

import java.util.Set;
import java.util.UUID;

/**
 * What the security layer needs to know about permission ticks. Owned here, implemented by
 * the company module, so {@code shared} never imports a feature module.
 */
public interface TickLookupPort {

    /** The user's effective ticks. {@code roles} are the caller's role codes, without prefix. */
    EffectiveTicks ticksOf(UUID userId, UUID companyId, Set<String> roles);

    /** Forget one user's cached ticks (their own boxes changed). */
    void evictUser(UUID userId);

    /** Forget every cached user of a company (a role's ticks or a menu lock changed). */
    void evictCompany(UUID companyId);
}
