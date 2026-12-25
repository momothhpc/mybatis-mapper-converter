package dev.mssql2postgres.mapper.database;

import java.util.Arrays;

/** The pairs that have conversion rules. A new pair needs its own rules, checker and rules file before it is added. */
public enum DatabaseConversion {
    SQL_SERVER_TO_POSTGRESQL(DatabaseType.SQL_SERVER, DatabaseType.POSTGRESQL);

    private final DatabaseType source;
    private final DatabaseType target;

    DatabaseConversion(DatabaseType source, DatabaseType target) {
        this.source = source;
        this.target = target;
    }

    public static boolean exists(DatabaseType source, DatabaseType target) {
        return Arrays.stream(values())
                .anyMatch(conversion -> conversion.source == source && conversion.target == target);
    }

    /** Stops a run whose mappers would be rewritten with the rules of another pair. */
    public static void require(DatabaseType source, DatabaseType target) {
        if (!exists(source, target)) {
            throw new IllegalArgumentException(
                    "Chưa có bộ quy tắc cho " + source.label() + " -> " + target.label() + ". Không sửa file nào.");
        }
    }
}
