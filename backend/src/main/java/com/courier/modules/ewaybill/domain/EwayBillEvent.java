package com.courier.modules.ewaybill.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * One call made to an E-Way Bill provider (V189). Payloads are masked JSON of this
 * system's own request / result records, never raw HTTP and never a credential.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(
        name = "eway_bill_events",
        indexes = {
                @Index(name = "idx_eway_bill_events_bill", columnList = "company_id, eway_bill_id, attempted_at"),
                @Index(name = "idx_eway_bill_events_outcome", columnList = "company_id, outcome, attempted_at")
        })
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class EwayBillEvent extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "eway_bill_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID ewayBillId;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation", nullable = false, length = 12)
    private EwayBillOperation operation;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "request_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID requestId;

    @Column(name = "provider_name", length = 30)
    private String providerName;

    @Column(name = "gstin", length = 15)
    private String gstin;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 12)
    private EwayBillAttemptOutcome outcome;

    @Column(name = "message", length = 1000)
    private String message;

    @Column(name = "request_payload", columnDefinition = "MEDIUMTEXT")
    private String requestPayload;

    @Column(name = "response_payload", columnDefinition = "MEDIUMTEXT")
    private String responsePayload;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "attempted_at", nullable = false)
    private Instant attemptedAt;
}
