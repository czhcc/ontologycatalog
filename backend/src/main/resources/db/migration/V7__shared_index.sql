-- V3's unnamed page FK varies by vendor. Preserve rows and enforce both lifecycles.
create table oc_terms_v7 (
    id uuid primary key,
    record_type varchar(8) not null,
    record_id uuid not null,
    field varchar(16) not null,
    term varchar(128) not null,
    tf integer not null,
    field_length integer not null,
    page_ref uuid references uc_pages(id) on delete cascade,
    snippet_ref uuid references uc_snippets(id) on delete cascade,
    constraint oc_term_target check (
      (record_type='PAGE' and page_ref is not null and page_ref=record_id and snippet_ref is null)
      or (record_type='SNIPPET' and snippet_ref is not null and snippet_ref=record_id and page_ref is null)
    ),
    unique(record_type, record_id, field, term)
);
insert into oc_terms_v7 select id,record_type,record_id,field,term,tf,field_length,record_id,null from uc_knowledge_terms;
drop table uc_knowledge_terms;
alter table oc_terms_v7 rename to uc_knowledge_terms;
create index idx_knowledge_terms_term on uc_knowledge_terms(term);
create index oc_terms_page on uc_knowledge_terms(page_ref);
create index oc_terms_snippet on uc_knowledge_terms(snippet_ref);
