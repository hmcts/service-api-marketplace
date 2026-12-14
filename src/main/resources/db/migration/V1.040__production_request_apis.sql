-- The titles of the APIs the application held when the request was submitted, as its emails list them.
-- Null on requests submitted before this column.
alter table production_request add column apis text[];
