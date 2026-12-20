-- Run manually with psql as an authorized DBA connected to postgres.
-- Dedicated IAM database only. Never run against an unverified cluster.
-- No password in SQL; set it interactively with \password keycloak_user
-- for a NEW role only. Do not rotate existing credentials via this procedure.
\set ON_ERROR_STOP on
DO $$
BEGIN
  IF current_database() <> 'postgres' THEN
    RAISE EXCEPTION 'Connect to postgres maintenance database first';
  END IF;
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='keycloak_user' AND
       (NOT rolcanlogin OR rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
     OR EXISTS (SELECT 1 FROM pg_auth_members m JOIN pg_roles r ON r.oid=m.member WHERE r.rolname='keycloak_user') THEN
    RAISE EXCEPTION 'Existing keycloak_user has unexpected role settings/memberships; DBA review required';
  END IF;
  IF EXISTS (SELECT 1 FROM pg_database d LEFT JOIN pg_roles r ON r.oid=d.datdba
             WHERE d.datname='keycloakdb' AND r.rolname IS DISTINCT FROM 'keycloak_user') THEN
    RAISE EXCEPTION 'Existing keycloakdb has unexpected owner; no takeover permitted';
  END IF;
END $$;
SELECT NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='keycloak_user') AS new_role \gset
SELECT NOT EXISTS (SELECT 1 FROM pg_database WHERE datname='keycloakdb') AS new_db \gset
\if :new_role
CREATE ROLE keycloak_user LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
\echo Created keycloak_user without password; DBA must set password interactively before startup.
\endif
\if :new_db
CREATE DATABASE keycloakdb OWNER keycloak_user TEMPLATE template0;
REVOKE ALL ON DATABASE keycloakdb FROM PUBLIC;
\endif
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_database d CROSS JOIN LATERAL aclexplode(coalesce(d.datacl,acldefault('d',d.datdba))) a
             WHERE d.datname='keycloakdb' AND a.grantee=0 AND a.privilege_type='CONNECT') THEN
    RAISE EXCEPTION 'PUBLIC CONNECT on existing keycloakdb requires explicit DBA review';
  END IF;
END $$;
\connect keycloakdb
\if :new_db
BEGIN;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO keycloak_user;
COMMIT;
\endif
DO $$
BEGIN
  IF NOT has_schema_privilege('keycloak_user','public','USAGE') OR NOT has_schema_privilege('keycloak_user','public','CREATE') THEN
    RAISE EXCEPTION 'Existing IAM schema privileges not compliant; DBA review required';
  END IF;
END $$;
\echo IAM database prepared or checked. No business schema modified. Verify cross-database access separately.
