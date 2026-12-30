-- Based on agent-graph's V3 model profiles, shared by H2 and PostgreSQL.
CREATE TABLE oc_model_profile (
    id UUID PRIMARY KEY,
    name VARCHAR(80) NOT NULL UNIQUE,
    base_url VARCHAR(512) NOT NULL,
    model_name VARCHAR(200) NOT NULL,
    encrypted_key TEXT NOT NULL,
    enabled BOOLEAN NOT NULL,
    preferred BOOLEAN NOT NULL,
    version BIGINT NOT NULL,
    CHECK (NOT preferred OR enabled)
);
