-- All V15 managed sources are PostgreSQL. Preserve codes, ACLs, password AAD and revisions.
alter table oc_business_source add column jdbc_url varchar(2048);
alter table oc_business_source add column driver_class_name varchar(255);
update oc_business_source
set jdbc_url = 'jdbc:postgresql://' || host || ':' || cast(port as varchar(5)) || '/' || database_name,
    driver_class_name = 'org.postgresql.Driver';
alter table oc_business_source alter column jdbc_url set not null;
alter table oc_business_source alter column driver_class_name set not null;
alter table oc_business_source rename column driver to database_type;
alter table oc_business_source drop column host;
alter table oc_business_source drop column port;
alter table oc_business_source drop column database_name;
