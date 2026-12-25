package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.sql.SqlToken;

/** UPDATE ... FROM, DELETE without FROM, INSERT and MERGE without INTO, +=, and SET with a qualified column. */
public final class ModificationRule implements SqlRule {

    private static final String RULE = "UPDATE/DELETE";

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            boolean startsStatement = i == 0 || sql.isSymbol(i - 1, ";");
            if (startsStatement && sql.isWord(i, "UPDATE")) {
                updateFrom(sql, i);
            } else if (startsStatement && sql.isWord(i, "DELETE") && !sql.isWord(i + 1, "FROM")) {
                delete(sql, i);
            }
            if (sql.isWord(i, "INSERT", "MERGE")) {
                addInto(sql, i);
            }
            boolean compound = sql.token(i).isName() && sql.isSymbol(i + 1, "+") && sql.isSymbol(i + 2, "=");
            if (compound) {
                compoundAssignment(sql, i);
            }
        }
        qualifiedSet(sql);
    }

    private static void updateFrom(SqlContext sql, int index) {
        int from = topLevelFrom(sql, index);
        if (from >= 0 && repeatsTarget(sql, index + 1, from)) {
            sql.unchanged(
                    Level.MANUAL,
                    RULE,
                    index,
                    from,
                    "FROM lặp lại bảng đích: PostgreSQL coi đó là bảng thứ hai nên có thể sửa nhầm cả bảng. Bỏ bảng"
                            + " đích khỏi FROM, chuyển điều kiện nối xuống WHERE.");
        }
    }

    private static boolean repeatsTarget(SqlContext sql, int target, int from) {
        for (int i = from + 1; i < sql.size() && !sql.isWord(i, "WHERE"); i++) {
            if (sql.enclosing(i) == sql.enclosing(from)
                    && sql.isWord(i, sql.token(target).text())) {
                return true;
            }
        }
        return false;
    }

    /** INSERT and MERGE need INTO in PostgreSQL; the INSERT of a MERGE branch has none. */
    private static void addInto(SqlContext sql, int index) {
        boolean namesTable = index + 1 < sql.size() && sql.token(index + 1).isName();
        if (namesTable && !sql.isWord(index + 1, "INTO", "DEFAULT", "VALUES")) {
            sql.edits().insert(sql.token(index).end(), " INTO");
            sql.changed(Level.AUTO, RULE, index, index + 1, null);
        }
    }

    /** a += b becomes a = a + b. */
    private static void compoundAssignment(SqlContext sql, int index) {
        SqlToken name = sql.token(index);
        SqlToken plus = sql.token(index + 1);
        sql.edits().replace(plus.start(), sql.token(index + 2).end(), "= " + name.text() + " +");
        sql.changed(Level.AUTO, RULE, index, index + 2, null);
    }

    private static void delete(SqlContext sql, int index) {
        if (topLevelFrom(sql, index) >= 0) {
            sql.unchanged(
                    Level.MANUAL,
                    RULE,
                    index,
                    index + 1,
                    "DELETE bí_danh FROM ... JOIN: đổi thành DELETE FROM bảng USING ... WHERE, hoặc WHERE id IN (SELECT ...).");
        } else if (index + 1 < sql.size() && sql.token(index + 1).isName()) {
            sql.edits().insert(sql.token(index).end(), " from");
            sql.changed(Level.AUTO, RULE, index, index + 1, null);
        }
    }

    private static int topLevelFrom(SqlContext sql, int statement) {
        for (int i = statement + 1; i < sql.size() && !sql.isSymbol(i, ";"); i++) {
            if (sql.isWord(i, "WHERE") && sql.enclosing(i) == sql.enclosing(statement)) {
                return -1;
            }
            if (sql.isWord(i, "FROM") && sql.enclosing(i) == sql.enclosing(statement)) {
                return i;
            }
        }
        return -1;
    }

    /** SET t.column = ... is rejected by PostgreSQL; the qualifier is always the target table. */
    private static void qualifiedSet(SqlContext sql) {
        boolean inSet = false;
        for (int i = 0; i < sql.size(); i++) {
            if (sql.isWord(i, "WHERE", "FROM", "WHEN", "SELECT", "INSERT") || sql.isSymbol(i, ";")) {
                inSet = false;
            }
            boolean inSetElement = sql.token(i).element().name().equals("set")
                    || (sql.token(i).element().parent() != null
                            && sql.token(i).element().parent().name().equals("set"));
            if (sql.isWord(i, "SET")) {
                inSet = true;
                continue;
            }
            boolean startsAssignment = i == 0
                    || sql.isWord(i - 1, "SET")
                    || sql.isSymbol(i - 1, ",")
                    || sql.token(i - 1).element() != sql.token(i).element();
            if ((inSet || inSetElement)
                    && startsAssignment
                    && sql.token(i).isName()
                    && sql.isSymbol(i + 1, ".")
                    && sql.isSymbol(i + 3, "=")) {
                sql.edits().delete(sql.token(i).start(), sql.token(i + 2).start());
                sql.changed(Level.AUTO, RULE, i, i + 3, null);
            }
        }
    }
}
