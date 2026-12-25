package dev.mssql2postgres.mapper.render;

import dev.mssql2postgres.mapper.xml.MapperDocument;
import dev.mssql2postgres.mapper.xml.XmlElement;
import dev.mssql2postgres.mapper.xml.XmlNode;
import dev.mssql2postgres.mapper.xml.XmlText;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns dynamic mapper SQL into plain SQL without evaluating conditions: the caller decides which ones hold. */
public final class StatementRenderer {

    private static final Pattern PLACEHOLDER = Pattern.compile("#\\{([^}]*)}|\\$\\{([^}]*)}");
    private static final Pattern JDBC_TYPE = Pattern.compile("jdbcType\\s*=\\s*(\\w+)");
    private static final Set<String> CONDITIONAL = Set.of("if", "when", "otherwise");
    private static final String UNKNOWN_SUBSTITUTION = "x";

    private record Fragment(MapperDocument document, XmlElement element) {}

    private final Map<String, Fragment> fragments = new HashMap<>();
    private final Map<String, String> substitutions;

    public StatementRenderer(Collection<MapperDocument> documents, Map<String, String> substitutions) {
        this.substitutions = substitutions;
        for (MapperDocument document : documents) {
            for (XmlElement element : document.sqlElements()) {
                if (element.name().equals("sql")) {
                    fragments.put(document.namespace() + "." + element.value("id"), new Fragment(document, element));
                }
            }
        }
    }

    /** Conditional elements of a statement, including those in the fragments it uses. */
    public Set<XmlElement> conditions(MapperDocument document, XmlElement statement) {
        Set<XmlElement> result = new LinkedHashSet<>();
        collect(document, statement, result);
        return result;
    }

    private void collect(MapperDocument document, XmlElement parent, Set<XmlElement> result) {
        for (XmlNode child : parent.children()) {
            if (child instanceof XmlElement element) {
                if (CONDITIONAL.contains(element.name())) {
                    result.add(element);
                }
                if (element.name().equals("include")) {
                    Fragment fragment = fragment(document, element);
                    collect(fragment.document(), fragment.element(), result);
                }
                collect(document, element, result);
            }
        }
    }

    public RenderedSql render(MapperDocument document, XmlElement statement, Predicate<XmlElement> holds) {
        Rendering rendering = new Rendering(holds);
        String sql = rendering.children(document, statement).strip().replaceAll(";\\s*$", "");
        return new RenderedSql(sql, rendering.parameterTypes, rendering.included);
    }

    private Fragment fragment(MapperDocument document, XmlElement include) {
        String refid = include.value("refid");
        Fragment local = fragments.get(document.namespace() + "." + refid);
        Fragment found = local != null ? local : fragments.get(refid);
        if (found == null) {
            throw new IllegalArgumentException("include refid=\"" + refid + "\" was not found");
        }
        return found;
    }

    private final class Rendering {

        private final Predicate<XmlElement> holds;
        private final List<String> parameterTypes = new ArrayList<>();
        private final Set<XmlElement> included = new LinkedHashSet<>();

        Rendering(Predicate<XmlElement> holds) {
            this.holds = holds;
        }

        String children(MapperDocument document, XmlElement parent) {
            StringBuilder result = new StringBuilder();
            for (XmlNode child : parent.children()) {
                if (child instanceof XmlText piece) {
                    result.append(text(document, piece));
                } else if (child instanceof XmlElement element) {
                    result.append(element(document, element));
                }
            }
            return result.toString();
        }

        private String element(MapperDocument document, XmlElement element) {
            return switch (element.name()) {
                case "if", "when", "otherwise" -> condition(document, element);
                case "choose" -> choose(document, element);
                case "where" -> trim(children(document, element), "WHERE", "", "AND |OR |AND\n|OR\n|AND\t|OR\t", "");
                case "set" -> trim(children(document, element), "SET", "", ",", ",");
                case "trim" ->
                    trim(
                            children(document, element),
                            orEmpty(element.value("prefix")),
                            orEmpty(element.value("suffix")),
                            orEmpty(element.value("prefixOverrides")),
                            orEmpty(element.value("suffixOverrides")));
                case "foreach" ->
                    " " + orEmpty(element.value("open")) + children(document, element) + orEmpty(element.value("close"))
                            + " ";
                case "include" -> {
                    Fragment fragment = fragment(document, element);
                    yield children(fragment.document(), fragment.element());
                }
                case "selectKey", "bind" -> "";
                default -> children(document, element);
            };
        }

        private String condition(MapperDocument document, XmlElement element) {
            if (!holds.test(element)) {
                return "";
            }
            included.add(element);
            return children(document, element);
        }

        private String choose(MapperDocument document, XmlElement choose) {
            for (XmlNode child : choose.children()) {
                if (child instanceof XmlElement branch && holds.test(branch)) {
                    return condition(document, branch);
                }
            }
            return "";
        }

        private String text(MapperDocument document, XmlText piece) {
            String raw = document.text().substring(piece.start(), piece.end());
            Matcher matcher = PLACEHOLDER.matcher(piece.cdata() ? raw : decode(raw));
            StringBuilder result = new StringBuilder();
            while (matcher.find()) {
                matcher.appendReplacement(result, Matcher.quoteReplacement(placeholder(matcher)));
            }
            return matcher.appendTail(result).toString();
        }

        private String placeholder(Matcher matcher) {
            if (matcher.group(1) == null) {
                String name = matcher.group(2).strip();
                return substitutions.getOrDefault(name.substring(name.lastIndexOf('.') + 1), UNKNOWN_SUBSTITUTION);
            }
            Matcher type = JDBC_TYPE.matcher(matcher.group(1));
            parameterTypes.add(type.find() ? type.group(1) : null);
            return "$" + parameterTypes.size();
        }
    }

    private static String trim(
            String content, String prefix, String suffix, String prefixOverrides, String suffixOverrides) {
        String body = content.strip();
        if (body.isEmpty()) {
            return "";
        }
        for (String override : prefixOverrides.split("\\|")) {
            if (!override.isEmpty() && body.regionMatches(true, 0, override, 0, override.length())) {
                body = body.substring(override.length());
                break;
            }
        }
        for (String override : suffixOverrides.split("\\|")) {
            int from = body.length() - override.length();
            if (!override.isEmpty() && from >= 0 && body.regionMatches(true, from, override, 0, override.length())) {
                body = body.substring(0, from);
                break;
            }
        }
        return " " + prefix + " " + body + " " + suffix + " ";
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String decode(String value) {
        return value.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&");
    }
}
