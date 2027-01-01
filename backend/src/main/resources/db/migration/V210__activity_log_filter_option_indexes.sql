-- Activity Log filter dropdowns (GET /activity-logs/filter-options) run three
-- "select distinct <column> ... where company_id = ?" queries. No index had module, action or
-- entity_type after company_id, so each query read every row of the company (2.8 s on prod).
-- With these, MySQL answers each from the index alone.
CREATE INDEX idx_activity_logs_company_module ON activity_logs (company_id, module);
CREATE INDEX idx_activity_logs_company_action ON activity_logs (company_id, action);
CREATE INDEX idx_activity_logs_company_entity_type ON activity_logs (company_id, entity_type);
