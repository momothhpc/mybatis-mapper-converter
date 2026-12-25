package dev.mssql2postgres.mapper.xml;

/** Character data or the inside of a CDATA section, as written in the file (entities not decoded). */
public record XmlText(int start, int end, boolean cdata) implements XmlNode {}
