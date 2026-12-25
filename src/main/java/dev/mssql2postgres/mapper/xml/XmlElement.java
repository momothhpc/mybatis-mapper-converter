package dev.mssql2postgres.mapper.xml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** An element with the offsets of its tags. */
public final class XmlElement implements XmlNode {

    private final String name;
    private final XmlElement parent;
    private final int start;
    private final Map<String, XmlAttribute> attributes = new LinkedHashMap<>();
    private final List<XmlNode> children = new ArrayList<>();
    private int contentStart;
    private int contentEnd;
    private int end;

    XmlElement(String name, XmlElement parent, int start) {
        this.name = name;
        this.parent = parent;
        this.start = start;
    }

    void add(XmlAttribute attribute) {
        attributes.put(attribute.name(), attribute);
    }

    void opened(int offset) {
        contentStart = offset;
        contentEnd = offset;
        end = offset;
    }

    void closed(int contentEndOffset, int endOffset) {
        contentEnd = contentEndOffset;
        end = endOffset;
    }

    public String name() {
        return name;
    }

    public XmlElement parent() {
        return parent;
    }

    public List<XmlNode> children() {
        return children;
    }

    public XmlAttribute attribute(String attributeName) {
        return attributes.get(attributeName);
    }

    public Iterable<XmlAttribute> attributes() {
        return attributes.values();
    }

    /** The attribute value, or null when absent. */
    public String value(String attributeName) {
        XmlAttribute attribute = attributes.get(attributeName);
        return attribute == null ? null : attribute.value();
    }

    public boolean isSelfOrAncestorOf(XmlElement other) {
        for (XmlElement current = other; current != null; current = current.parent) {
            if (current == this) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int start() {
        return start;
    }

    @Override
    public int end() {
        return end;
    }

    public int contentStart() {
        return contentStart;
    }

    public int contentEnd() {
        return contentEnd;
    }
}
