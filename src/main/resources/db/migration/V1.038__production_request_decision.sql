-- decided_by is the admin's Entra object id, the identifier the audit trail records them under.
alter table production_request add column decision_message text;
alter table production_request add column decided_by       text;
alter table production_request add column decided_at       timestamp;
