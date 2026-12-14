-- The titles of the APIs the application held when the request was submitted, as its emails list them.
alter table production_request add column apis text[] not null default '{}';
