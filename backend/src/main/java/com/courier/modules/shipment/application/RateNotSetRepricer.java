package com.courier.modules.shipment.application;

import com.courier.modules.customerpricing.application.CustomerRatesChanged;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Automatic re-rate of "Rate Not Setup" shipments (TBB bookings made before the customer had a
 * rate for the lane). Two triggers:
 * <ul>
 *   <li>a customer rate change ({@link CustomerRatesChanged}), after its transaction commits, on
 *       its own single thread — the saving screen never waits;</li>
 *   <li>a safety sweep every 15 minutes ({@code shipment.rate-not-set.sweep-ms}) over every
 *       company with pending shipments, for anything the event missed (a server restart, a rate
 *       made effective later, a customer switched to per-box).</li>
 * </ul>
 * Each shipment is priced in its own transaction by {@link ShipmentService#applyPendingRate},
 * which skips cancelled and invoiced ones and is safe to repeat. Runs as the company's system
 * admin (no person): the same pricing a Company Admin's booking gets.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RateNotSetRepricer {

    private static final String SYSTEM_EMAIL = "system (automatic re-rate)";

    private final ShipmentRepository shipments;
    private final ShipmentService shipmentService;

    /** Companies being re-rated now; the flag asks the running pass to go round once more. */
    private final ConcurrentHashMap<UUID, AtomicBoolean> running = new ConcurrentHashMap<>();

    @Async("rateRepriceExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRatesChanged(CustomerRatesChanged event) {
        repriceCompany(event.companyId());
    }

    @Scheduled(fixedDelayString = "${shipment.rate-not-set.sweep-ms:900000}",
            initialDelayString = "${shipment.rate-not-set.sweep-initial-ms:120000}")
    public void sweep() {
        for (UUID companyId : shipments.findCompaniesWithRateNotSet()) {
            try {
                repriceCompany(companyId);
            } catch (RuntimeException e) {
                log.warn("Rate Not Setup sweep failed for company {}", companyId, e);
            }
        }
    }

    /** Prices every pending shipment of the company that now finds a rate; returns how many. */
    public int repriceCompany(UUID companyId) {
        AtomicBoolean again = new AtomicBoolean(true);
        AtomicBoolean busy = running.putIfAbsent(companyId, again);
        if (busy != null) {
            busy.set(true);
            return 0;
        }
        int applied = 0;
        try {
            while (again.getAndSet(false)) {
                applied += runOnce(companyId);
            }
        } finally {
            running.remove(companyId);
        }
        return applied;
    }

    private int runOnce(UUID companyId) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext system = SecurityContextHolder.createEmptyContext();
        AuthenticatedUser user = new AuthenticatedUser(null, companyId, SYSTEM_EMAIL,
                Set.of(Roles.COMPANY_ADMIN), null);
        system.setAuthentication(new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        SecurityContextHolder.setContext(system);
        try {
            return CompanyContext.runAs(companyId, () -> {
                List<UUID> pending = shipments.findRateNotSetIds(companyId);
                int applied = 0;
                for (UUID id : pending) {
                    try {
                        if (shipmentService.applyPendingRate(id) == ShipmentService.PendingRateOutcome.APPLIED) {
                            applied++;
                        }
                    } catch (RuntimeException e) {
                        log.warn("Could not price Rate Not Setup shipment {} of company {}", id, companyId, e);
                    }
                }
                if (applied > 0) {
                    log.info("Rate Not Setup: {} of {} pending shipment(s) priced in company {}",
                            applied, pending.size(), companyId);
                }
                return applied;
            });
        } finally {
            if (previous.getAuthentication() == null) {
                SecurityContextHolder.clearContext();
            } else {
                SecurityContextHolder.setContext(previous);
            }
        }
    }
}
