package com.courier.modules.crossing.infrastructure;

import com.courier.modules.crossing.domain.HubReceivedQueries.DispatchLeg;
import com.courier.modules.crossing.domain.HubReceivedQueries.Filter;
import com.courier.modules.crossing.domain.HubReceivedQueries.ManifestRef;
import com.courier.modules.crossing.domain.HubReceivedQueries.ReceivedScan;
import com.courier.modules.crossing.domain.HubReceivedQueries.Totals;
import com.courier.shared.config.JpaAuditingConfig;
import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the real Flyway migrations against a scratch MySQL schema and checks the Hub Reports
 * "received" queries: only DISPATCHED -> IN_SCAN / READY_FOR_MANIFEST entries at this hub,
 * this company, inside the range count. Skipped unless {@code SECURITY_IT_DB_URL} is set
 * (same switch as {@code CustomerBoxRateRepositoryTest}). Never point it at a database that
 * holds data you care about.
 */
@DataJpaTest
@Import({JpaAuditingConfig.class, JpaHubReceivedQueries.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "SECURITY_IT_DB_URL", matches = ".+")
@TestPropertySource(properties = {
        "spring.datasource.url=${SECURITY_IT_DB_URL}",
        "spring.datasource.username=${SECURITY_IT_DB_USER:root}",
        "spring.datasource.password=${SECURITY_IT_DB_PASSWORD:}",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class JpaHubReceivedQueriesTest {

    private static final Instant T = Instant.parse("2026-12-30T06:00:00Z");
    private static final Instant FROM = Instant.parse("2026-12-29T18:30:00Z");
    private static final Instant TO = Instant.parse("2026-12-30T18:30:00Z");

    @Autowired private JpaHubReceivedQueries queries;
    @Autowired private EntityManager em;

    private final UUID company = TimeOrderedUuid.generate();
    private final UUID otherCompany = TimeOrderedUuid.generate();
    private final UUID hub = TimeOrderedUuid.generate();
    private final UUID otherHub = TimeOrderedUuid.generate();
    private final UUID origin = TimeOrderedUuid.generate();
    private final UUID manifest = TimeOrderedUuid.generate();
    private UUID direct;
    private UUID crossing;

    @BeforeEach
    void seed() {
        em.createNativeQuery("set foreign_key_checks = 0").executeUpdate();
        insertManifest(manifest, company, "MFT-HUBIT-1");

        direct = insertShipment(company, "SHP-HUBIT-1", "AWB-HUBIT-1", 3, "10.000");
        history(company, direct, origin, manifest, "DISPATCHED", "MANIFEST_CREATED", T.minusSeconds(7200));
        history(company, direct, hub, manifest, "IN_SCAN", "DISPATCHED", T);

        crossing = insertShipment(company, "SHP-HUBIT-2", "AWB-HUBIT-2", 2, "5.000");
        history(company, crossing, origin, manifest, "DISPATCHED", "MANIFEST_CREATED", T.minusSeconds(3600));
        history(company, crossing, hub, null, "READY_FOR_MANIFEST", "DISPATCHED", T.plusSeconds(60));

        UUID elsewhere = insertShipment(company, "SHP-HUBIT-3", "AWB-HUBIT-3", 1, "1.000");
        history(company, elsewhere, otherHub, manifest, "IN_SCAN", "DISPATCHED", T);

        UUID yesterday = insertShipment(company, "SHP-HUBIT-4", "AWB-HUBIT-4", 1, "1.000");
        history(company, yesterday, hub, manifest, "IN_SCAN", "DISPATCHED", FROM.minusSeconds(1));

        UUID unloaded = insertShipment(company, "SHP-HUBIT-5", "AWB-HUBIT-5", 1, "1.000");
        history(company, unloaded, hub, null, "READY_FOR_MANIFEST", "MANIFEST_CREATED", T);

        UUID foreign = insertShipment(otherCompany, "SHP-HUBIT-6", "AWB-HUBIT-6", 1, "1.000");
        history(otherCompany, foreign, hub, manifest, "IN_SCAN", "DISPATCHED", T);
        em.flush();
    }

    @Test
    void receivedListsOnlyThisHubsReceiveScansInRangeNewestFirst() {
        List<ReceivedScan> rows = queries.received(filter(null), PageRequest.of(0, 20)).getContent();

        assertThat(rows).extracting(ReceivedScan::shipmentNumber).containsExactly("SHP-HUBIT-2", "SHP-HUBIT-1");
        assertThat(rows.get(1).manifestId()).isEqualTo(manifest);
        assertThat(rows.get(1).boxes()).isEqualTo(3);
        assertThat(rows.get(1).weight()).isEqualByComparingTo("10");
    }

    @Test
    void pagingReportsTheFullTotal() {
        var page = queries.received(filter(null), PageRequest.of(0, 1));

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getTotalElements()).isEqualTo(2);
    }

    @Test
    void totalsAreSummedInTheDatabase() {
        Totals totals = queries.totals(filter(null));

        assertThat(totals.count()).isEqualTo(2);
        assertThat(totals.boxes()).isEqualTo(5);
        assertThat(totals.weight()).isEqualByComparingTo("15");
    }

    @Test
    void searchMatchesShipmentTrackingAndManifestNumbers() {
        assertThat(queries.received(filter("awb-hubit-2"), PageRequest.of(0, 20)).getContent())
                .extracting(ReceivedScan::shipmentNumber).containsExactly("SHP-HUBIT-2");
        assertThat(queries.received(filter("mft-hubit"), PageRequest.of(0, 20)).getContent())
                .extracting(ReceivedScan::shipmentNumber).containsExactly("SHP-HUBIT-1");
        assertThat(queries.totals(filter("100%")).count()).isZero();
    }

    @Test
    void dispatchLegsAndManifestRefs() {
        List<DispatchLeg> legs = queries.dispatchLegs(company, Set.of(direct, crossing));
        assertThat(legs).hasSize(2).allSatisfy(l -> {
            assertThat(l.fromBranchId()).isEqualTo(origin);
            assertThat(l.manifestId()).isEqualTo(manifest);
        });

        assertThat(queries.manifests(company, Set.of(manifest)))
                .containsExactly(new ManifestRef(manifest, "MFT-HUBIT-1", origin));
        assertThat(queries.manifests(otherCompany, Set.of(manifest))).isEmpty();
    }

    private Filter filter(String search) {
        return new Filter(company, hub, FROM, TO, search);
    }

    private void insertManifest(UUID id, UUID companyId, String number) {
        em.createNativeQuery("insert into manifests (id, company_id, manifest_number, booking_branch_id, "
                        + "created_at, updated_at) values (uuid_to_bin(?1), uuid_to_bin(?2), ?3, uuid_to_bin(?4), now(), now())")
                .setParameter(1, id.toString()).setParameter(2, companyId.toString())
                .setParameter(3, number).setParameter(4, origin.toString())
                .executeUpdate();
    }

    private UUID insertShipment(UUID companyId, String number, String awb, int boxes, String weight) {
        UUID id = TimeOrderedUuid.generate();
        em.createNativeQuery("insert into shipments (id, company_id, shipment_number, tracking_number, booking_date, "
                        + "booking_branch_id, pickup_pincode, delivery_pincode, sender_name, sender_address, "
                        + "sender_contact, receiver_name, receiver_address, receiver_contact, service_type_id, "
                        + "payment_mode_id, actual_weight, chargeable_weight, number_of_packages, to_city, "
                        + "created_at, updated_at) values (uuid_to_bin(?1), uuid_to_bin(?2), ?3, ?4, '2026-12-29', "
                        + "uuid_to_bin(?5), '411001', '440001', 'S', 'A', '1', 'R', 'B', '2', uuid_to_bin(?5), "
                        + "uuid_to_bin(?5), ?6, ?6, ?7, 'Nagpur', now(), now())")
                .setParameter(1, id.toString()).setParameter(2, companyId.toString())
                .setParameter(3, number).setParameter(4, awb).setParameter(5, origin.toString())
                .setParameter(6, new java.math.BigDecimal(weight)).setParameter(7, boxes)
                .executeUpdate();
        return id;
    }

    private void history(UUID companyId, UUID shipment, UUID branch, UUID manifestId, String status,
                         String previous, Instant at) {
        em.createNativeQuery("insert into shipment_status_history (id, company_id, shipment_id, branch_id, "
                        + "manifest_id, status, previous_status, changed_at, created_at, updated_at) values "
                        + "(uuid_to_bin(?1), uuid_to_bin(?2), uuid_to_bin(?3), uuid_to_bin(?4), uuid_to_bin(?5), "
                        + "?6, ?7, ?8, now(), now())")
                .setParameter(1, TimeOrderedUuid.generate().toString()).setParameter(2, companyId.toString())
                .setParameter(3, shipment.toString()).setParameter(4, branch.toString())
                .setParameter(5, manifestId == null ? null : manifestId.toString())
                .setParameter(6, status).setParameter(7, previous).setParameter(8, at)
                .executeUpdate();
    }
}
