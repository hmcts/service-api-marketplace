-- Names and email addresses are read from Entra by object id. The columns are dropped in a
-- later migration, once no running build writes them.
alter table marketplace_user
    alter column email drop not null,
    alter column first_name drop not null,
    alter column last_name drop not null;
