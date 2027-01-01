package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customerpricing.domain.PricingZone;
import com.courier.modules.customerpricing.domain.PricingZoneRepository;
import com.courier.modules.customerpricing.domain.ZoneRate;
import com.courier.modules.customerpricing.domain.ZoneRateRepository;
import com.courier.modules.customerpricing.domain.ZoneRateSlab;
import com.courier.modules.customerpricing.domain.ZoneRateSlabRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.CustomerRateNotSetException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Per-zone rate cards. One rate per zone; {@link #save} replaces header and slabs in one
 * transaction. Slabs are half-open {@code [min, max)}, must not overlap, and only the
 * last may be open-ended.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ZoneRateServiceImpl implements ZoneRateService {

    /** Rate Not Setup: a rate change lets pending TBB shipments be priced (after commit). Optional
     *  so hand-built unit tests keep working. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CustomerRateChangeNotifier rateChanges;

    private void ratesChanged() {
        if (rateChanges != null) {
            rateChanges.ratesChanged();
        }
    }

    private static final String ENTITY = "CustomerRate";
    private static final String READ = "isAuthenticated()";
    /** Owner's rule 2026-12-31: TBB rate cards are Company Admin's alone. {@link #calculate} stays
     *  open — it is the in-server seam a non-admin TBB booking is priced through. */
    private static final String TBB_ADMIN = com.courier.shared.security.TbbChargeAccess.EXPRESSION;
    private static final int MONEY_SCALE = 2;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final ZoneRateRepository rates;
    private final ZoneRateSlabRepository slabs;
    private final PricingZoneRepository zones;
    private final PricingZoneService zoneService;
    private final CustomerService customerService;
    private final AuditService auditService;

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public ZoneRateView save(UUID zoneId, SaveCommand c) {
        ratesChanged();
        UUID companyId = requireCompany();
        PricingZone zone = loadZone(zoneId, companyId);
        List<SlabInput> inputs = c.slabs() == null ? List.of() : c.slabs();
        if (inputs.isEmpty()) {
            throw new BusinessRuleException("A rate needs at least one per-kg weight slab.");
        }

        Optional<ZoneRate> existing = rates.findByZone(companyId, zone.getId());
        ZoneRate rate = existing.orElseGet(() -> ZoneRate.builder()
                .zoneId(zone.getId()).customerId(zone.getCustomerId()).build());
        if (existing.isPresent() && c.expectedVersion() != null
                && !Objects.equals(rate.getVersion(), c.expectedVersion())) {
            throw new ObjectOptimisticLockingFailureException(ZoneRate.class, rate.getId());
        }
        rate.setMinChargeableWeight(orZero(c.minChargeableWeight()));
        rate.setDocketCharge(orZero(c.docketCharge()));
        rate.setMathadiCharge(orZero(c.mathadiCharge()));
        rate.setPackCharge(orZero(c.packCharge()));
        rate.setOdaCharge(orZero(c.odaCharge()));
        rate.setFuelSurchargePercent(orZero(c.fuelSurchargePercent()));
        rate.setFovPercent(orZero(c.fovPercent()));
        rate.setEffectiveFrom(c.effectiveFrom());
        rate.setEffectiveTo(c.effectiveTo());
        rate.applyInvariants();

        List<ZoneRateSlab> newSlabs = inputs.stream()
                .map(i -> ZoneRateSlab.builder().minWeight(i.minWeight()).maxWeight(i.maxWeight())
                        .ratePerKg(i.ratePerKg()).build())
                .sorted(Comparator.comparing(s -> s.getMinWeight() == null ? BigDecimal.ZERO : s.getMinWeight()))
                .toList();
        newSlabs.forEach(ZoneRateSlab::applyInvariants);
        requireValidSlabs(newSlabs);

        ZoneRate saved = rates.save(rate);
        UUID actor = SecurityUtils.getCurrentUserId().orElse(null);
        slabs.findByRate(companyId, saved.getId()).forEach(s -> {
            s.softDelete(actor);
            slabs.save(s);
        });
        for (ZoneRateSlab slab : newSlabs) {
            slab.setRateId(saved.getId());
            slabs.save(slab);
        }
        log.info("Customer rate for zone {} saved in company {} by {} ({} slab(s))",
                zone.getId(), companyId, actor(), newSlabs.size());
        auditService.record(AuditAction.CUSTOMER_RATE_SAVED, ENTITY, saved.getId(),
                Map.of("zoneId", zone.getId().toString(), "slabs", newSlabs.size()));
        return view(companyId, zone, saved);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(TBB_ADMIN)
    public Optional<ZoneRateView> getByZone(UUID zoneId) {
        UUID companyId = requireCompany();
        PricingZone zone = loadZone(zoneId, companyId);
        return rates.findByZone(companyId, zone.getId()).map(r -> view(companyId, zone, r));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(TBB_ADMIN)
    public List<ZoneRateView> search(UUID customerId) {
        UUID companyId = requireCompany();
        List<PricingZone> found = zones.search(companyId, customerId, null, null);
        if (found.isEmpty()) {
            return List.of();
        }
        // Bulk reads: one query each for rates and slabs, one name lookup per customer
        // (a query per zone took 8 s for 1463 zones on prod).
        Map<UUID, ZoneRate> rateByZone = rates.findByZones(companyId,
                        found.stream().map(PricingZone::getId).toList()).stream()
                .collect(Collectors.toMap(ZoneRate::getZoneId, r -> r, (a, b) -> a));
        if (rateByZone.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<ZoneRateSlab>> slabsByRate = slabs.findByRates(companyId,
                        rateByZone.values().stream().map(ZoneRate::getId).toList()).stream()
                .collect(Collectors.groupingBy(ZoneRateSlab::getRateId));
        Map<UUID, String> names = new HashMap<>();
        return found.stream()
                .filter(z -> rateByZone.containsKey(z.getId()))
                .map(z -> {
                    ZoneRate r = rateByZone.get(z.getId());
                    String name = names.computeIfAbsent(z.getCustomerId(), this::customerName);
                    return new ZoneRateView(r, z, name, slabsByRate.getOrDefault(r.getId(), List.of()));
                })
                .toList();
    }

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public ZoneRateView activate(UUID zoneId) {
        ratesChanged();
        UUID companyId = requireCompany();
        PricingZone zone = loadZone(zoneId, companyId);
        ZoneRate rate = loadRate(zone, companyId);
        rate.activate();
        ZoneRate saved = rates.save(rate);
        // Audit after save — see PricingZoneServiceImpl.activate for why the order matters.
        auditService.record(AuditAction.CUSTOMER_RATE_ACTIVATED, ENTITY, saved.getId(),
                Map.of("zoneId", zone.getId().toString()));
        return view(companyId, zone, saved);
    }

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public ZoneRateView deactivate(UUID zoneId) {
        UUID companyId = requireCompany();
        PricingZone zone = loadZone(zoneId, companyId);
        ZoneRate rate = loadRate(zone, companyId);
        rate.deactivate();
        ZoneRate saved = rates.save(rate);
        // Audit after save — see PricingZoneServiceImpl.activate for why the order matters.
        auditService.record(AuditAction.CUSTOMER_RATE_DEACTIVATED, ENTITY, saved.getId(),
                Map.of("zoneId", zone.getId().toString()));
        return view(companyId, zone, saved);
    }

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public void delete(UUID zoneId) {
        UUID companyId = requireCompany();
        PricingZone zone = loadZone(zoneId, companyId);
        ZoneRate rate = loadRate(zone, companyId);
        UUID actor = SecurityUtils.getCurrentUserId().orElse(null);
        slabs.findByRate(companyId, rate.getId()).forEach(s -> {
            s.softDelete(actor);
            slabs.save(s);
        });
        rate.softDelete(actor);
        rates.save(rate);
        log.warn("Customer rate of zone {} deleted in company {} by {}", zone.getId(), companyId, actor());
    }

    /** A missing zone / rate / slab is {@link CustomerRateNotSetException}, and never rolls back the
     *  caller: a TBB booking with no rate is still booked, as "Rate Not Setup". */
    @Override
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    @PreAuthorize(READ)
    public Quote calculate(QuoteCommand q) {
        UUID companyId = requireCompany();
        if (q.actualWeight() == null || q.actualWeight().signum() <= 0) {
            throw new BusinessRuleException("Actual weight must be greater than zero.");
        }
        PricingZoneView zoneView = zoneService.resolve(q.customerId(), q.districtId(), q.cityId())
                .orElseThrow(() -> new CustomerRateNotSetException(
                        "No active pricing zone of this customer covers that destination."));
        PricingZone zone = zoneView.zone();
        LocalDate date = q.bookingDate() == null ? LocalDate.now() : q.bookingDate();
        ZoneRate rate = rates.findByZone(companyId, zone.getId())
                .filter(ZoneRate::isActive)
                .filter(r -> r.coversDate(date))
                .orElseThrow(() -> new CustomerRateNotSetException(
                        "Zone '%s' has no active rate effective on %s.".formatted(zone.getZoneName(), date)));

        BigDecimal chargeable = q.actualWeight().max(rate.getMinChargeableWeight());
        ZoneRateSlab slab = slabs.findByRate(companyId, rate.getId()).stream()
                .filter(s -> s.covers(chargeable))
                .findFirst()
                .orElseThrow(() -> new CustomerRateNotSetException(
                        "No weight slab of zone '%s' covers %s kg.".formatted(zone.getZoneName(),
                                chargeable.stripTrailingZeros().toPlainString())));

        BigDecimal freight = money(chargeable.multiply(slab.getRatePerKg()));
        BigDecimal oda = q.odaApplicable() ? rate.getOdaCharge() : BigDecimal.ZERO;
        BigDecimal fuel = money(freight.multiply(rate.getFuelSurchargePercent()).divide(HUNDRED, 6, RoundingMode.HALF_UP));
        BigDecimal declared = q.declaredValue() == null ? BigDecimal.ZERO : q.declaredValue();
        BigDecimal fov = money(declared.multiply(rate.getFovPercent()).divide(HUNDRED, 6, RoundingMode.HALF_UP));
        BigDecimal total = freight.add(rate.getDocketCharge()).add(rate.getMathadiCharge())
                .add(rate.getPackCharge()).add(oda).add(fuel).add(fov);
        return new Quote(zone.getId(), zone.getZoneName(), q.actualWeight(), chargeable, slab.getRatePerKg(),
                freight, rate.getDocketCharge(), rate.getMathadiCharge(), rate.getPackCharge(), oda, fuel, fov,
                money(total));
    }

    // ------------------------------------------------------------------ helpers

    private void requireValidSlabs(List<ZoneRateSlab> sorted) {
        for (int i = 0; i < sorted.size(); i++) {
            ZoneRateSlab s = sorted.get(i);
            if (s.getMaxWeight() == null && i < sorted.size() - 1) {
                throw new BusinessRuleException("Only the last weight slab may have no upper limit.");
            }
            if (i > 0) {
                ZoneRateSlab prev = sorted.get(i - 1);
                if (s.getMinWeight().compareTo(prev.getMaxWeight()) < 0) {
                    throw new BusinessRuleException("Weight slabs overlap at %s kg."
                            .formatted(s.getMinWeight().stripTrailingZeros().toPlainString()));
                }
            }
        }
    }

    private ZoneRateView view(UUID companyId, PricingZone zone, ZoneRate rate) {
        // customerService.getById is a company read, but keep the same flush-first rule as
        // PricingZoneServiceImpl.view so a dirty rate is never flushed under another binding.
        rates.flush();
        return new ZoneRateView(rate, zone, customerName(zone.getCustomerId()), slabs.findByRate(companyId, rate.getId()));
    }

    /** Display name, or null when the customer was soft-deleted (the rate stays readable, just unnamed). */
    private String customerName(UUID customerId) {
        try {
            return customerService.getById(customerId).displayName();
        } catch (ResourceNotFoundException ignored) {
            return null;
        }
    }

    private PricingZone loadZone(UUID id, UUID companyId) {
        return zones.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("PricingZone", id));
    }

    private ZoneRate loadRate(PricingZone zone, UUID companyId) {
        return rates.findByZone(companyId, zone.getId())
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, zone.getId()));
    }

    private static BigDecimal orZero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Customer rates belong to a company."));
    }

    private String actor() {
        return SecurityUtils.getCurrentUserId().map(UUID::toString).orElse("system");
    }
}
