-- A compilation is a private, resumable proposal, separate from the domain version history.
CREATE TABLE oc_semantic_job (
    id UUID PRIMARY KEY,
    domain_code VARCHAR(63) NOT NULL,
    actor VARCHAR(128) NOT NULL,
    started BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    attempt UUID NOT NULL,
    heartbeat BIGINT NOT NULL,
    payload TEXT NOT NULL
);
CREATE INDEX oc_semantic_history ON oc_semantic_job(actor,domain_code,started);
