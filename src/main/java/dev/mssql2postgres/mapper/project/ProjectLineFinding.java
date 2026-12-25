package dev.mssql2postgres.mapper.project;

/** A line outside the mappers that has to change; its text is left out because it may hold a password. */
public record ProjectLineFinding(String file, int line, String advice) {}
