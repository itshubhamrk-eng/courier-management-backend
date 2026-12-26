package com.courier.modules.customerpricing.domain;

import com.courier.shared.company.CompanyContext;
import com.courier.shared.config.JpaAuditingConfig;
import com.courier.shared.domain.TimeOrderedUuid;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the real Flyway migrations against a scratch MySQL schema and checks the query that
 * prices a per-box booking: only an ACTIVE, not deleted row of that company, customer and
 * district counts. Skipped unless {@code SECURITY_IT_DB_URL} is set (same switch as
 * {@code SecurityIncidentRepositoryTest}), with {@code SECURITY_IT_DB_USER} /
 * {@code SECURITY_IT_DB_PASSWORD}. Never point it at a database that holds data you care about.
 */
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
class CustomerBoxRateRepositoryTest {

    private static final UUID COMPANY = TimeOrderedUuid.generate();
    private static final UUID OTHER_COMPANY = TimeOrderedUuid.generate();
    private static final UUID CUSTOMER = TimeOrderedUuid.generate();
    private static final UUID FROM = TimeOrderedUuid.generate();

    @Autowired
    private CustomerBoxRateRepository repository;

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void findActiveReturnsTheActiveRow() {
        UUID district = TimeOrderedUuid.generate();
        CustomerBoxRate saved = save(COMPANY, district, "300", ZoneStatus.ACTIVE, false);

        assertThat(repository.findActive(COMPANY, CUSTOMER, FROM, district))
                .get().extracting(CustomerBoxRate::getId).isEqualTo(saved.getId());
    }

    @Test
    void findActiveIgnoresInactiveRows() {
        UUID district = TimeOrderedUuid.generate();
        save(COMPANY, district, "300", ZoneStatus.INACTIVE, false);

        assertThat(repository.findActive(COMPANY, CUSTOMER, FROM, district)).isEmpty();
    }

    @Test
    void findActiveIgnoresSoftDeletedRows() {
        UUID district = TimeOrderedUuid.generate();
        save(COMPANY, district, "300", ZoneStatus.ACTIVE, true);

        assertThat(repository.findActive(COMPANY, CUSTOMER, FROM, district)).isEmpty();
    }

    @Test
    void findActiveSkipsADeletedRowAndFindsItsLiveReplacement() {
        UUID district = TimeOrderedUuid.generate();
        save(COMPANY, district, "250", ZoneStatus.ACTIVE, true);
        CustomerBoxRate live = save(COMPANY, district, "300", ZoneStatus.ACTIVE, false);

        assertThat(repository.findActive(COMPANY, CUSTOMER, FROM, district))
                .get().extracting(CustomerBoxRate::getId).isEqualTo(live.getId());
    }

    @Test
    void findActiveIsScopedToCompanyAndCustomer() {
        UUID district = TimeOrderedUuid.generate();
        save(OTHER_COMPANY, district, "300", ZoneStatus.ACTIVE, false);

        assertThat(repository.findActive(COMPANY, CUSTOMER, FROM, district)).isEmpty();
        assertThat(repository.findActive(OTHER_COMPANY, TimeOrderedUuid.generate(), FROM, district)).isEmpty();
        assertThat(repository.findActive(OTHER_COMPANY, CUSTOMER, FROM, district)).isPresent();
    }

    private CustomerBoxRate save(UUID companyId, UUID districtId, String rate, ZoneStatus status,
                                 boolean deleted) {
        return save(companyId, FROM, districtId, rate, status, deleted);
    }

    private CustomerBoxRate save(UUID companyId, UUID fromDistrictId, UUID districtId, String rate,
                                 ZoneStatus status, boolean deleted) {
        CompanyContext.setCompanyId(companyId);
        try {
            CustomerBoxRate row = CustomerBoxRate.builder()
                    .customerId(CUSTOMER)
                    .fromDistrictId(fromDistrictId)
                    .districtId(districtId)
                    .ratePerBox(new BigDecimal(rate))
                    .status(status)
                    .build();
            if (deleted) {
                row.softDelete(TimeOrderedUuid.generate());
            }
            return repository.saveAndFlush(row);
        } finally {
            CompanyContext.clear();
        }
    }

    @Test
    void twoRowsToOneDistrictFromDifferentDistrictsAreEachFoundByTheirOwnFrom() {
        UUID district = TimeOrderedUuid.generate();
        UUID otherFrom = TimeOrderedUuid.generate();
        CustomerBoxRate fromFrom = save(COMPANY, FROM, district, "300", ZoneStatus.ACTIVE, false);
        CustomerBoxRate fromOther = save(COMPANY, otherFrom, district, "200", ZoneStatus.ACTIVE, false);

        assertThat(repository.findActive(COMPANY, CUSTOMER, FROM, district))
                .get().extracting(CustomerBoxRate::getId).isEqualTo(fromFrom.getId());
        assertThat(repository.findActive(COMPANY, CUSTOMER, otherFrom, district))
                .get().extracting(CustomerBoxRate::getId).isEqualTo(fromOther.getId());
        assertThat(repository.findByCustomerAndDistricts(COMPANY, CUSTOMER, otherFrom, district))
                .get().extracting(CustomerBoxRate::getId).isEqualTo(fromOther.getId());
        assertThat(repository.lockByCustomerAndDistricts(COMPANY, CUSTOMER, FROM, district))
                .extracting(CustomerBoxRate::getId).containsExactly(fromFrom.getId());
        assertThat(repository.findByCustomerAndFromDistrict(COMPANY, CUSTOMER, otherFrom))
                .extracting(CustomerBoxRate::getId).containsExactly(fromOther.getId());
    }

    @Test
    void legacyRowWithoutFromIsNeverMatchedByANullFrom() {
        UUID district = TimeOrderedUuid.generate();
        save(COMPANY, null, district, "300", ZoneStatus.ACTIVE, false);

        assertThat(repository.findActive(COMPANY, CUSTOMER, null, district)).isEmpty();
        assertThat(repository.lockByCustomerAndDistricts(COMPANY, CUSTOMER, null, district)).isEmpty();
        assertThat(repository.findByCustomer(COMPANY, CUSTOMER))
                .anySatisfy(r -> assertThat(r.getFromDistrictId()).isNull());
    }
}
