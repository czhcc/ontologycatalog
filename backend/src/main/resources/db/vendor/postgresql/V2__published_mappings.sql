-- Each saved model is immutable. Only publish updates the live UC projection.
create table oc_revision (
    domain_id uuid not null references uc_domains(id),
    revision bigint not null,
    published boolean not null,
    model text not null,
    created_at timestamptz not null default now(),
    primary key (domain_id, revision)
);
create index oc_latest_published on oc_revision(domain_id, revision desc) where published;
alter table uc_pages add foreign key (domain_id) references uc_domains(id);
alter table uc_page_asset_links add foreign key (page_id) references uc_pages(id) on delete cascade;
create table oc_object_key (
    class_id uuid primary key references uc_pages(id) on delete cascade,
    api_name text not null,
    key_property text not null,
    title_property text not null
);
create table oc_source_key (
    link_id uuid primary key references uc_page_asset_links(id) on delete cascade,
    schema_name text not null, table_name text not null, key_column text not null
);
create table oc_link_mapping (
    relationship_id uuid primary key references uc_pages(id) on delete cascade,
    api_name text not null,
    inverse_name text not null,
    method text not null check (method in ('FOREIGN_KEY','JOIN_TABLE','OBJECT_BACKED')),
    foreign_property text,
    join_table text, source_column text, target_column text,
    backing_class text, source_link text, target_link text
);
