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

        assertThat(repository.findActive(COMPANY, CUSTOMER, district))
                .get().extracting(CustomerBoxRate::getId).isEqualTo(saved.getId());
    }

    @Test
    void findActiveIgnoresInactiveRows() {
        UUID district = TimeOrderedUuid.generate();
        save(COMPANY, district, "300", ZoneStatus.INACTIVE, false);

        assertThat(repository.findActive(COMPANY, CUSTOMER, district)).isEmpty();
    }

    @Test
    void findActiveIgnoresSoftDeletedRows() {
        UUID district = TimeOrderedUuid.generate();
        save(COMPANY, district, "300", ZoneStatus.ACTIVE, true);

        assertThat(repository.findActive(COMPANY, CUSTOMER, district)).isEmpty();
    }

    @Test
    void findActiveSkipsADeletedRowAndFindsItsLiveReplacement() {
        UUID district = TimeOrderedUuid.generate();
        save(COMPANY, district, "250", ZoneStatus.ACTIVE, true);
        CustomerBoxRate live = save(COMPANY, district, "300", ZoneStatus.ACTIVE, false);

        assertThat(repository.findActive(COMPANY, CUSTOMER, district))
                .get().extracting(CustomerBoxRate::getId).isEqualTo(live.getId());
    }

    @Test
    void findActiveIsScopedToCompanyAndCustomer() {
        UUID district = TimeOrderedUuid.generate();
        save(OTHER_COMPANY, district, "300", ZoneStatus.ACTIVE, false);

        assertThat(repository.findActive(COMPANY, CUSTOMER, district)).isEmpty();
        assertThat(repository.findActive(OTHER_COMPANY, TimeOrderedUuid.generate(), district)).isEmpty();
        assertThat(repository.findActive(OTHER_COMPANY, CUSTOMER, district)).isPresent();
    }

    private CustomerBoxRate save(UUID companyId, UUID districtId, String rate, ZoneStatus status,
                                 boolean deleted) {
        CompanyContext.setCompanyId(companyId);
        try {
            CustomerBoxRate row = CustomerBoxRate.builder()
                    .customerId(CUSTOMER)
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
}
