package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.customerpricing.application.PricingZoneCopyService.CopyResult;
import com.courier.modules.customerpricing.application.PricingZoneService.LocationInput;
import com.courier.modules.customerpricing.application.PricingZoneView.LocationView;
import com.courier.modules.customerpricing.application.ZoneRateService.SaveCommand;
import com.courier.modules.customerpricing.domain.FallbackScope;
import com.courier.modules.customerpricing.domain.PricingZone;
import com.courier.modules.customerpricing.domain.ZoneRate;
import com.courier.modules.customerpricing.domain.ZoneRateSlab;
import com.courier.modules.customerpricing.domain.ZoneStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PricingZoneCopyServiceImplTest {

    private static final UUID SOURCE = UUID.randomUUID();
    private static final UUID TARGET = UUID.randomUUID();
    private static final UUID D1 = UUID.randomUUID();
    private static final UUID D2 = UUID.randomUUID();
    private static final UUID C1 = UUID.randomUUID();
    private static final UUID C2 = UUID.randomUUID();

    @Mock PricingZoneService zoneService;
    @Mock ZoneRateService rateService;
    @Mock CustomerService customerService;
    @Mock AuditService auditService;

    private PricingZoneCopyServiceImpl service;
    private final List<PricingZoneView> sourceZones = new ArrayList<>();
    private final List<ZoneRateView> sourceRates = new ArrayList<>();
    private final List<PricingZoneView> targetZones = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new PricingZoneCopyServiceImpl(zoneService, rateService, customerService, auditService);
        stubCustomer(SOURCE, CustomerType.BUSINESS, "Alpha");
        stubCustomer(TARGET, CustomerType.BUSINESS, "Beta");
        when(zoneService.search(SOURCE, ZoneStatus.ACTIVE, null)).thenAnswer(i -> sourceZones);
        when(zoneService.search(TARGET, null, null)).thenAnswer(i -> targetZones);
        when(rateService.search(SOURCE)).thenAnswer(i -> sourceRates);
        when(zoneService.create(eq(TARGET), anyString(), any(), any(), anyList())).thenAnswer(i -> {
            PricingZone z = zone(TARGET, i.getArgument(1), i.getArgument(3), ZoneStatus.ACTIVE);
            return new PricingZoneView(z, "Beta", List.of(), false);
        });
    }

    // ---- helpers ----------------------------------------------------------------------------

    private void stubCustomer(UUID id, CustomerType type, String name) {
        Customer c = mock(Customer.class);
        when(c.getId()).thenReturn(id);
        when(c.getCustomerType()).thenReturn(type);
        when(c.displayName()).thenReturn(name);
        when(customerService.getById(id)).thenReturn(c);
    }

    private static PricingZone zone(UUID customerId, String name, FallbackScope scope, ZoneStatus status) {
        return PricingZone.builder().customerId(customerId).zoneName(name).description("d-" + name)
                .fallbackScope(scope).status(status).build();
    }

    private static LocationView loc(UUID district, UUID city) {
        return new LocationView(UUID.randomUUID(), district, "D", city, city == null ? null : "C");
    }

    private PricingZoneView addSource(String name, FallbackScope scope, boolean withRate, LocationView... locs) {
        PricingZone z = zone(SOURCE, name, scope, ZoneStatus.ACTIVE);
        PricingZoneView v = new PricingZoneView(z, "Alpha", List.of(locs), withRate);
        sourceZones.add(v);
        if (withRate) {
            sourceRates.add(rateView(z, ZoneStatus.ACTIVE));
        }
        return v;
    }

    private static ZoneRateView rateView(PricingZone z, ZoneStatus status) {
        ZoneRate r = ZoneRate.builder().zoneId(z.getId()).customerId(z.getCustomerId())
                .minChargeableWeight(new BigDecimal("15")).docketCharge(new BigDecimal("50"))
                .fuelSurchargePercent(new BigDecimal("5")).effectiveFrom(LocalDate.of(2026, 1, 1))
                .effectiveTo(LocalDate.of(2026, 12, 31)).status(status).build();
        ZoneRateSlab s = ZoneRateSlab.builder().rateId(r.getId()).minWeight(BigDecimal.ZERO)
                .ratePerKg(new BigDecimal("9")).build();
        return new ZoneRateView(r, z, "Alpha", List.of(s));
    }

    private PricingZoneView addTarget(String name, FallbackScope scope, boolean hasRate, LocationView... locs) {
        PricingZoneView v = new PricingZoneView(zone(TARGET, name, scope, ZoneStatus.ACTIVE), "Beta",
                List.of(locs), hasRate);
        targetZones.add(v);
        return v;
    }

    private void assertNothingWritten() {
        verify(zoneService, never()).create(any(), any(), any(), any(), any());
        verify(rateService, never()).save(any(), any());
    }

    // ---- tests ------------------------------------------------------------------------------

    @Test
    @DisplayName("copies active zones with their locations and rate cards")
    void copiesZonesLocationsAndRates() {
        addSource("West", null, true, loc(D1, null), loc(D2, C2));
        addSource("East", null, false, loc(UUID.randomUUID(), null));

        CopyResult r = service.copy(SOURCE, TARGET);

        assertThat(r).isEqualTo(new CopyResult(2, 3, 1));
        ArgumentCaptor<List<LocationInput>> locs = ArgumentCaptor.forClass(List.class);
        verify(zoneService).create(eq(TARGET), eq("West"), eq("d-West"), eq(null), locs.capture());
        assertThat(locs.getValue()).containsExactly(new LocationInput(D1, null), new LocationInput(D2, C2));
        ArgumentCaptor<SaveCommand> cmd = ArgumentCaptor.forClass(SaveCommand.class);
        verify(rateService).save(any(UUID.class), cmd.capture());
        assertThat(cmd.getValue().docketCharge()).isEqualByComparingTo("50");
        assertThat(cmd.getValue().fuelSurchargePercent()).isEqualByComparingTo("5");
        assertThat(cmd.getValue().effectiveFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(cmd.getValue().effectiveTo()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(cmd.getValue().slabs()).hasSize(1);
        assertThat(cmd.getValue().slabs().get(0).ratePerKg()).isEqualByComparingTo("9");
        assertThat(cmd.getValue().expectedVersion()).isNull();
    }

    @Test
    @DisplayName("a source catch-all rate lands on the target's existing catch-all zone")
    void appliesFallbackRateToExistingTargetCatchAll() {
        addSource("Rest of Maharashtra", FallbackScope.REST_OF_STATE, true);
        PricingZoneView targetFallback = addTarget("Rest of Maharashtra", FallbackScope.REST_OF_STATE, false);

        CopyResult r = service.copy(SOURCE, TARGET);

        assertThat(r).isEqualTo(new CopyResult(0, 0, 1));
        verify(rateService).save(eq(targetFallback.zone().getId()), any(SaveCommand.class));
        verify(zoneService, never()).create(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("a missing target catch-all zone is created with its scope")
    void createsMissingTargetCatchAll() {
        addSource("Out of Maharashtra", FallbackScope.OUT_OF_STATE, true);

        CopyResult r = service.copy(SOURCE, TARGET);

        assertThat(r).isEqualTo(new CopyResult(1, 0, 1));
        verify(zoneService).create(eq(TARGET), eq("Out of Maharashtra"), any(), eq(FallbackScope.OUT_OF_STATE), eq(List.of()));
        verify(rateService).save(any(UUID.class), any(SaveCommand.class));
    }

    @Test
    @DisplayName("refuses when the target catch-all zone already has a rate")
    void refusesWhenTargetCatchAllAlreadyRated() {
        addSource("Rest of Maharashtra", FallbackScope.REST_OF_STATE, true);
        addTarget("Rest of Maharashtra", FallbackScope.REST_OF_STATE, true);

        assertThatThrownBy(() -> service.copy(SOURCE, TARGET))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Rest of Maharashtra");
        assertNothingWritten();
    }

    @Test
    @DisplayName("a zone name clash is detected ignoring case and surrounding whitespace")
    void refusesDuplicateZoneNameIgnoringCaseAndWhitespace() {
        addSource(" west ", null, false, loc(D1, null));
        addTarget("West", null, false, loc(D2, null));

        assertThatThrownBy(() -> service.copy(SOURCE, TARGET))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("west");
        assertNothingWritten();
    }

    @Test
    @DisplayName("a whole-district source location clashes with a target city in that district")
    void refusesWholeDistrictAgainstTargetCity() {
        addSource("West", null, false, loc(D1, null));
        addTarget("Other", null, false, loc(D1, C1));

        assertThatThrownBy(() -> service.copy(SOURCE, TARGET)).isInstanceOf(BusinessRuleException.class);
        assertNothingWritten();
    }

    @Test
    @DisplayName("a source city clashes with a target whole-district location")
    void refusesCityAgainstTargetWholeDistrict() {
        addSource("West", null, false, loc(D1, C1));
        addTarget("Other", null, false, loc(D1, null));

        assertThatThrownBy(() -> service.copy(SOURCE, TARGET)).isInstanceOf(BusinessRuleException.class);
        assertNothingWritten();
    }

    @Test
    @DisplayName("different cities of one district do not clash")
    void differentCitiesDoNotClash() {
        addSource("West", null, false, loc(D1, C1));
        addTarget("Other", null, false, loc(D1, C2));

        assertThat(service.copy(SOURCE, TARGET)).isEqualTo(new CopyResult(1, 1, 0));
    }

    @Test
    @DisplayName("every clash is listed in a single message")
    void listsEveryClashInOneMessage() {
        addSource("West", null, false, loc(D1, null));
        addSource("East", null, false, loc(D2, null));
        addTarget("West", null, false, loc(UUID.randomUUID(), null));
        addTarget("East", null, false, loc(UUID.randomUUID(), null));

        assertThatThrownBy(() -> service.copy(SOURCE, TARGET))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("West").hasMessageContaining("East");
    }

    @Test
    @DisplayName("source and target must differ")
    void refusesSameCustomer() {
        assertThatThrownBy(() -> service.copy(SOURCE, SOURCE)).isInstanceOf(BusinessRuleException.class);
        assertNothingWritten();
    }

    @Test
    @DisplayName("an individual customer on either side is refused")
    void refusesIndividualCustomer() {
        stubCustomer(SOURCE, CustomerType.INDIVIDUAL, "Alpha");
        assertThatThrownBy(() -> service.copy(SOURCE, TARGET)).isInstanceOf(BusinessRuleException.class);

        stubCustomer(SOURCE, CustomerType.BUSINESS, "Alpha");
        stubCustomer(TARGET, CustomerType.INDIVIDUAL, "Beta");
        assertThatThrownBy(() -> service.copy(SOURCE, TARGET)).isInstanceOf(BusinessRuleException.class);
        assertNothingWritten();
    }

    @Test
    @DisplayName("a source with no active zones has nothing to copy")
    void refusesEmptySource() {
        assertThatThrownBy(() -> service.copy(SOURCE, TARGET))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Customer Alpha has no active pricing zones to copy.");
        assertNothingWritten();
    }

    @Test
    @DisplayName("an inactive source rate is copied and then deactivated")
    void copiesInactiveRateThenDeactivates() {
        PricingZoneView v = addSource("West", null, true, loc(D1, null));
        sourceRates.clear();
        sourceRates.add(rateView(v.zone(), ZoneStatus.INACTIVE));
        ArgumentCaptor<UUID> savedZone = ArgumentCaptor.forClass(UUID.class);

        service.copy(SOURCE, TARGET);

        verify(rateService).save(savedZone.capture(), any(SaveCommand.class));
        verify(rateService).deactivate(savedZone.getValue());
    }

    @Test
    @DisplayName("a successful copy is audited with its counts")
    void recordsAuditOnSuccess() {
        addSource("West", null, true, loc(D1, null));

        service.copy(SOURCE, TARGET);

        ArgumentCaptor<Map<String, Object>> details = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(eq(AuditAction.PRICING_ZONE_COPIED), eq("PricingZone"), eq(TARGET), details.capture());
        assertThat(details.getValue()).containsEntry("sourceCustomerId", SOURCE.toString())
                .containsEntry("targetCustomerId", TARGET.toString())
                .containsEntry("zonesCreated", 1).containsEntry("locationsCreated", 1)
                .containsEntry("ratesCopied", 1);
    }

    @Test
    @DisplayName("a source whose only zones are unrated catch-alls has nothing to copy")
    void refusesSourceWithOnlyUnratedCatchAlls() {
        addSource("Rest of Maharashtra", FallbackScope.REST_OF_STATE, false);
        addSource("Out of Maharashtra", FallbackScope.OUT_OF_STATE, false);
        addTarget("Rest of Maharashtra", FallbackScope.REST_OF_STATE, false);

        assertThatThrownBy(() -> service.copy(SOURCE, TARGET))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Customer Alpha has no active pricing zones to copy.");
        assertNothingWritten();
    }

    @Test
    @DisplayName("an ordinary source zone named like the target's catch-all zone is a clash")
    void refusesOrdinaryZoneNamedLikeTargetCatchAll() {
        addSource("Rest of Maharashtra", null, false, loc(D1, null));
        addTarget("Rest of Maharashtra", FallbackScope.REST_OF_STATE, false);

        assertThatThrownBy(() -> service.copy(SOURCE, TARGET))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Rest of Maharashtra");
        assertNothingWritten();
    }

    @Test
    @DisplayName("creating a missing target catch-all is a clash when an ordinary target zone has its name")
    void refusesCatchAllCreationWhenNameTaken() {
        addSource("Out of Maharashtra", FallbackScope.OUT_OF_STATE, true);
        addTarget("out of maharashtra", null, false, loc(D1, null));

        assertThatThrownBy(() -> service.copy(SOURCE, TARGET))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Out of Maharashtra");
        assertNothingWritten();
    }

    // ---- copy one zone's districts/cities into another customer's zone ------------------------

    private PricingZoneView zoneView(UUID customerId, String name, FallbackScope scope, LocationView... locs) {
        PricingZoneView v = new PricingZoneView(zone(customerId, name, scope, ZoneStatus.ACTIVE),
                customerId.equals(SOURCE) ? "Alpha" : "Beta", List.of(locs), false);
        when(zoneService.getById(v.zone().getId())).thenReturn(v);
        return v;
    }

    @Test
    @DisplayName("copies a zone's districts/cities into another customer's zone, skipping ones it already covers")
    void copiesLocationsSkippingCovered() {
        PricingZoneView from = zoneView(SOURCE, "Pune Local", null, loc(D1, C1), loc(D1, C2), loc(D2, null));
        PricingZoneView into = zoneView(TARGET, "Pune", null);
        targetZones.add(into);
        targetZones.add(new PricingZoneView(zone(TARGET, "West", null, ZoneStatus.ACTIVE), "Beta",
                List.of(new LocationView(UUID.randomUUID(), D1, "Pune", C2, "Hadapsar")), false));

        PricingZoneCopyService.LocationCopyResult result = service.copyLocations(from.zone().getId(), into.zone().getId());

        assertThat(result.added()).isEqualTo(2);
        assertThat(result.skipped()).singleElement().asString().contains("West");
        verify(zoneService).addLocation(into.zone().getId(), new LocationInput(D1, C1));
        verify(zoneService).addLocation(into.zone().getId(), new LocationInput(D2, null));
        verify(zoneService, never()).addLocation(into.zone().getId(), new LocationInput(D1, C2));
    }

    @Test
    @DisplayName("refuses copying into a catch-all zone, into itself, or from a zone with no locations")
    void refusesUnsuitableZones() {
        PricingZoneView from = zoneView(SOURCE, "Pune Local", null, loc(D1, C1));
        PricingZoneView empty = zoneView(SOURCE, "Empty", null);
        PricingZoneView catchAll = zoneView(TARGET, "Rest of Maharashtra", FallbackScope.REST_OF_STATE);
        PricingZoneView into = zoneView(TARGET, "Pune", null);

        assertThatThrownBy(() -> service.copyLocations(from.zone().getId(), catchAll.zone().getId()))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.copyLocations(from.zone().getId(), from.zone().getId()))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.copyLocations(empty.zone().getId(), into.zone().getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Empty");
        verify(zoneService, never()).addLocation(any(), any());
    }
}
