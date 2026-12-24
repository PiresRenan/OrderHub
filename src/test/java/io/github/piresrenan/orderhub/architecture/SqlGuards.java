package io.github.piresrenan.orderhub.architecture;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import io.github.piresrenan.orderhub.architecture.SqlTextReader.SqlText;

/**
 * Checks over SQL texts that the production code must keep true (#78).
 *
 * <p>Row-level security is not enabled in 1.0.0, so Tenant isolation rests on composite keys, on these checks and
 * on the HTTP authorization matrix. See the ADR on tenant isolation without row-level security.</p>
 */
final class SqlGuards {

    private static final Pattern TABLE = Pattern.compile(
            "\\b(?:from|join|update|into|using|lock\\s+table(?:\\s+only)?)\\s+((?:[a-z_][a-z_0-9]*\\.)?[a-z_][a-z_0-9]*|\\{\\?\\})"
                    + "(?:\\s+(?:as\\s+)?([a-z_][a-z_0-9]*))?");
    private static final Set<String> NOT_ALIASES = Set.of("where", "set", "on", "join", "left", "right", "inner", "outer",
            "cross", "full", "values", "for", "select", "group", "order", "limit", "returning", "using", "in", "as",
            "natural", "lateral", "union", "having", "offset", "default", "do", "when", "then", "end", "and", "or");
    private static final String BOUND_VALUE = "(?:\\?|:\\w+|\\$\\d+|'[^']*'|\\{\\?\\})";

    private SqlGuards() {
    }

    /**
     * A tenant table that a statement uses without limiting it to a Tenant.
     *
     * @param className class that holds the statement
     * @param line      line of the statement
     * @param table     table that is not limited
     * @param text      normalized statement
     */
    record Unscoped(String className, long line, String table, String text) {
    }

    /**
     * Finds the statements that write a table from a class that is not allowed to.
     *
     * @param texts    SQL texts of production
     * @param table    schema-qualified table
     * @param allowed  simple names of the classes that may write it
     * @return the writers that are not allowed, as {@code Class:line}
     */
    static List<String> foreignWriters(List<SqlText> texts, String table, Set<String> allowed) {
        var write = Pattern.compile("\\b(?:insert\\s+into|update|delete\\s+from|truncate(?:\\s+table)?|merge\\s+into)\\s+(?:only\\s+)?"
                + Pattern.quote(table) + "(?![a-z_0-9])", Pattern.CASE_INSENSITIVE);
        var foreign = new ArrayList<String>();
        for (var text : texts) {
            if (write.matcher(text.text()).find() && !allowed.contains(text.className())) {
                foreign.add(text.className() + ":" + text.line());
            }
        }
        return foreign;
    }

    /**
     * Finds every use of a tenant table that does not constrain its rows to a Tenant.
     *
     * <p>A table occurrence is limited when {@code tenant_id} is compared with a value, or equated with the
     * {@code tenant_id} of a table that is already limited. An {@code INSERT} is limited by its column list, and a
     * {@code RETURNING} clause never limits anything.</p>
     *
     * @param texts        SQL texts of production
     * @param tenantTables schema-qualified tables that have a {@code tenant_id} column
     * @return the unlimited uses
     */
    static List<Unscoped> unscoped(List<SqlText> texts, Set<String> tenantTables) {
        var result = new ArrayList<Unscoped>();
        for (var text : texts) {
            var sql = normalize(text.text());
            var insertTarget = insertTarget(sql);
            var body = sql;
            var returning = body.indexOf(" returning ");
            if (returning >= 0) {
                body = body.substring(0, returning);
            }
            var occurrences = new ArrayList<String[]>();
            var matcher = TABLE.matcher(body);
            while (matcher.find()) {
                var table = matcher.group(1);
                var alias = matcher.group(2) == null || NOT_ALIASES.contains(matcher.group(2)) ? null : matcher.group(2);
                if (tenantTables.contains(table) || table.equals(SqlTextReader.UNKNOWN)) {
                    occurrences.add(new String[] {table, alias == null ? shortName(table) : alias, String.valueOf(matcher.start())});
                }
            }
            if (occurrences.isEmpty()) {
                continue;
            }
            var bound = boundAliases(body, occurrences);
            var insertColumns = insertColumns(body);
            for (var occurrence : occurrences) {
                var isInsertTarget = insertTarget != null && insertTarget.equals(occurrence[0]);
                var limited = isInsertTarget ? insertColumns.contains("tenant_id") : bound.contains(occurrence[1]);
                if (!limited) {
                    result.add(new Unscoped(text.className(), text.line(), occurrence[0], sql));
                }
            }
        }
        return result;
    }

