package dev.mssql2postgres.mapper.xml;

/** A piece of a mapper file. Offsets point into the original text, so edits keep everything else byte for byte. */
public sealed interface XmlNode permits XmlElement, XmlText {

    int start();

    int end();
}
