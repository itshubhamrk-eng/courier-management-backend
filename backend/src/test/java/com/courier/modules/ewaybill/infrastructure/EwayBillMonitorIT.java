package com.courier.modules.ewaybill.infrastructure;

import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome;
import com.courier.modules.ewaybill.domain.EwayBillMonitorRow;
import com.courier.modules.ewaybill.domain.EwayBillMonitorView;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillRepository.BillRef;
import com.courier.modules.ewaybill.domain.EwayBillStatus;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.config.JpaAuditingConfig;
import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The E-Way Bill queries on the real schema (scratch MySQL only). */
@DataJpaTest
@Import(JpaAuditingConfig.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "SECURITY_IT_DB_URL", matches = ".+")
@TestPropertySource(properties = {
        "spring.datasource.url=${SECURITY_IT_DB_URL}",
        "spring.datasource.username=${SECURITY_IT_DB_USER:root}",
        "spring.datasource.password=${SECURITY_IT_DB_PASSWORD:}",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class EwayBillMonitorIT {

    private static final PageRequest PAGE = PageRequest.of(0, 100);

    @Autowired private ShipmentRepository shipments;
    @Autowired private EwayBillRepository bills;
    @Autowired private CompanyEwayBillConfigRepository configs;
    @Autowired private EntityManager em;

    private final UUID company = TimeOrderedUuid.generate();
    private final UUID branch = TimeOrderedUuid.generate();
    private final Instant now = Instant.now();

    private Shipment shipment(UUID companyId, ShipmentStatus status) {
        String no = "E-" + UUID.randomUUID().toString().substring(0, 12);
        Shipment s = Shipment.builder().shipmentNumber(no).trackingNumber(no)
                .bookingDate(LocalDate.of(2026, 12, 1)).bookingBranchId(branch)
                .deliveryBranchId(TimeOrderedUuid.generate())
                .pickupPincode("411001").deliveryPincode("560001")
                .senderName("Sender").senderAddress("a").senderContact("0")
                .receiverName("r").receiverAddress("a").receiverContact("0")
                .serviceTypeId(TimeOrderedUuid.generate()).paymentModeId(TimeOrderedUuid.generate())
                .actualWeight(BigDecimal.ONE).chargeableWeight(BigDecimal.ONE)
                .declaredValue(BigDecimal.ONE).status(status).build();
        s.setCompanyId(companyId);
        return shipments.saveAndFlush(s);
    }

    private EwayBill bill(UUID companyId, ShipmentStatus shipmentStatus, EwayBillStatus status, String number,
                          java.util.function.Consumer<EwayBill> more) {
        EwayBill b = EwayBill.builder().shipmentId(shipment(companyId, shipmentStatus).getId()).status(status)
                .invoiceNumber("INV").invoiceDate(LocalDate.of(2026, 12, 1)).invoiceValue(BigDecimal.TEN)
                .ewayBillNumber(number).build();
        more.accept(b);
        b.setCompanyId(companyId);
        return bills.saveAndFlush(b);
    }

    private Set<UUID> in(EwayBillMonitorView view, UUID branchId) {
        Set<UUID> ids = new HashSet<>();
        bills.monitor(company, view.name(), branchId, now.plus(Duration.ofHours(24)), now.minus(Duration.ofDays(12)),
                PAGE).map(EwayBillMonitorRow::billId).forEach(ids::add);
        assertThat(bills.monitorCount(company, view.name(), branchId, now.plus(Duration.ofHours(24)),
                now.minus(Duration.ofDays(12)))).isEqualTo(ids.size());
        return ids;
    }

    @Test
    void eachBillAppearsOnlyWhereItBelongs() {
        Map<EwayBillMonitorView, Set<UUID>> expected = new EnumMap<>(EwayBillMonitorView.class);
        for (EwayBillMonitorView v : EwayBillMonitorView.values()) expected.put(v, new HashSet<>());
        java.util.function.BiConsumer<EwayBillMonitorView, EwayBill> put = (v, b) -> {
            if (v != null) expected.get(v).add(b.getId());
            expected.get(EwayBillMonitorView.ALL).add(b.getId());
        };
        for (UUID c : new UUID[]{company, TimeOrderedUuid.generate()}) {
            java.util.function.BiConsumer<EwayBillMonitorView, EwayBill> add = c.equals(company) ? put : (v, b) -> { };
            add.accept(EwayBillMonitorView.NEEDS_CORRECTION,
                    bill(c, ShipmentStatus.BOOKED, EwayBillStatus.FAILED, null, b -> { }));
            add.accept(EwayBillMonitorView.WAITING_RETRY, bill(c, ShipmentStatus.BOOKED, EwayBillStatus.FAILED, null,
                    b -> b.setNextRetryAt(now.plusSeconds(60))));
            add.accept(EwayBillMonitorView.EXPIRING, bill(c, ShipmentStatus.DISPATCHED, EwayBillStatus.GENERATED,
                    "100000000001", b -> b.setValidUntil(now.plus(Duration.ofHours(23)))));
            add.accept(EwayBillMonitorView.EXPIRING, bill(c, ShipmentStatus.DISPATCHED, EwayBillStatus.EXPIRED,
                    "100000000002", b -> b.setValidUntil(now.minus(Duration.ofHours(9)))));
            add.accept(null, bill(c, ShipmentStatus.DISPATCHED, EwayBillStatus.GENERATED, "100000000003",
                    b -> b.setValidUntil(now.plus(Duration.ofHours(25)))));
            add.accept(null, bill(c, ShipmentStatus.DELIVERED, EwayBillStatus.GENERATED, "100000000004",
                    b -> b.setValidUntil(now)));
            add.accept(EwayBillMonitorView.NO_VEHICLE, bill(c, ShipmentStatus.IN_SCAN,
                    EwayBillStatus.PART_A_GENERATED, "100000000005", b -> b.setPartAGeneratedAt(now)));
            add.accept(EwayBillMonitorView.NO_VEHICLE, bill(c, ShipmentStatus.BOOKED,
                    EwayBillStatus.PART_A_GENERATED, "100000000006",
                    b -> b.setPartAGeneratedAt(now.minus(Duration.ofDays(13)))));
            add.accept(null, bill(c, ShipmentStatus.BOOKED, EwayBillStatus.PART_A_GENERATED, "100000000007",
                    b -> b.setPartAGeneratedAt(now)));
            add.accept(EwayBillMonitorView.SHIPMENT_CANCELLED, bill(c, ShipmentStatus.CANCELLED,
                    EwayBillStatus.GENERATED, "100000000008", b -> b.setValidUntil(now)));
            add.accept(null, bill(c, ShipmentStatus.CANCELLED, EwayBillStatus.FAILED, null, b -> { }));
            bill(c, ShipmentStatus.CANCELLED, EwayBillStatus.CANCELLED, "100000000009", b -> { });
            EwayBill partBFailed = bill(c, ShipmentStatus.DISPATCHED, EwayBillStatus.FAILED, "100000000010",
                    b -> b.setValidUntil(now.plus(Duration.ofHours(23))));
            add.accept(EwayBillMonitorView.NEEDS_CORRECTION, partBFailed);
            add.accept(EwayBillMonitorView.EXPIRING, partBFailed);
        }

        for (EwayBillMonitorView v : EwayBillMonitorView.values()) {
            assertThat(in(v, null)).as(v.name()).isEqualTo(expected.get(v));
            assertThat(in(v, branch)).as(v + " of the booking branch").isEqualTo(expected.get(v));
            assertThat(in(v, TimeOrderedUuid.generate())).as(v + " of another branch").isEmpty();
        }
    }

    @Test
    void jobQueriesPickTheRightBills() {
        EwayBill due = bill(company, ShipmentStatus.BOOKED, EwayBillStatus.FAILED, null,
                b -> b.setNextRetryAt(now.minusSeconds(1)));
        EwayBill stuck = bill(company, ShipmentStatus.BOOKED, EwayBillStatus.PART_A_PENDING, null,
                b -> b.setNextRetryAt(now.minusSeconds(1)));
        bill(company, ShipmentStatus.BOOKED, EwayBillStatus.PART_A_PENDING, null, b -> { });
        bill(company, ShipmentStatus.BOOKED, EwayBillStatus.FAILED, null, b -> b.setNextRetryAt(now.plusSeconds(60)));
        bill(company, ShipmentStatus.CANCELLED, EwayBillStatus.FAILED, null, b -> b.setNextRetryAt(now.minusSeconds(1)));
        assertThat(bills.findDueForRecovery(now, PAGE)).filteredOn(r -> r.companyId().equals(company))
                .extracting(BillRef::billId).containsExactlyInAnyOrder(due.getId(), stuck.getId());

        EwayBill past = bill(company, ShipmentStatus.DISPATCHED, EwayBillStatus.GENERATED, "100000000011",
                b -> b.setValidUntil(now.minusSeconds(60)));
        EwayBill pastFailed = bill(company, ShipmentStatus.DISPATCHED, EwayBillStatus.FAILED, "100000000013",
                b -> b.setValidUntil(now.minusSeconds(50)));
        assertThat(bills.findShipmentNumbersHolding("100000000013", past.getId(), company)).hasSize(1);
        assertThat(bills.findShipmentNumbersHolding("100000000013", pastFailed.getId(), company)).isEmpty();
        assertThat(bills.findPastValidity(now, PAGE)).as("no GSP account")
                .noneMatch(r -> r.companyId().equals(company));
        CompanyEwayBillConfig config = new CompanyEwayBillConfig();
        config.setCompanyId(company);
        config.setGstin("27AAPFU0939F1ZV");
        config.setEnabled(true);
        configs.saveAndFlush(config);
        assertThat(bills.findPastValidity(now, PAGE)).filteredOn(r -> r.companyId().equals(company))
                .extracting(BillRef::billId).containsExactly(past.getId(), pastFailed.getId());

        EwayBill refused = bill(company, ShipmentStatus.BOOKED, EwayBillStatus.FAILED, null,
                b -> b.setLastAttemptOutcome(EwayBillAttemptOutcome.ACCOUNT));
        EwayBill delivered = bill(company, ShipmentStatus.DELIVERED, EwayBillStatus.FAILED, null,
                b -> b.setLastAttemptOutcome(EwayBillAttemptOutcome.ACCOUNT));
        EwayBill issued = bill(company, ShipmentStatus.BOOKED, EwayBillStatus.GENERATED, "100000000012",
                b -> b.setLastAttemptOutcome(EwayBillAttemptOutcome.ACCOUNT));
        assertThat(bills.resumeAfterAccountFix(company, now)).isEqualTo(1);
        em.clear();
        assertThat(bills.findByIdWithinCompany(refused.getId(), company).orElseThrow().getNextRetryAt()).isNotNull();
        assertThat(bills.findByIdWithinCompany(issued.getId(), company).orElseThrow().getNextRetryAt()).isNull();
        assertThat(bills.findByIdWithinCompany(delivered.getId(), company).orElseThrow().getNextRetryAt())
                .as("no bill after delivery").isNull();
        assertThat(bills.countInvoices(refused.getShipmentId(), company)).isZero();
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.courier.modules.ewaybill.domain.EwayBillDispatchRepository dispatches;

    @Test
    void leftOverDispatchIsFoundAndRemoved() {
        var row = com.courier.modules.ewaybill.domain.EwayBillDispatch.builder().vehicleNumber("KA01CD5678")
                .transportMode("ROAD").fromBranchId(branch)
                .shipmentIds(com.courier.modules.ewaybill.domain.EwayBillDispatch.join(java.util.List.of(branch, company)))
                .build();
        row.setCompanyId(company);
        dispatches.saveAndFlush(row);
        em.clear();
        assertThat(dispatches.findLeftOver(now.minusSeconds(60), PAGE)).noneMatch(d -> d.getId().equals(row.getId()));
        assertThat(dispatches.findLeftOver(Instant.now().plusSeconds(60), PAGE))
                .filteredOn(d -> d.getId().equals(row.getId())).singleElement()
                .satisfies(d -> assertThat(d.shipments()).containsExactly(branch, company));

        dispatches.remove(row.getId(), company);
        em.clear();
        assertThat(dispatches.findById(row.getId())).isEmpty();
    }
}
