-- Unity Catalog PostgreSQL V55, V56 adapted for the page-only index (Apache-2.0).
create table uc_knowledge_terms (
    id uuid not null primary key,
    record_type varchar(8) not null,
    record_id uuid not null,
    field varchar(16) not null,
    term varchar(128) not null,
    tf integer not null,
    field_length integer not null,
    constraint uq_knowledge_terms_record_field_term unique (record_id, field, term)
);

create index idx_knowledge_terms_term on uc_knowledge_terms (term);

alter table uc_knowledge_terms add foreign key (record_id) references uc_pages(id) on delete cascade;
