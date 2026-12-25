package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.sql.TokenKind;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** WITH (NOLOCK) and other table hints. */
public final class TableHintRule implements SqlRule {

    private static final String RULE = "Table hint";
    private static final Set<String> LOCKING =
            Set.of("UPDLOCK", "XLOCK", "TABLOCK", "TABLOCKX", "HOLDLOCK", "SERIALIZABLE", "READPAST", "NOWAIT");

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            if (!sql.isCall(i, "WITH")) {
                continue;
            }
            int closing = sql.closing(i + 1);
            Set<String> hints = new TreeSet<>();
            for (int j = i + 2; j < closing; j++) {
                if (sql.isKind(j, TokenKind.WORD)) {
                    hints.add(sql.token(j).text().toUpperCase(Locale.ROOT));
                }
            }
            Set<String> droppable = sql.config().droppableTableHints();
            boolean isHint = hints.stream().anyMatch(hint -> LOCKING.contains(hint) || droppable.contains(hint));
            if (!isHint) {
                continue;
            }
            boolean insideMerge =
                    sql.isWord(i - 1, "MERGE") || sql.isWord(i - 2, "MERGE") || sql.isWord(i - 3, "MERGE");
            if (droppable.containsAll(hints)) {
                drop(sql, i, closing);
                sql.changed(Level.AUTO, RULE, i, closing, null);
            } else if (insideMerge) {
                drop(sql, i, closing);
                sql.changed(
                        Level.CHECK,
                        RULE,
                        i,
                        closing,
                        "PostgreSQL không có HOLDLOCK: hai phiên có thể cùng thấy khóa chưa tồn tại rồi cùng INSERT.");
            } else {
                String lock = hints.contains("NOWAIT")
                        ? "FOR UPDATE NOWAIT"
                        : hints.contains("READPAST") ? "FOR UPDATE SKIP LOCKED" : "FOR UPDATE";
                sql.unchanged(
                        Level.MANUAL, RULE, i, closing, "Khóa dòng: bỏ hint và thêm " + lock + " ở cuối câu SELECT.");
            }
        }
    }

    private static void drop(SqlContext sql, int from, int closing) {
        int start = sql.token(from).start();
        while (Character.isWhitespace(sql.text().charAt(start - 1))) {
            start--;
        }
        sql.edits().delete(start, sql.token(closing).end());
    }
}
