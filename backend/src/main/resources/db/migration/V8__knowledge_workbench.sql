create table oc_source_config (
    source_id uuid primary key references uc_knowledge_sources(id) on delete cascade,
    kind varchar(32) not null,
    enabled boolean not null,
    domain_id uuid references uc_domains(id) on delete set null,
    base_url varchar(2048),
    revision bigint not null
);
-- Audit snapshots must outlive source removal and snippet replacement.
create table oc_snippet_promotions (
    id uuid primary key,
    source_id uuid not null,
    source_name varchar(200) not null,
    external_id varchar(512) not null,
    content_hash varchar(64) not null,
    target_id uuid not null references oc_identity(id) on delete cascade,
    revision bigint not null,
    snapshot text not null,
    created_at timestamp with time zone default current_timestamp not null
);
create index oc_origin_target on oc_snippet_promotions(target_id);
create table oc_sync_errors (
    id uuid primary key,
    run_uuid uuid not null references uc_knowledge_sync_runs(id) on delete cascade,
    external_id varchar(512),
    outcome varchar(16) not null,
    reason varchar(512) not null
);
create index oc_errors_run on oc_sync_errors(run_uuid);
