package dev.mssql2postgres.mapper.xml;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** A parsed mapper file. */
public record MapperDocument(String name, String text, XmlElement root) {

    private static final Set<String> SQL_ELEMENTS = Set.of("select", "insert", "update", "delete", "sql");

    public boolean isMapper() {
        return root != null && root.name().equals("mapper");
    }

    public String namespace() {
        return root.value("namespace");
    }

    /** Elements that hold SQL: the statements and the sql fragments. */
    public List<XmlElement> sqlElements() {
        List<XmlElement> result = new ArrayList<>();
        for (XmlNode child : root.children()) {
            if (child instanceof XmlElement element && SQL_ELEMENTS.contains(element.name())) {
                result.add(element);
            }
        }
        return result;
    }

    public int lineOf(int offset) {
        int line = 1;
        for (int i = 0; i < offset; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }
}
