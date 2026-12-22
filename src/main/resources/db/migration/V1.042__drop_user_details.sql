alter table marketplace_user
    drop column email,
    drop column first_name,
    drop column last_name;

alter table production_request
    drop column security_contact;
