package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.convert.SqlContext.Range;
import dev.mssql2postgres.mapper.sql.SqlToken;
import java.util.List;
import java.util.Optional;

/** ISJSON, JSON_VALUE and TRY_CAST(JSON_VALUE(...)) in terms of the SQL/JSON functions of PostgreSQL 17+. */
public final class JsonRule implements SqlRule {

    private static final String RULE = "JSON";
    private static final String RETURNING_ADVICE =
            "JSON_VALUE ... RETURNING trả NULL khi giá trị không đổi được, giống TRY_CAST. Số lẻ trong JSON: TRY_CAST AS"
                    + " INT ra NULL, PostgreSQL làm tròn.";

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            if (sql.isCall(i, "ISJSON")) {
                isJson(sql, i);
            } else if (sql.isCall(i, "TRY_CAST")) {
                tryCast(sql, i);
            } else if (sql.isCall(i, "JSON_VALUE") && !isInsideTryCast(sql, i) && !isTranslated(sql, i)) {
                if (castDocument(sql, i)) {
                    sql.changed(
                            Level.CHECK,
                            RULE,
                            i,
                            sql.closing(i + 1),
                            "Cột phải chứa JSON hợp lệ, nếu không câu SQL lỗi.");
                } else {
                    unknown(sql, i);
                }
            }
        }
    }

    private static boolean isTranslated(SqlContext sql, int index) {
        Range document = sql.arguments(index + 1).get(0);
        for (int i = document.from(); i < document.to(); i++) {
            if (sql.isSymbol(i, "::")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInsideTryCast(SqlContext sql, int index) {
        return sql.isCall(index - 2, "TRY_CAST") && sql.enclosing(index) == index - 1;
    }

    private static void isJson(SqlContext sql, int index) {
        int closing = sql.closing(index + 1);
        boolean comparedToOne = sql.isSymbol(closing + 1, "=")
                && closing + 2 < sql.size()
                && sql.token(closing + 2).text().equals("1");
        if (!comparedToOne || !sql.inOneElement(index, closing + 2)) {
            sql.unchanged(Level.MANUAL, RULE, index, closing, "Dùng: x IS JSON.");
            return;
        }
        sql.edits().delete(sql.token(index).start(), sql.token(index + 2).start());
        sql.edits().replace(sql.token(closing).start(), sql.token(closing + 2).end(), " IS JSON");
        sql.changed(Level.AUTO, RULE, index, closing + 2, null);
    }

    private static void tryCast(SqlContext sql, int index) {
        int closing = sql.closing(index + 1);
        int inner = index + 2;
        if (!sql.isCall(inner, "JSON_VALUE")) {
            unknown(sql, index);
            return;
        }
        int innerClosing = sql.closing(inner + 1);
        Optional<String> type = sql.isWord(innerClosing + 1, "AS")
                ? TypeNames.translate(sql, new Range(innerClosing + 2, closing), true)
                : Optional.empty();
        if (type.isEmpty() || !sql.inOneElement(index, closing) || !castDocument(sql, inner)) {
            unknown(sql, index);
            return;
        }
        sql.edits().delete(sql.token(index).start(), sql.token(inner).start());
        sql.edits().insert(sql.token(innerClosing).start(), " RETURNING " + type.get());
        sql.edits().delete(sql.token(innerClosing).end(), sql.token(closing).end());
        sql.changed(Level.CHECK, RULE, index, closing, RETURNING_ADVICE);
    }

    /** Adds ::jsonb to the document argument; only a plain (qualified) column is accepted. */
    private static boolean castDocument(SqlContext sql, int index) {
        List<Range> arguments = sql.arguments(index + 1);
        if (arguments.size() != 2) {
            return false;
        }
        Range document = arguments.get(0);
        for (int i = document.from(); i < document.to(); i++) {
            if (!sql.token(i).isName() && !sql.isSymbol(i, ".")) {
                return false;
            }
        }
        SqlToken last = sql.token(document.to() - 1);
        sql.edits().insert(last.end(), "::jsonb");
        return true;
    }

    private static void unknown(SqlContext sql, int index) {
        sql.unchanged(
                Level.MANUAL,
                RULE,
                index,
                sql.closing(index + 1),
                "PostgreSQL không có TRY_CAST. Kiểm tra định dạng bằng biểu thức chính quy trước khi CAST.");
    }
}
