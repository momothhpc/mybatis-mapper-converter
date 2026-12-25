package dev.mssql2postgres.mapper.xml;

/**
 * Reads well-formed XML while keeping offsets, which the JDK parsers do not give. Mappers use no entity
 * declarations or processing instructions beyond the header, so only that subset is handled.
 */
public final class MapperXmlParser {

    private final String name;
    private final String text;
    private int position;
    private XmlElement root;
    private XmlElement current;

    private MapperXmlParser(String name, String text) {
        this.name = name;
        this.text = text;
    }

    public static MapperDocument parse(String name, String text) {
        return new MapperXmlParser(name, text).parse();
    }

    private MapperDocument parse() {
        while (position < text.length()) {
            if (text.startsWith("<!--", position)) {
                position = after("-->", position + 4);
            } else if (text.startsWith("<![CDATA[", position)) {
                int end = after("]]>", position);
                addText(position + 9, end - 3, true);
                position = end;
            } else if (text.startsWith("<?", position)) {
                position = after("?>", position);
            } else if (text.startsWith("<!", position)) {
                position = after(">", position);
            } else if (text.startsWith("</", position)) {
                closeElement();
            } else if (text.charAt(position) == '<') {
                openElement();
            } else {
                int next = text.indexOf('<', position);
                int end = next < 0 ? text.length() : next;
                addText(position, end, false);
                position = end;
            }
        }
        if (current != null) {
            throw error("element <" + current.name() + "> is not closed", current.start());
        }
        return new MapperDocument(name, text, root);
    }

    private void addText(int start, int end, boolean cdata) {
        if (current != null && end > start) {
            current.children().add(new XmlText(start, end, cdata));
        }
    }

    private void openElement() {
        int start = position++;
        XmlElement element = new XmlElement(readName(), current, start);
        while (true) {
            skipWhitespace();
            if (text.startsWith("/>", position)) {
                position += 2;
                element.opened(position);
                attach(element);
                return;
            }
            if (position < text.length() && text.charAt(position) == '>') {
                position++;
                element.opened(position);
                attach(element);
                current = element;
                return;
            }
            element.add(readAttribute());
        }
    }

    private void attach(XmlElement element) {
        if (current != null) {
            current.children().add(element);
        } else {
            root = element;
        }
    }

    private XmlAttribute readAttribute() {
        String attributeName = readName();
        skipWhitespace();
        if (position >= text.length() || text.charAt(position) != '=') {
            throw error("attribute " + attributeName + " has no value", position);
        }
        position++;
        skipWhitespace();
        char quote = text.charAt(position);
        if (quote != '"' && quote != '\'') {
            throw error("attribute " + attributeName + " is not quoted", position);
        }
        int valueStart = position + 1;
        position = after(String.valueOf(quote), valueStart);
        return new XmlAttribute(attributeName, text.substring(valueStart, position - 1), valueStart, position);
    }

    private void closeElement() {
        int start = position;
        position += 2;
        String closing = readName();
        if (current == null || !current.name().equals(closing)) {
            throw error("unexpected </" + closing + ">", start);
        }
        position = after(">", position);
        current.closed(start, position);
        current = current.parent();
    }

    private String readName() {
        int start = position;
        while (position < text.length()
                && !Character.isWhitespace(text.charAt(position))
                && "=/>".indexOf(text.charAt(position)) < 0) {
            position++;
        }
        if (position == start) {
            throw error("name expected", start);
        }
        return text.substring(start, position);
    }

    private void skipWhitespace() {
        while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
            position++;
        }
    }

    private int after(String marker, int from) {
        int index = text.indexOf(marker, from);
        if (index < 0) {
            throw error("'" + marker + "' expected", from);
        }
        return index + marker.length();
    }

    private IllegalArgumentException error(String message, int offset) {
        int line = new MapperDocument(name, text, null).lineOf(Math.min(offset, text.length()));
        return new IllegalArgumentException(name + ":" + line + ": " + message);
    }
}
