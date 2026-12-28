-- READ ONLY: run on a clone/staging database first. No credentials or row data selected.
BEGIN READ ONLY;
SELECT current_database(), current_schema(), version();
SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE' ORDER BY table_name;
SELECT table_name, column_name, data_type, udt_name, is_nullable, column_default
FROM information_schema.columns WHERE table_schema='public' ORDER BY table_name, ordinal_position;
SELECT c.relname AS table_name, con.conname, pg_get_constraintdef(con.oid) AS definition
FROM pg_constraint con JOIN pg_class c ON c.oid=con.conrelid JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' ORDER BY c.relname, con.conname;
SELECT tablename, indexname, indexdef FROM pg_indexes WHERE schemaname='public' ORDER BY tablename,indexname;
SELECT to_regclass('public.flyway_schema_history') AS flyway_history;
SELECT to_regclass('public.campaign_weekly_insights') AS v18, to_regclass('public.project_fraud_checks') AS v15,
       to_regclass('public.kyc_document_ai_checks') AS v16, to_regclass('public.content_moderation_checks') AS v17;
SELECT sequence_name, data_type, start_value, increment, minimum_value, maximum_value, cycle_option
FROM information_schema.sequences WHERE sequence_schema='public' ORDER BY sequence_name;
SELECT t.typname AS enum_name, e.enumsortorder, e.enumlabel
FROM pg_type t JOIN pg_enum e ON e.enumtypid=t.oid JOIN pg_namespace n ON n.oid=t.typnamespace
WHERE n.nspname='public' ORDER BY t.typname,e.enumsortorder;
SELECT c.relname AS table_name, t.tgname AS trigger_name, pg_get_triggerdef(t.oid) AS definition
FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND NOT t.tgisinternal ORDER BY c.relname,t.tgname;
SELECT p.proname, pg_get_function_identity_arguments(p.oid) AS arguments, pg_get_functiondef(p.oid) AS definition
FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
WHERE n.nspname='public' AND p.prokind IN ('f','p') ORDER BY p.proname,arguments;
ROLLBACK;
