package dev.mssql2postgres.mapper.sql;

public enum TokenKind {
    /** A bare word, including names built with a substitution such as {@code stock_${code}}. */
    WORD,
    NUMBER,
    /** {@code '...'} */
    STRING,
    /** {@code N'...'} */
    NATIONAL_STRING,
    /** {@code [...]} */
    BRACKETED,
    /** {@code "..."} */
    QUOTED,
    /** {@code #{...}} */
    PARAMETER,
    /** {@code ${...}} standing alone */
    SUBSTITUTION,
    SYMBOL,
    /** A literal or bracket that does not end in the same piece of text. */
    UNTERMINATED
}
