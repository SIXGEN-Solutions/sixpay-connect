-- Execute only against the independently selected native IAM database.
-- No secrets, user identities other than fixed expected names, or business data.
\set ON_ERROR_STOP on
BEGIN READ ONLY;
-- Fail closed before inspecting any catalog or application tables on a wrong database.
SELECT 1 / (current_database() = 'sixpay_keycloakdb')::integer AS target_guard;
SELECT current_database() = 'sixpay_keycloakdb' AS expected_database,
       current_setting('server_version_num')::integer / 10000 = 16 AS expected_pg_major,
       current_setting('ssl') AS server_ssl,
       current_setting('port') = '5432' AS expected_port;
SELECT EXISTS (
  SELECT 1 FROM pg_database d JOIN pg_roles r ON r.oid=d.datdba
  WHERE d.datname=current_database() AND r.rolname='keycloak_app'
) AS expected_db_owner,
EXISTS (
  SELECT 1 FROM pg_roles WHERE rolname='keycloak_app' AND rolcanlogin
    AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
) AS restricted_login_role,
NOT EXISTS (
  SELECT 1 FROM pg_auth_members m JOIN pg_roles r ON r.oid=m.member
  WHERE r.rolname='keycloak_app'
) AS no_role_membership;
SELECT count(*) AS public_table_count
FROM pg_catalog.pg_tables WHERE schemaname='public';
SELECT count(*) AS other_iam_sessions,
       count(*) FILTER (WHERE s.ssl) AS tls_sessions,
       count(*) FILTER (WHERE a.client_addr='192.168.0.78'::inet) AS sessions_from_vm01
FROM pg_stat_activity a LEFT JOIN pg_stat_ssl s ON s.pid=a.pid
WHERE a.datname=current_database() AND a.usename='keycloak_app' AND a.pid<>pg_backend_pid();
SELECT (current_database()='sixpay_keycloakdb'
        AND to_regclass('public.realm') IS NOT NULL
        AND to_regclass('public.user_entity') IS NOT NULL
        AND to_regclass('public.client') IS NOT NULL) AS iam_tables_present \gset
\if :iam_tables_present
SELECT count(*) AS realm_count,
       count(*) FILTER (WHERE name='master') AS master_count,
       count(*) FILTER (WHERE name='sixpay-m2m') AS m2m_count FROM public.realm;
SELECT count(*) AS permanent_admin_count
FROM public.user_entity u JOIN public.realm r ON r.id=u.realm_id
WHERE r.name='master' AND u.username='sixpay-iam-admin';
SELECT count(*) AS technical_client_count
FROM public.client c JOIN public.realm r ON r.id=c.realm_id
WHERE r.name='sixpay-m2m' AND c.client_id='sixpay-m2m-admin';
\else
\echo IAM_TABLES_ABSENT_OR_INCOMPLETE
\endif
ROLLBACK;
