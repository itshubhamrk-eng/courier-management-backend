package com.courier.modules.shipment.domain;

import com.courier.shared.config.JpaAuditingConfig;
import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Search by a scanned label, and the late-shipment query, on the real schema (scratch MySQL only). */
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
class ShipmentLabelSearchIT {

    @Autowired
    private ShipmentRepository shipments;
    @Autowired
    private EntityManager em;

    private Shipment save(UUID company, String number, String awb) {
        Shipment s = Shipment.builder().shipmentNumber(number).trackingNumber(awb)
                .bookingDate(LocalDate.of(2026, 11, 1)).bookingBranchId(TimeOrderedUuid.generate())
                .pickupPincode("000000").deliveryPincode("000000")
                .senderName("s").senderAddress("a").senderContact("0")
                .receiverName("r").receiverAddress("a").receiverContact("0")
                .serviceTypeId(TimeOrderedUuid.generate()).paymentModeId(TimeOrderedUuid.generate())
                .actualWeight(BigDecimal.ONE).chargeableWeight(BigDecimal.ONE)
                .declaredValue(BigDecimal.ONE).status(ShipmentStatus.BOOKED).build();
        s.setCompanyId(company);
        return shipments.saveAndFlush(s);
    }

    private List<String> search(UUID company, String text) {
        ShipmentCriteria criteria = new ShipmentCriteria(null, null, null, null, null, null, null, null, null,
                null, null, text, null, null, null);
        return shipments.findAll(ShipmentSpecifications.matching(criteria)).stream()
                .filter(s -> company.equals(s.getCompanyId())).map(Shipment::getShipmentNumber).toList();
    }

    @Test
    void aScannedLabelFindsItsShipmentByShipmentNumberOrAwb() {
        UUID company = TimeOrderedUuid.generate();
        save(company, "PUN-000103", "27010000103");
        save(company, "PUN-000104", "27010000104");

        assertThat(search(company, "pun-000103-002")).containsExactly("PUN-000103");
        assertThat(search(company, "27010000104-001")).containsExactly("PUN-000104");
        assertThat(search(company, "PUN-000999-001")).isEmpty();
    }

    @Test
    void lateShipmentsCarryTheirShipmentNumber() {
        UUID company = TimeOrderedUuid.generate();
        Shipment s = save(company, "PUN-000105", "27010000105");
        ShipmentStatusHistory booked = ShipmentStatusHistory.builder().shipmentId(s.getId())
                .status(ShipmentStatus.BOOKED).changedAt(Instant.now().minus(Duration.ofHours(30))).build();
        booked.setCompanyId(company);
        em.persist(booked);
        em.flush();

        assertThat(shipments.findSlaBreachCandidates(company, Instant.now(), 24, 24, 24, 24, 24))
                .extracting(ShipmentRepository.ShipmentSlaCandidateRow::getShipmentNumber)
                .containsExactly("PUN-000105");
    }
}
