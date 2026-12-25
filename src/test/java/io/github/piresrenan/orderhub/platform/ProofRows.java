package io.github.piresrenan.orderhub.platform;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** Synthetic proofs of the three tables, written without their parent rows by a superuser. */
enum ProofRows {
    USERS("users.external_identity_link_proofs", "proof_id",
            "(proof_id, user_id, operation_id, correlation_id, credential_digest, created_at, expires_at) "
                    + "SELECT gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), %s, "
                    + "e.at - interval '10 minutes', e.at FROM e, generate_series(1, %d)"),
    CUSTOMERS("customers.account_link_proofs", "proof_id",
            "(proof_id, tenant_id, customer_id, issued_by_user_id, operation_id, correlation_id, credential_digest, "
                    + "created_at, expires_at) SELECT gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), "
                    + "gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), %s, e.at - interval '10 minutes', e.at "
                    + "FROM e, generate_series(1, %d)"),
    WORKFORCE("workforce.staff_provisioning_intents", "intent_id",
            "(intent_id, tenant_id, secret_digest, issued_by_user_id, department_id, position_id, operation_id, "
                    + "request_fingerprint, correlation_id, created_at, expires_at) SELECT gen_random_uuid(), "
                    + "gen_random_uuid(), %s, gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), "
                    + "gen_random_uuid(), sha256('f'), gen_random_uuid(), e.at - interval '10 minutes', e.at "
                    + "FROM e, generate_series(1, %d)");

    private static final String DIGEST = "sha256(convert_to(gen_random_uuid()::text, 'UTF8'))";

    final String table;
    final String key;
    private final String rows;

    ProofRows(String table, String key, String rows) {
        this.table = table;
        this.key = key;
        this.rows = rows;
    }

    /** Inserts proofs that expired {@code age} ago; a negative age is a proof that is still valid. */
    void insert(JdbcTemplate jdbc, String age, int count) {
        var sql = "WITH e AS (SELECT now() - interval '" + age + "' AS at) INSERT INTO " + table + " "
                + rows.formatted(DIGEST, count);
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("SET session_replication_role = replica");
                try {
                    statement.execute(sql);
                } finally {
                    statement.execute("RESET session_replication_role");
                }
            }
            return null;
        });
    }

    int count(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    void clear(JdbcTemplate jdbc) {
        jdbc.execute("TRUNCATE " + table);
    }
}
