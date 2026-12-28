-- Adapted from Unity Catalog ontology PostgreSQL migrations V35 to V44 (Apache-2.0).
create table uc_domains (
    id uuid not null,
    domain_id varchar(63) not null,
    tag_key varchar(256) not null,
    draft boolean not null,
    icon_name varchar(64),
    icon_color varchar(7),
    subtitle varchar(280),
    description varchar(4096),
    create_time timestamp(6) not null,
    update_time timestamp(6) not null,
    constraint uc_domains_pkey primary key (id),
    constraint uq_domains_domain_id unique (domain_id),
    constraint uq_domains_tag_key unique (tag_key)
);

create table uc_pages (
    id uuid not null primary key,
    domain_id uuid not null,
    display_name varchar(200) not null,
    published_display_name varchar(280),
    body text,
    synonyms_json text,
    description varchar(4096),
    state varchar(16) not null,
    owner_id varchar(255),
    create_request_id uuid,
    create_requester varchar(255),
    create_time timestamp(6) not null,
    update_time timestamp(6) not null,
    page_type varchar(16) default 'DEFAULT' not null,
    datatype varchar(16),
    applies_to uuid,
    origin uuid,
    destination uuid,
    cardinality varchar(16),
    axioms text,
    mapping_type varchar(32),
    mapping_uuid uuid,
    page_column varchar(255),
    constraint uq_pages_request unique (create_request_id),
    constraint uq_pages_published_name unique (domain_id, published_display_name)
);

create index idx_pages_domain on uc_pages (domain_id);

create index idx_pages_applies_to on uc_pages (applies_to);

create index idx_pages_origin on uc_pages (origin);

create index idx_pages_destination on uc_pages (destination);

create index idx_pages_mapping_uuid on uc_pages (mapping_uuid);

create table uc_page_asset_links (
    id uuid not null primary key,
    page_id uuid not null,
    category varchar(32) not null,
    asset_type varchar(32) not null,
    asset_scope_id varchar(64),
    asset_uuid uuid,
    asset_url varchar(2048),
    create_time timestamp(6) not null
);

create index idx_page_links_page on uc_page_asset_links (page_id);

create index idx_page_links_asset on uc_page_asset_links (asset_uuid);
