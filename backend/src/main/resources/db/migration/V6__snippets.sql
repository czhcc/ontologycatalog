-- Adapted from Unity Catalog ontology, Apache-2.0.
create table uc_snippets (
    id uuid not null primary key,
    source_id uuid not null,
    external_id varchar(512) not null,
    body text,
    synonyms_json text,
    content_hash varchar(64) not null,
    source_update_time timestamp(6),
    create_time timestamp(6) not null,
    display_name varchar(200)
);
create index idx_snippets_source on uc_snippets (source_id);
create index idx_snippets_create_time on uc_snippets (create_time);
create table uc_snippet_asset_links (
    id uuid not null primary key,
    snippet_id uuid not null,
    position integer not null,
    category varchar(16) not null,
    asset_type varchar(32) not null,
    asset_scope_id varchar(64),
    asset_uuid uuid,
    asset_url varchar(2048)
);
create index idx_snippet_links_snippet on uc_snippet_asset_links (snippet_id);
create index idx_snippet_links_asset on uc_snippet_asset_links (asset_uuid);

alter table uc_snippets add foreign key(source_id) references uc_knowledge_sources(id) on delete cascade;
alter table uc_snippets add unique(source_id,external_id);
alter table uc_snippet_asset_links add column table_name varchar(256);
alter table uc_snippet_asset_links add column column_name varchar(256);
alter table uc_snippet_asset_links add foreign key(snippet_id) references uc_snippets(id) on delete cascade;
