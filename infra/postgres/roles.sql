-- Creates the two database accounts of an OrderHub installation (#68, OH-034).
--
--   orderhub_owner  owns the schema and is used only to run migrations.
--   orderhub_app    serves requests; its privileges are applied by the
--                   afterMigrate.sql callback after every migration.
--
-- Run it once per database, as an administrator, with psql. The passwords are
-- never part of this file; they arrive as psql variables:
--
--   psql --set ON_ERROR_STOP=1 --dbname <database> \
--        --set owner_password=<secret> --set app_password=<secret> \
--        --file infra/postgres/roles.sql
--
-- The script can run again: it creates what is missing and resets the account
-- attributes and the passwords to the values given.

\if :{?owner_password}
\else
  \echo 'owner_password is required'
  \set ON_ERROR_STOP on
  SELECT 1/0;
\endif
\if :{?app_password}
\else
  \echo 'app_password is required'
  \set ON_ERROR_STOP on
  SELECT 1/0;
\endif

SELECT 'CREATE ROLE orderhub_owner' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'orderhub_owner') \gexec
SELECT 'CREATE ROLE orderhub_app' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'orderhub_app') \gexec

ALTER ROLE orderhub_owner WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD :'owner_password';
ALTER ROLE orderhub_app WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD :'app_password';

-- The owner creates the schemas and the Flyway history table; the application
-- only connects. Neither account can create objects anywhere else.
SELECT format('GRANT CONNECT, CREATE ON DATABASE %I TO orderhub_owner', current_database()) \gexec
SELECT format('GRANT CONNECT ON DATABASE %I TO orderhub_app', current_database()) \gexec
GRANT CREATE, USAGE ON SCHEMA public TO orderhub_owner;
