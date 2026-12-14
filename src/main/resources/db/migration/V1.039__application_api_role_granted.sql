-- Existing rows count as granted; new rows start ungranted.
alter table application_api add column role_granted boolean not null default true;
alter table application_api alter column role_granted set default false;
