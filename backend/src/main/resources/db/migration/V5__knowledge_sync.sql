-- Adapted from Unity Catalog ontology, Apache-2.0.
create table uc_knowledge_sources (
    id uuid not null primary key,
    display_name varchar(200) not null,
    description varchar(4096),
    create_request_id uuid,
    create_requester varchar(255),
    create_time timestamp(6) not null,
    update_time timestamp(6) not null,
    constraint uq_knowledge_sources_request unique (create_request_id)
);
create table uc_knowledge_sync_runs (
    id uuid not null primary key,
    source_id uuid not null,
    run_id bigint not null,
    state varchar(16) not null,
    created_count bigint not null,
    replaced_count bigint not null,
    unchanged_count bigint not null,
    failed_count bigint not null,
    dropped_count bigint not null,
    create_time timestamp(6) not null,
    last_merge_time timestamp(6),
    finish_time timestamp(6),
    constraint uq_sync_runs_source_run unique (source_id, run_id)
);
create table uc_knowledge_sync_keys (
    id uuid not null primary key,
    source_id uuid not null,
    external_id varchar(512) not null,
    record_type varchar(8),
    record_id uuid,
    content_hash varchar(64),
    source_update_time timestamp(6),
    last_seen_run_id bigint not null,
    last_outcome varchar(16) not null,
    constraint uq_sync_keys_source_external unique (source_id, external_id)
);

alter table uc_knowledge_sync_runs add column stale_count bigint default 0 not null;
alter table uc_knowledge_sync_runs add column pending_drop bigint default 0 not null;
alter table uc_knowledge_sync_runs add column message varchar(512);
alter table uc_knowledge_sync_runs add foreign key(source_id) references uc_knowledge_sources(id) on delete cascade;
alter table uc_knowledge_sync_keys add foreign key(source_id) references uc_knowledge_sources(id) on delete cascade;
