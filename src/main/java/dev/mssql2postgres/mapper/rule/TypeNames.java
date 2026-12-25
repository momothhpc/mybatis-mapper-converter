package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.config.ConversionConfig.TypeMapping;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.convert.SqlContext.Range;
import dev.mssql2postgres.mapper.sql.SqlToken;
import dev.mssql2postgres.mapper.sql.TokenKind;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Translates a type name written in SQL. */
final class TypeNames {

    private static final Set<String> INTEGERS = Set.of("smallint", "integer", "bigint");

    private TypeNames() {}

    /** The range that a type takes when it starts at a token: the name and its "(...)". */
    static Range typeAt(SqlContext sql, int index) {
        boolean hasArguments = sql.isSymbol(index + 1, "(") && sql.closing(index + 1) >= 0;
        return new Range(index, hasArguments ? sql.closing(index + 1) + 1 : index + 1);
    }

    /** Empty when the range is not one known type. */
    static Optional<String> translate(SqlContext sql, Range type, boolean withDefaultArguments) {
        if (type.isEmpty() || !typeAt(sql, type.from()).equals(type)) {
            return Optional.empty();
        }
        SqlToken name = sql.token(type.from());
        if (name.kind() != TokenKind.WORD && name.kind() != TokenKind.BRACKETED) {
            return Optional.empty();
        }
        String key = name.text().replaceAll("[\\[\\]]", "").toLowerCase(Locale.ROOT);
        TypeMapping mapping = sql.config().types().get(key);
        if (mapping == null) {
            return Optional.empty();
        }
        if (type.size() == 1) {
            boolean useDefault = withDefaultArguments && mapping.defaultArguments() != null;
            return Optional.of(mapping.target() + (useDefault ? mapping.defaultArguments() : ""));
        }
        if (sql.isWord(type.from() + 2, "max")) {
            return Optional.ofNullable(mapping.targetWhenMax());
        }
        if (Boolean.FALSE.equals(mapping.keepArguments())) {
            return Optional.of(mapping.target());
        }
        String arguments = sql.source(new Range(type.from() + 1, type.to())).replaceAll("\\s+", "");
        return Optional.of(mapping.target() + arguments);
    }

    /** True for types that only exist on the PostgreSQL side, such as timestamp(3) or double precision. */
    static boolean isAlreadyTranslated(SqlContext sql, Range type) {
        String written = baseName(sql.source(type));
        boolean known = sql.config().types().containsKey(written);
        return !known
                && sql.config().types().values().stream()
                        .anyMatch(mapping -> baseName(mapping.target()).equals(written));
    }

    private static String baseName(String type) {
        return type.replaceAll("\\(.*", "").replaceAll("\\s+", " ").strip().toLowerCase(Locale.ROOT);
    }

    static boolean isText(String postgresType) {
        return postgresType.matches("(varchar|char|text)\\b.*");
    }

    static boolean isInteger(String postgresType) {
        return INTEGERS.contains(postgresType);
    }
}
