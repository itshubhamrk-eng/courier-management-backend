package com.courier.modules.shipment.application;

import com.courier.modules.shipment.api.dto.ShipmentActivityEntryResponse;
import com.courier.modules.shipment.domain.BranchLookupPort;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.shared.activity.application.ActivityActorResolver;
import com.courier.shared.activity.domain.ActivityLog;
import com.courier.shared.activity.domain.ActivityLogRepository;
import com.courier.shared.activity.domain.ActivityStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShipmentActivityServiceTest {

    private final UUID companyId = UUID.randomUUID();
    private final UUID shipmentId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID hubId = UUID.randomUUID();
    private final Instant t0 = Instant.parse("2026-12-01T10:00:00Z");

    private ShipmentService shipmentService;
    private ActivityLogRepository repository;
    private ActivityActorResolver resolver;
    private BranchLookupPort branches;
    private ShipmentActivityService service;

    @BeforeEach
    void setUp() {
        shipmentService = mock(ShipmentService.class);
        repository = mock(ActivityLogRepository.class);
        resolver = mock(ActivityActorResolver.class);
        branches = mock(BranchLookupPort.class);
        service = new ShipmentActivityService(shipmentService, repository, resolver, branches, new ObjectMapper());

        Shipment shipment = new Shipment();
        shipment.setId(shipmentId);
        shipment.setCompanyId(companyId);
        when(shipmentService.getById(shipmentId)).thenReturn(shipment);
        when(branches.findBranch(hubId, companyId))
                .thenReturn(Optional.of(new BranchLookupPort.BranchRef(hubId, "PUNE_HUB", "Pune Hub", true)));
        when(resolver.resolve(any())).thenReturn(Map.of(userId, new ActivityActorResolver.ActivityActor("Asha Shah", "Nagpur Main")));
    }

    private ActivityLog row(String action, Instant at, String oldJson, String newJson, String actorName, String actorBranch) {
        return ActivityLog.builder().companyId(companyId).userId(userId).username("asha@demo.test")
                .module("Shipment").action(action).entityType("Shipment").entityId(shipmentId.toString())
                .oldValue(oldJson).newValue(newJson).status(ActivityStatus.SUCCESS).occurredAt(at)
                .actorName(actorName).actorBranch(actorBranch).build();
    }

    private ShipmentStatusHistory step(ShipmentStatus status, ShipmentStatus previous, Instant at) {
        ShipmentStatusHistory h = ShipmentStatusHistory.builder().shipmentId(shipmentId).status(status)
                .previousStatus(previous).branchId(hubId).changedBy(userId).changedAt(at).build();
        h.setCompanyId(companyId);
        return h;
    }

    @Test
    void editShowsEachFieldOldAndNewWithStampedUserAndBranch() {
        when(repository.findByCompanyIdAndModuleAndEntityTypeAndEntityIdOrderByOccurredAtAsc(
                eq(companyId), anyString(), anyString(), eq(shipmentId.toString()))).thenReturn(List.of(
                row("SHIPMENT_EDITED", t0, "{\"actualWeight\":2.5,\"receiverContact\":\"9876543210\"}",
                        "{\"actualWeight\":4.2,\"receiverContact\":\"9876543211\"}", "Ravi Kumar", "Pune Hub")));
        when(shipmentService.getHistory(shipmentId)).thenReturn(List.of());

        List<ShipmentActivityEntryResponse> out = service.history(shipmentId);

        assertThat(out).hasSize(1);
        ShipmentActivityEntryResponse e = out.get(0);
        assertThat(e.kind()).isEqualTo("EDIT");
        assertThat(e.title()).isEqualTo("Shipment edited");
        assertThat(e.userName()).isEqualTo("Ravi Kumar");
        assertThat(e.userBranch()).isEqualTo("Pune Hub");
        assertThat(e.changes()).extracting(ShipmentActivityEntryResponse.Change::field)
                .containsExactly("actualWeight", "receiverContact");
        assertThat(e.changes().get(0).oldValue()).isEqualTo(2.5);
        assertThat(e.changes().get(0).newValue()).isEqualTo(4.2);
    }

    @Test
    void tbbEditHidesMoneyChangesFromNonAdminButKeepsTheRest() {
        com.courier.modules.master.application.TbbChargeVisibility tbb =
                mock(com.courier.modules.master.application.TbbChargeVisibility.class);
        when(tbb.hides(any())).thenReturn(true);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "tbbVisibility", tbb);
        when(repository.findByCompanyIdAndModuleAndEntityTypeAndEntityIdOrderByOccurredAtAsc(
                eq(companyId), anyString(), anyString(), eq(shipmentId.toString()))).thenReturn(List.of(
                row("SHIPMENT_EDITED", t0,
                        "{\"actualWeight\":2.5,\"chargeableWeight\":3,\"declaredValue\":500,\"freight\":100,"
                                + "\"ratePerKg\":20,\"otherCharges\":10,\"odaCharge\":0,\"gstAmount\":18,\"netAmount\":128}",
                        "{\"actualWeight\":4.2,\"chargeableWeight\":5,\"declaredValue\":600,\"freight\":150,"
                                + "\"ratePerKg\":30,\"otherCharges\":12,\"odaCharge\":5,\"gstAmount\":27,\"netAmount\":194}",
                        "Ravi Kumar", "Pune Hub")));
        when(shipmentService.getHistory(shipmentId)).thenReturn(List.of());

        assertThat(service.history(shipmentId).get(0).changes()).extracting(ShipmentActivityEntryResponse.Change::field)
                .containsExactly("actualWeight", "chargeableWeight", "declaredValue");

        when(tbb.hides(any())).thenReturn(false);
        assertThat(service.history(shipmentId).get(0).changes()).hasSize(9);
    }

    @Test
    void statusStepWithActivityRowIsNotRepeatedAndLegacyStepIsAdded() {
        when(repository.findByCompanyIdAndModuleAndEntityTypeAndEntityIdOrderByOccurredAtAsc(
                eq(companyId), anyString(), anyString(), eq(shipmentId.toString()))).thenReturn(List.of(
                row("STATUS_DISPATCHED", t0.plusSeconds(3600), "{\"status\":\"MANIFEST_CREATED\"}",
                        "{\"status\":\"DISPATCHED\",\"branchId\":\"" + hubId + "\"}", null, null)));
        when(shipmentService.getHistory(shipmentId)).thenReturn(List.of(
                step(ShipmentStatus.BOOKED, null, t0),                                       // legacy, no activity row
                step(ShipmentStatus.DISPATCHED, ShipmentStatus.MANIFEST_CREATED, t0.plusSeconds(3602)))); // same step

        List<ShipmentActivityEntryResponse> out = service.history(shipmentId);

        assertThat(out).extracting(ShipmentActivityEntryResponse::title).containsExactly("Status: Dispatched", "Booked");
        ShipmentActivityEntryResponse dispatched = out.get(0);
        assertThat(dispatched.location()).isEqualTo("Pune Hub (PUNE_HUB)");
        assertThat(dispatched.userName()).isEqualTo("Asha Shah");     // unstamped row: resolved now
        assertThat(dispatched.userBranch()).isEqualTo("Nagpur Main");
        assertThat(dispatched.changes()).singleElement().satisfies(c -> {
            assertThat(c.field()).isEqualTo("status");
            assertThat(c.oldValue()).isEqualTo("MANIFEST_CREATED");
        });
        assertThat(out.get(1).kind()).isEqualTo("BOOKED");
        assertThat(out.get(1).changes()).isEmpty();
    }

    @Test
    void vendorLocationIsNamedWithoutItsCode() {
        UUID vendorId = UUID.randomUUID();
        when(branches.findBranch(vendorId, companyId)).thenReturn(Optional.of(new BranchLookupPort.BranchRef(
                vendorId, "VND-HYDERABAD-EXPRESS-LOGISTICS", "Hyderabad Express Logistics", true, "PICKUP_DELIVERY_PARTNER")));
        when(repository.findByCompanyIdAndModuleAndEntityTypeAndEntityIdOrderByOccurredAtAsc(
                eq(companyId), anyString(), anyString(), eq(shipmentId.toString()))).thenReturn(List.of(
                row("STATUS_DISPATCHED", t0, "{\"status\":\"MANIFEST_CREATED\"}",
                        "{\"status\":\"DISPATCHED\",\"branchId\":\"" + vendorId + "\"}", null, null)));
        when(shipmentService.getHistory(shipmentId)).thenReturn(List.of());

        assertThat(service.history(shipmentId)).singleElement()
                .satisfies(e -> assertThat(e.location()).isEqualTo("Hyderabad Express Logistics"));
    }

    @Test
    void viewsAreMarkedSoTheyCanBeHidden() {
        when(repository.findByCompanyIdAndModuleAndEntityTypeAndEntityIdOrderByOccurredAtAsc(
                eq(companyId), anyString(), anyString(), eq(shipmentId.toString()))).thenReturn(List.of(
                row("SHIPMENT_VIEWED", t0, null, "{\"shipmentNumber\":\"X-1\"}", "Asha Shah", null)));
        when(shipmentService.getHistory(shipmentId)).thenReturn(List.of());

        assertThat(service.history(shipmentId)).singleElement().satisfies(e -> {
            assertThat(e.kind()).isEqualTo("VIEW");
            assertThat(e.changes()).isEmpty();
        });
    }
}
