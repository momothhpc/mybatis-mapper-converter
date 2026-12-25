package dev.mssql2postgres.mapper.xml;

/**
 * @param valueStart offset of the first character of the value
 * @param end offset after the closing quote
 */
public record XmlAttribute(String name, String value, int valueStart, int end) {}
