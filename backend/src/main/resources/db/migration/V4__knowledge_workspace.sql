-- Serialize graph mutations, including first publication and cross-domain checks.
create table oc_write_lock(id integer primary key);
insert into oc_write_lock values(1);

-- Keep identity reservations across revisions and removal/restoration.
create table oc_identity(
    id uuid primary key,
    domain_id uuid not null references uc_domains(id) on delete cascade,
    kind varchar(16) not null
);
insert into oc_identity select id,domain_id,page_type from uc_pages;

create table oc_page_revision(
    page_id uuid not null references oc_identity(id) on delete cascade,
    revision bigint not null,
    published boolean not null,
    content text not null,
    created_at timestamp with time zone default current_timestamp not null,
    primary key(page_id,revision)
);
create index oc_ref_target on uc_page_asset_links(asset_type,asset_uuid);
create table oc_asset_tag(
    asset_name varchar(256) not null,
    tag_key varchar(256) not null,
    tag_value varchar(512) not null,
    primary key(asset_name,tag_key)
);
alter table uc_page_asset_links add column table_name varchar(256);
