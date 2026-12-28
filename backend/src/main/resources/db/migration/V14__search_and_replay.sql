create table oc_request_idempotency(actor varchar(80) references oc_user,request_id uuid, fingerprint char(64) not null,page_id uuid not null,primary key(actor,request_id));
create index oc_search_cover on uc_knowledge_terms(record_type,term,record_id);
create index oc_review_versions on oc_review(page_id,revision);