    private static Set<String> boundAliases(String body, List<String[]> occurrences) {
        var bound = new HashSet<String>();
        var predicate = predicatePart(body);
        var qualified = Pattern.compile("\\b([a-z_][a-z_0-9]*)\\.tenant_id\\s*(?:=\\s*" + BOUND_VALUE
                + "|in\\s*\\()|" + BOUND_VALUE + "\\s*=\\s*([a-z_][a-z_0-9]*)\\.tenant_id\\b");
        var found = qualified.matcher(predicate);
        while (found.find()) {
            bound.add(found.group(1) != null ? found.group(1) : found.group(2));
        }
        // An unqualified tenant_id belongs to the closest table that precedes it, which is the one of its own query.
        var unqualified = Pattern.compile("(?<![a-z_0-9.])tenant_id\\s*(?:=\\s*" + BOUND_VALUE + "|in\\s*\\()");
        var bare = unqualified.matcher(body);
        while (bare.find()) {
            String[] owner = null;
            for (var occurrence : occurrences) {
                if (Integer.parseInt(occurrence[2]) < bare.start()) {
                    owner = occurrence;
                }
            }
            if (owner != null) {
                bound.add(owner[1]);
            }
        }
        var joins = new HashMap<String, Set<String>>();
        var equality = Pattern.compile("\\b([a-z_][a-z_0-9]*)\\.tenant_id\\s*=\\s*([a-z_][a-z_0-9]*)\\.tenant_id\\b");
        var equated = equality.matcher(predicate);
        while (equated.find()) {
            joins.computeIfAbsent(equated.group(1), key -> new HashSet<>()).add(equated.group(2));
            joins.computeIfAbsent(equated.group(2), key -> new HashSet<>()).add(equated.group(1));
        }
        boolean changed;
        do {
            changed = false;
            for (Map.Entry<String, Set<String>> entry : joins.entrySet()) {
                if (bound.contains(entry.getKey())) {
                    changed |= bound.addAll(entry.getValue());
                }
            }
        } while (changed);
        return bound;
    }

    private static String predicatePart(String body) {
        var where = body.indexOf(" where ");
        var join = body.indexOf(" join ");
        var start = where < 0 ? join : join < 0 ? where : Math.min(where, join);
        return start < 0 ? "" : body.substring(start);
    }

    private static String insertTarget(String sql) {
        var matcher = Pattern.compile("^insert\\s+into\\s+((?:[a-z_][a-z_0-9]*\\.)?[a-z_][a-z_0-9]*)").matcher(sql);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static Set<String> insertColumns(String sql) {
        var matcher = Pattern.compile("^insert\\s+into\\s+\\S+\\s*(?:as\\s+\\S+\\s*)?\\(([^)]*)\\)").matcher(sql);
        var columns = new HashSet<String>();
        if (matcher.find()) {
            for (var column : matcher.group(1).split(",")) {
                columns.add(column.trim());
            }
        }
        return columns;
    }

    private static String shortName(String table) {
        return table.substring(table.indexOf('.') + 1);
    }

    private static String normalize(String text) {
        return text.replaceAll("--[^\\n]*", " ").replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT)
                .replace("{?}", SqlTextReader.UNKNOWN);
    }
}
