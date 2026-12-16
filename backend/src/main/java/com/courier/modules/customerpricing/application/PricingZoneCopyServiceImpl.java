package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.customerpricing.application.PricingZoneService.LocationInput;
import com.courier.modules.customerpricing.application.PricingZoneView.LocationView;
import com.courier.modules.customerpricing.application.ZoneRateService.SaveCommand;
import com.courier.modules.customerpricing.application.ZoneRateService.SlabInput;
import com.courier.modules.customerpricing.domain.FallbackScope;
import com.courier.modules.customerpricing.domain.ZoneRate;
import com.courier.modules.customerpricing.domain.ZoneStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Composes {@link PricingZoneService} and {@link ZoneRateService} inside one transaction, so every
 * existing validation and audit record still runs and a failure rolls the whole copy back. A
 * read-only pre-flight lists every clash first, so the usual refusal never writes anything.
 *
 * <p>The target's auto-provisioned catch-all zones are not recreated: a source catch-all zone's rate
 * card is applied to the target's catch-all zone of the same scope.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PricingZoneCopyServiceImpl implements PricingZoneCopyService {

    private static final String ENTITY = "PricingZone";
    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final PricingZoneService zoneService;
    private final ZoneRateService rateService;
    private final CustomerService customerService;
    private final AuditService auditService;

    @Override
    @Transactional
    // Every inner write must be allowed too, or a partial copy would roll back with a 403 deep inside.
    @PreAuthorize(WRITE + " or (hasAuthority('PRICING_ZONE_CREATE') and hasAuthority('CUSTOMER_RATE_CREATE')"
            + " and hasAuthority('CUSTOMER_RATE_UPDATE'))")
    public CopyResult copy(UUID sourceCustomerId, UUID targetCustomerId) {
        if (Objects.equals(sourceCustomerId, targetCustomerId)) {
            throw new BusinessRuleException("Choose two different customers: a customer cannot be copied onto itself.");
        }
        Customer source = requireBusiness(customerService.getById(sourceCustomerId));
        Customer target = requireBusiness(customerService.getById(targetCustomerId));

        Map<UUID, ZoneRateView> sourceRates = new HashMap<>();
        for (ZoneRateView rv : rateService.search(source.getId())) {
            sourceRates.put(rv.zone().getId(), rv);
        }
        // Every TBB customer carries two auto-provisioned catch-all zones, so "nothing to copy" means no
        // ordinary zone and no rated catch-all, not merely no zones.
        List<PricingZoneView> sourceZones = zoneService.search(source.getId(), ZoneStatus.ACTIVE, null).stream()
                .filter(z -> !z.zone().isFallback() || sourceRates.containsKey(z.zone().getId())).toList();
        if (sourceZones.isEmpty()) {
            throw new BusinessRuleException("Customer %s has no active pricing zones to copy.".formatted(source.displayName()));
        }
        List<PricingZoneView> targetZones = zoneService.search(target.getId(), null, null);

        requireNoClashes(sourceZones, targetZones, target.displayName());

        Map<FallbackScope, PricingZoneView> targetFallbacks = new HashMap<>();
        targetZones.stream().filter(z -> z.zone().isFallback())
                .forEach(z -> targetFallbacks.put(z.zone().getFallbackScope(), z));

        int zones = 0;
        int locs = 0;
        int rates = 0;
        for (PricingZoneView sz : sourceZones) {
            ZoneRateView rate = sourceRates.get(sz.zone().getId());
            UUID newZoneId;
            if (sz.zone().isFallback()) {
                if (rate == null) {
                    continue; // nothing to apply
                }
                PricingZoneView existing = targetFallbacks.get(sz.zone().getFallbackScope());
                if (existing != null) {
                    newZoneId = existing.zone().getId();
                } else {
                    newZoneId = zoneService.create(target.getId(), sz.zone().getZoneName(), sz.zone().getDescription(),
                            sz.zone().getFallbackScope(), List.of()).zone().getId();
                    zones++;
                }
            } else {
                List<LocationInput> inputs = sz.locations().stream()
                        .map(l -> new LocationInput(l.districtId(), l.cityId())).toList();
                newZoneId = zoneService.create(target.getId(), sz.zone().getZoneName(), sz.zone().getDescription(),
                        null, inputs).zone().getId();
                zones++;
                locs += inputs.size();
            }
            if (rate != null) {
                rateService.save(newZoneId, toCommand(rate));
                if (rate.rate().getStatus() == ZoneStatus.INACTIVE) {
                    rateService.deactivate(newZoneId);
                }
                rates++;
            }
        }

        CopyResult result = new CopyResult(zones, locs, rates);
        log.info("Pricing setup copied from customer {} to {}: {}", source.getId(), target.getId(), result);
        auditService.record(AuditAction.PRICING_ZONE_COPIED, ENTITY, target.getId(), Map.of(
                "sourceCustomerId", source.getId().toString(), "targetCustomerId", target.getId().toString(),
                "zonesCreated", zones, "locationsCreated", locs, "ratesCopied", rates));
        return result;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITE + " or hasAuthority('PRICING_ZONE_CREATE')")
    public LocationCopyResult copyLocations(UUID sourceZoneId, UUID targetZoneId) {
        if (Objects.equals(sourceZoneId, targetZoneId)) {
            throw new BusinessRuleException("Choose a different zone to copy from: a zone cannot be copied onto itself.");
        }
        PricingZoneView source = zoneService.getById(sourceZoneId);
        PricingZoneView target = zoneService.getById(targetZoneId);
        if (target.zone().isFallback()) {
            throw new BusinessRuleException("A rest-of / out-of Maharashtra zone covers everything else, so it takes no districts or cities.");
        }
        if (source.locations().isEmpty()) {
            throw new BusinessRuleException("Zone %s has no districts or cities to copy.".formatted(source.zone().getZoneName()));
        }
        List<PricingZoneView> customerZones = zoneService.search(target.zone().getCustomerId(), null, null);
        int added = 0;
        List<String> skipped = new ArrayList<>();
        PricingZoneView latest = target;
        for (LocationView sl : source.locations()) {
            String coveredBy = customerZones.stream()
                    .filter(z -> z.locations().stream().anyMatch(tl -> overlaps(sl, tl)))
                    .map(z -> z.zone().getZoneName()).findFirst().orElse(null);
            if (coveredBy != null) {
                skipped.add("%s (already in zone %s)".formatted(label(sl), coveredBy));
                continue;
            }
            PricingZoneView after = zoneService.addLocation(targetZoneId, new LocationInput(sl.districtId(), sl.cityId()));
            if (after != null) {
                latest = after;
            }
            added++;
        }
        log.info("Copied {} location(s) from zone {} into zone {} ({} skipped)", added, sourceZoneId, targetZoneId, skipped.size());
        return new LocationCopyResult(added, skipped, latest);
    }

    private Customer requireBusiness(Customer c) {
        if (c.getCustomerType() != CustomerType.BUSINESS) {
            throw new BusinessRuleException("Pricing zones are for TBB customers; %s is an individual customer."
                    .formatted(c.displayName()));
        }
        return c;
    }

    private void requireNoClashes(List<PricingZoneView> sourceZones, List<PricingZoneView> targetZones, String targetName) {
        Set<String> targetNames = new HashSet<>();
        Map<FallbackScope, PricingZoneView> targetFallbacks = new HashMap<>();
        for (PricingZoneView tz : targetZones) {
            targetNames.add(key(tz.zone().getZoneName()));
            if (tz.zone().isFallback()) {
                targetFallbacks.put(tz.zone().getFallbackScope(), tz);
            }
        }
        List<String> clashes = new ArrayList<>();
        for (PricingZoneView sz : sourceZones) {
            String name = sz.zone().getZoneName().trim();
            if (sz.zone().isFallback()) {
                PricingZoneView tf = targetFallbacks.get(sz.zone().getFallbackScope());
                if (tf == null && targetNames.contains(key(name))) {
                    // The copy would have to create this catch-all, but its name is already taken.
                    clashes.add("zone '%s' already exists on %s".formatted(name, targetName));
                } else if (tf != null && tf.hasRate()) {
                    clashes.add("'%s' already has a rate card on %s".formatted(tf.zone().getZoneName(), targetName));
                }
                continue;
            }
            if (targetNames.contains(key(name))) {
                clashes.add("zone '%s' already exists on %s".formatted(name, targetName));
            }
            for (LocationView sl : sz.locations()) {
                for (PricingZoneView tz : targetZones) {
                    for (LocationView tl : tz.locations()) {
                        if (overlaps(sl, tl)) {
                            clashes.add("zone '%s' covers %s, which overlaps zone '%s' of %s"
                                    .formatted(name, label(sl), tz.zone().getZoneName(), targetName));
                        }
                    }
                }
            }
        }
        if (!clashes.isEmpty()) {
            throw new BusinessRuleException("Nothing was copied. " + String.join("; ", clashes) + ".");
        }
    }

    private static boolean overlaps(LocationView a, LocationView b) {
        return Objects.equals(a.districtId(), b.districtId())
                && (a.cityId() == null || b.cityId() == null || Objects.equals(a.cityId(), b.cityId()));
    }

    private static String label(LocationView l) {
        return l.cityName() != null ? l.cityName() + ", " + l.districtName() : l.districtName();
    }

    private static String key(String name) {
        return name == null ? "" : name.trim().toLowerCase();
    }

    private static SaveCommand toCommand(ZoneRateView view) {
        ZoneRate r = view.rate();
        List<SlabInput> slabs = view.slabs().stream()
                .map(s -> new SlabInput(s.getMinWeight(), s.getMaxWeight(), s.getRatePerKg())).toList();
        return new SaveCommand(r.getMinChargeableWeight(), r.getDocketCharge(), r.getMathadiCharge(), r.getPackCharge(),
                r.getOdaCharge(), r.getFuelSurchargePercent(), r.getFovPercent(), r.getEffectiveFrom(),
                r.getEffectiveTo(), slabs, null);
    }
}
