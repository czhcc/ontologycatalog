create table oc_business_source (
    code varchar(32) primary key,
    display_name varchar(128) not null,
    driver varchar(32) not null,
    host varchar(255) not null,
    port integer not null,
    database_name varchar(128) not null,
    login_name varchar(128) not null,
    encrypted_password text not null,
    allowed_schemas text not null,
    pool_size integer not null,
    enabled boolean not null,
    revision bigint not null
);
alter table oc_source_config add column data_source varchar(32) default 'default' not null;
