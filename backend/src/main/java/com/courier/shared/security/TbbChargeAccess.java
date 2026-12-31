package com.courier.shared.security;

/**
 * Who may see the money on TBB (To Be Billed) business — the owner's rule of 2026-12-31:
 * "only admin can see TBB customer charges; other users do not see any charges related to TBB".
 *
 * <p>Company Admin only, plus the platform tier (super/platform admin) where it can see the
 * company at all. Every other role — branch/hub managers, operators, drivers, accounts,
 * viewers, customers and every custom role — sees no freight, charge breakup, net amount,
 * rate or invoice amount for a TBB shipment, nor any TBB customer rate card or invoice.
 *
 * <p>Two forms of the same rule: {@link #EXPRESSION} for {@code @PreAuthorize} on whole
 * endpoints (customer rate cards, customer billing), and {@link #callerSeesTbbCharges()} for
 * response mapping, where only TBB rows are masked and everything else is returned unchanged.
 */
public final class TbbChargeAccess {

    /** {@code @PreAuthorize} form: Company Admin or the platform tier. */
    public static final String EXPRESSION = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.SUPER_ADMIN + "', '" + Roles.PLATFORM_ADMIN + "')";

    private TbbChargeAccess() {
    }

    /**
     * True when the caller may see TBB money. A thread with no signed-in user (schedulers,
     * the invoice cycle, e-mails) is the system itself and sees everything — masking is about
     * what a person is shown, never about what the server computes.
     */
    public static boolean callerSeesTbbCharges() {
        return SecurityUtils.getCurrentUser()
                .map(u -> u.isPlatformTier() || u.hasRole(Roles.COMPANY_ADMIN))
                .orElse(true);
    }
}
