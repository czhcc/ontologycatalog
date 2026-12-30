-- All profiles created before V18 use Chat Completions.
ALTER TABLE oc_model_profile ADD COLUMN model_type VARCHAR(16) DEFAULT 'CHAT' NOT NULL;
ALTER TABLE oc_model_profile ADD COLUMN dimensions INTEGER;
ALTER TABLE oc_model_profile ADD CONSTRAINT oc_model_profile_type_check
    CHECK ((model_type = 'CHAT' AND dimensions IS NULL)
        OR (model_type = 'EMBEDDING' AND (dimensions IS NULL OR dimensions > 0)));
