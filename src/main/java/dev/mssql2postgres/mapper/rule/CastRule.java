package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.convert.SqlContext.Range;
import dev.mssql2postgres.mapper.sql.SqlToken;
import java.util.List;
import java.util.Optional;

/** CONVERT(type, x) becomes CAST(x AS type); types inside CAST are translated. */
public final class CastRule implements SqlRule {

    private static final String RULE = "Ép kiểu";
    private static final String INTEGER_ADVICE =
            "Ép sang số nguyên: SQL Server bỏ phần lẻ và coi chuỗi rỗng là 0; PostgreSQL làm tròn số lẻ và báo lỗi với"
                    + " chuỗi rỗng. Nguồn là số nguyên thì không khác.";

    private static final String TEXT_ADVICE =
            "Ép sang chuỗi: cột bit ra 'true' hoặc 'false' thay vì '1' hoặc '0'; cột ngày giờ ra định dạng khác. Cột số"
                    + " hoặc chuỗi thì không khác.";

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            if (sql.isCall(i, "CONVERT")) {
                convert(sql, i);
            } else if (sql.isCall(i, "CAST")) {
                cast(sql, i);
            }
        }
    }

    private static void convert(SqlContext sql, int index) {
        int closing = sql.closing(index + 1);
        List<Range> arguments = sql.arguments(index + 1);
        if (arguments.size() == 3) {
            sql.unchanged(
                    Level.MANUAL,
                    RULE,
                    index,
                    closing,
                    "CONVERT có mã định dạng: dùng to_char(x, mẫu) khi đổi ra chuỗi, to_date/to_timestamp khi đọc chuỗi.");
            return;
        }
        Optional<String> type =
                arguments.size() == 2 ? TypeNames.translate(sql, arguments.get(0), true) : Optional.empty();
        if (type.isEmpty() || !sql.inOneElement(index, closing)) {
            sql.unchanged(
                    Level.MANUAL, RULE, index, closing, "Không nhận ra kiểu dữ liệu, đổi tay sang CAST(x AS kiểu).");
            return;
        }
        SqlToken name = sql.token(index);
        SqlToken firstOfType = sql.token(arguments.get(0).from());
        SqlToken firstOfValue = sql.token(arguments.get(1).from());
        sql.edits().replace(name.start(), name.end(), "CAST");
        sql.edits().delete(firstOfType.start(), firstOfValue.start());
        sql.edits().insert(sql.token(closing).start(), " AS " + type.get());
        report(sql, index, closing, type.get());
    }

    private static void cast(SqlContext sql, int index) {
        int closing = sql.closing(index + 1);
        int as = -1;
        for (int i = index + 2; i < closing; i++) {
            if (sql.isWord(i, "AS") && sql.enclosing(i) == index + 1) {
                as = i;
            }
        }
        if (as < 0) {
            return;
        }
        Range typeRange = new Range(as + 1, closing);
        if (typeRange.isEmpty() || TypeNames.isAlreadyTranslated(sql, typeRange)) {
            return;
        }
        Optional<String> type = TypeNames.translate(sql, typeRange, true);
        if (type.isEmpty()) {
            sql.unchanged(Level.MANUAL, RULE, index, closing, "Không nhận ra kiểu dữ liệu trong CAST.");
            return;
        }
        String written = sql.source(typeRange);
        boolean alreadyThere =
                written.replaceAll("\\s+", "").equalsIgnoreCase(type.get().replaceAll("\\s+", ""));
        if (!alreadyThere) {
            sql.edits()
                    .replace(
                            sql.token(typeRange.from()).start(),
                            sql.token(closing - 1).end(),
                            type.get());
            report(sql, index, closing, type.get());
        } else if (TypeNames.isInteger(type.get())) {
            sql.unchanged(Level.CHECK, RULE, index, closing, INTEGER_ADVICE);
        }
    }

    private static void report(SqlContext sql, int from, int to, String type) {
        if (TypeNames.isInteger(type)) {
            sql.changed(Level.CHECK, RULE, from, to, INTEGER_ADVICE);
        } else if (TypeNames.isText(type)) {
            sql.changed(Level.CHECK, RULE, from, to, TEXT_ADVICE);
        } else {
            sql.changed(Level.AUTO, RULE, from, to, null);
        }
    }
}
