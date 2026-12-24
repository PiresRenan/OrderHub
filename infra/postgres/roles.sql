-- Creates the two database accounts of an OrderHub installation (#68, OH-034).
--
--   orderhub_owner  owns the schema and is used only to run migrations.
--   orderhub_app    serves requests; its privileges are applied by the
--                   afterMigrate.sql callback after every migration.
--
-- Run it once per database, as an administrator, with psql. The passwords are
-- never part of this file. Give them through the environment, which keeps them
-- out of the process list and the shell history:
--
--   ORDERHUB_OWNER_PASSWORD=<secret> ORDERHUB_APP_PASSWORD=<secret> \
--     psql --set ON_ERROR_STOP=1 --dbname <database> --file infra/postgres/roles.sql
--
-- psql variables (--set owner_password=... --set app_password=...) also work and
-- take precedence; the tests use them. On a command line they are visible to
-- other users of the machine, so do not use them for real passwords.
--
-- Passwords and statement logging: with log_statement set to ddl or all, the
-- server writes the ALTER ROLE ... PASSWORD statements below, password included,
-- to its log. Switch the logging off for the session (SET log_statement = none,
-- as a superuser) or change both passwords after the script has run.
--
-- The script can run again: it creates what is missing and resets the account
-- attributes and the passwords to the values given.

\if :{?owner_password}
\else
  \getenv owner_password ORDERHUB_OWNER_PASSWORD
\endif
\if :{?app_password}
\else
  \getenv app_password ORDERHUB_APP_PASSWORD
\endif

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

-- Nobody but the two accounts gets anything on the database: PUBLIC loses
-- CONNECT and TEMPORARY, and, for a database that came from a PostgreSQL older
-- than 15, the right to create objects in the public schema. The owner creates
-- the schemas and the Flyway history table; the application only connects.
-- Neither account can create anything else, temporary tables included (no
-- migration and no Flyway operation uses them).
SELECT format('REVOKE ALL ON DATABASE %I FROM PUBLIC', current_database()) \gexec
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
SELECT format('GRANT CONNECT, CREATE ON DATABASE %I TO orderhub_owner', current_database()) \gexec
SELECT format('GRANT CONNECT ON DATABASE %I TO orderhub_app', current_database()) \gexec
GRANT CREATE, USAGE ON SCHEMA public TO orderhub_owner;
