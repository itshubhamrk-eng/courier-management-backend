-- Short Shipment Report: one row per shipment left short at an In Scan (not every package scanned,
-- or reported not physically available). Open while received_at is NULL; a later In Scan of the
-- shipment closes it. Written by ShipmentShortageRecorder from V181 on.
CREATE TABLE shipment_shortages (
    id                  BINARY(16)   NOT NULL,
    company_id          BINARY(16)   NOT NULL,
    shipment_id         BINARY(16)   NOT NULL,
    tracking_number     VARCHAR(50)  NOT NULL,
    shipment_number     VARCHAR(50)  NULL,
    manifest_id         BINARY(16)   NULL,
    manifest_number     VARCHAR(50)  NULL,
    receiving_branch_id BINARY(16)   NOT NULL,
    packages_scanned    INT          NULL,
    packages_total      INT          NULL,
    ticket_number       VARCHAR(20)  NULL,
    reported_at         TIMESTAMP(6) NOT NULL,
    received_at         TIMESTAMP(6) NULL,
    received_branch_id  BINARY(16)   NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_shipment_shortages_reported (company_id, reported_at),
    KEY idx_shipment_shortages_shipment (company_id, shipment_id)
);

-- Backfill from the shortage tickets In Scan raised before this table existed. Their subject is
-- "Short shipment received — N shipment(s) (MANIFEST)" and the description ends
-- "... still showing DISPATCHED: AWB1, AWB2 (2 of 3 packages scanned)." A shipment no longer
-- DISPATCHED counts as received (at its current location, time of its last change).
INSERT INTO shipment_shortages
    (id, company_id, shipment_id, tracking_number, shipment_number, manifest_id, manifest_number,
     receiving_branch_id, packages_scanned, packages_total, ticket_number, reported_at,
     received_at, received_branch_id, created_at, updated_at, deleted, version)
WITH RECURSIVE src AS (
    SELECT t.company_id, t.ticket_number, t.related_branch_id, t.created_at,
           CASE WHEN t.subject LIKE '%shipment(s) (%)'
                THEN SUBSTRING_INDEX(SUBSTRING_INDEX(t.subject, 'shipment(s) (', -1), ')', 1) END AS manifest_number,
           TRIM(TRAILING '.' FROM SUBSTRING_INDEX(t.description, 'DISPATCHED: ', -1)) AS list
    FROM tickets t
    WHERE t.deleted = 0
      AND t.subject LIKE 'Short shipment received%'
      AND t.related_branch_id IS NOT NULL
      AND t.description LIKE '%DISPATCHED: %'
), parts AS (
    SELECT company_id, ticket_number, related_branch_id, created_at, manifest_number,
           CAST(TRIM(SUBSTRING_INDEX(list, ', ', 1)) AS CHAR(200)) AS item,
           CAST(IF(LOCATE(', ', list) > 0, SUBSTRING(list, LOCATE(', ', list) + 2), NULL) AS CHAR(10000)) AS rest
    FROM src
    UNION ALL
    SELECT company_id, ticket_number, related_branch_id, created_at, manifest_number,
           CAST(TRIM(SUBSTRING_INDEX(rest, ', ', 1)) AS CHAR(200)),
           CAST(IF(LOCATE(', ', rest) > 0, SUBSTRING(rest, LOCATE(', ', rest) + 2), NULL) AS CHAR(10000))
    FROM parts
    WHERE rest IS NOT NULL
)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.company_id, sh.id, sh.tracking_number, sh.shipment_number,
       sh.manifest_id, p.manifest_number, p.related_branch_id,
       CASE WHEN p.item LIKE '% (% of % packages scanned)'
            THEN CAST(SUBSTRING_INDEX(SUBSTRING_INDEX(p.item, ' (', -1), ' of', 1) AS UNSIGNED) ELSE 0 END,
       CASE WHEN p.item LIKE '% (% of % packages scanned)'
            THEN CAST(SUBSTRING_INDEX(SUBSTRING_INDEX(p.item, ' of ', -1), ' packages', 1) AS UNSIGNED)
            ELSE sh.number_of_packages END,
       p.ticket_number, p.created_at,
       CASE WHEN sh.status <> 'DISPATCHED' THEN sh.updated_at END,
       CASE WHEN sh.status <> 'DISPATCHED' THEN sh.current_location_id END,
       NOW(6), NOW(6), 0, 0
FROM parts p
JOIN shipments sh ON sh.company_id = p.company_id AND sh.deleted = 0
                 -- byte comparison: the CTE's strings carry the connection collation, not the table's
                 AND BINARY sh.tracking_number = BINARY TRIM(SUBSTRING_INDEX(p.item, ' (', 1))
WHERE p.item <> '';
