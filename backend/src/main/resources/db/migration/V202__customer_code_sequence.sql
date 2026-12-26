-- One row per company: the counter behind generated customer codes (AMBX001, AMBX002, ...).
-- Same shape and contract as company_ticket_sequences (native upsert only, never JPA).
-- Existing customers keep the codes they have.
CREATE TABLE company_customer_sequences (
    company_id     BINARY(16) NOT NULL,
    sequence_value BIGINT NOT NULL,
    PRIMARY KEY (company_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Customers: per-company customer-code counter';
