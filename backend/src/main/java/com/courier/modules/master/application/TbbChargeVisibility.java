package com.courier.modules.master.application;

import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.SecurityUtils;
import com.courier.shared.security.TbbChargeAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The one place that decides whether a shipment's money is hidden from the caller: it is when
 * the shipment's payment mode is TBB (billed to a credit account, or coded {@code TBB}) and the
 * caller is not Company Admin / platform tier — see {@link TbbChargeAccess}.
 *
 * <p>Used at the response-mapping layer only. Pricing, booking and every stored amount are
 * untouched; only what a non-admin is <em>shown</em> changes. Batch-friendly: take
 * {@link #hiddenModes()} once per response and test each row against it.
 */
@Component
@RequiredArgsConstructor
public class TbbChargeVisibility {

    private static final Predicate<UUID> NOTHING_HIDDEN = id -> false;

    private final PaymentModeRepository paymentModes;

    /** True when the caller may see TBB money (Company Admin, platform tier, system threads). */
    public boolean callerSeesTbbCharges() {
        return TbbChargeAccess.callerSeesTbbCharges();
    }

    /** Payment-mode ids whose money this caller must not see: none for an admin, the company's TBB modes otherwise. */
    public Predicate<UUID> hiddenModes() {
        if (callerSeesTbbCharges()) {
            return NOTHING_HIDDEN;
        }
        Set<UUID> tbb = tbbModeIds();
        return id -> id != null && tbb.contains(id);
    }

    /** True when the money of a shipment booked under this payment mode is hidden from the caller. */
    public boolean hides(UUID paymentModeId) {
        return paymentModeId != null && hiddenModes().test(paymentModeId);
    }

    /** The current company's TBB payment-mode ids (empty when no company is in scope). */
    public Set<UUID> tbbModeIds() {
        UUID companyId = CompanyContext.getCompanyId()
                .or(() -> SecurityUtils.getCurrentUser().map(AuthenticatedUser::companyId))
                .orElse(null);
        return companyId == null ? Set.of() : new HashSet<>(paymentModes.findTbbModeIds(companyId));
    }
}
