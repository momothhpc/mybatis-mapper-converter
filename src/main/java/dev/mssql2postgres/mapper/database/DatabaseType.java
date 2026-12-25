package dev.mssql2postgres.mapper.database;

/** The database products a user can choose from; which pairs can be converted is in {@link DatabaseConversion}. */
public enum DatabaseType {
    SQL_SERVER("SQL Server"),
    POSTGRESQL("PostgreSQL"),
    MYSQL("MySQL"),
    MARIADB("MariaDB"),
    ORACLE("Oracle");

    private final String label;

    DatabaseType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
