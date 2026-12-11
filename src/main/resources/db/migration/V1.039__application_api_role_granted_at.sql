-- Null on rows written before this column: which roles Entra already holds is not known here.
alter table application_api add column role_granted_at timestamp;
