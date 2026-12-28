-- AI fraud, KYC and moderation checks could never be saved: these columns are
-- PostgreSQL enum types, but Hibernate sends the values as VARCHAR (the same
-- bug V11 fixed for reward_claims). Converts them to VARCHAR + CHECK.
--
-- Non-destructive (existing rows are kept) and safe to run more than once.
-- On a database that Flyway does not manage, run it by hand:
--   psql -U postgres -d crowdspark --single-transaction -v ON_ERROR_STOP=1 -f V19__fix_ai_check_enum_columns.sql

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = current_schema() AND table_name = 'project_fraud_checks'
                 AND column_name = 'status' AND udt_name = 'fraud_check_status') THEN
        ALTER TABLE project_fraud_checks ALTER COLUMN status DROP DEFAULT;
        ALTER TABLE project_fraud_checks ALTER COLUMN status TYPE VARCHAR(20) USING status::text;
        ALTER TABLE project_fraud_checks ALTER COLUMN status SET DEFAULT 'PENDING';
        ALTER TABLE project_fraud_checks ADD CONSTRAINT project_fraud_checks_status_check
            CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED'));
        DROP TYPE IF EXISTS fraud_check_status;
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = current_schema() AND table_name = 'kyc_document_ai_checks'
                 AND column_name = 'status' AND udt_name = 'kyc_check_status') THEN
        ALTER TABLE kyc_document_ai_checks ALTER COLUMN status DROP DEFAULT;
        ALTER TABLE kyc_document_ai_checks ALTER COLUMN status TYPE VARCHAR(20) USING status::text;
        ALTER TABLE kyc_document_ai_checks ALTER COLUMN status SET DEFAULT 'PENDING';
        ALTER TABLE kyc_document_ai_checks ADD CONSTRAINT kyc_document_ai_checks_status_check
            CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED'));
        DROP TYPE IF EXISTS kyc_check_status;
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = current_schema() AND table_name = 'content_moderation_checks'
                 AND column_name = 'status' AND udt_name = 'moderation_status') THEN
        ALTER TABLE content_moderation_checks ALTER COLUMN status DROP DEFAULT;
        ALTER TABLE content_moderation_checks ALTER COLUMN status TYPE VARCHAR(20) USING status::text;
        ALTER TABLE content_moderation_checks ALTER COLUMN status SET DEFAULT 'PENDING';
        ALTER TABLE content_moderation_checks ADD CONSTRAINT content_moderation_checks_status_check
            CHECK (status IN ('PENDING', 'CLEAR', 'FLAGGED', 'FAILED'));
        DROP TYPE IF EXISTS moderation_status;
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = current_schema() AND table_name = 'content_moderation_checks'
                 AND column_name = 'content_type' AND udt_name = 'content_type') THEN
        ALTER TABLE content_moderation_checks ALTER COLUMN content_type TYPE VARCHAR(20) USING content_type::text;
        ALTER TABLE content_moderation_checks ADD CONSTRAINT content_moderation_checks_content_type_check
            CHECK (content_type IN ('PROJECT', 'COMMENT'));
        DROP TYPE IF EXISTS content_type;
    END IF;
END $$;
