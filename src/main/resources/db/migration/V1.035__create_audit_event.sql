-- No foreign keys: a row outlives what it describes.
create table audit_event (
    id             bigint      generated always as identity primary key,
    occurred_at    timestamptz not null,
    action         text        not null,
    outcome        text        not null check (outcome in ('SUCCESS', 'FAILURE')),
    status         integer,
    actor_oid      text,
    target         text,
    endpoint       text,
    api            text,
    correlation_id text
);

create index audit_event_occurred_at_idx on audit_event (occurred_at);
create index audit_event_actor_idx on audit_event (actor_oid, occurred_at);
create index audit_event_target_idx on audit_event (target, occurred_at);

-- Append-only. Deletes pass only after the 6-year retention, so a purge needs no switch.
-- Guards against mistakes, not the table owner.
create function audit_event_append_only() returns trigger
    language plpgsql as $$
begin
    if tg_op = 'DELETE' and old.occurred_at < now() - interval '2191 days' then
        return old;
    end if;
    raise exception 'audit_event is append-only: % refused', tg_op;
end;
$$;

create trigger audit_event_append_only
    before update or delete on audit_event
    for each row execute function audit_event_append_only();

create function audit_event_no_truncate() returns trigger
    language plpgsql as $$
begin
    raise exception 'audit_event is append-only: TRUNCATE refused';
end;
$$;

create trigger audit_event_no_truncate
    before truncate on audit_event
    for each statement execute function audit_event_no_truncate();
