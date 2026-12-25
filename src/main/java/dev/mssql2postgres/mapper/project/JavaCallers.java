package dev.mssql2postgres.mapper.project;

import dev.mssql2postgres.mapper.config.ConversionConfig.PagedParameter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Guesses from the Java text whether and how a mapped statement is used. */
public final class JavaCallers {

    private static final Pattern COMMENT = Pattern.compile("/\\*.*?\\*/|(?<!:)//[^\n]*", Pattern.DOTALL);
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_$][\\w$]*");
    private static final Pattern CLASS_NAME = Pattern.compile("\\bclass\\s+(\\w+)");

    /** Sources by every identifier in them: a project has thousands of files and thousands of statements. */
    private final Map<String, List<String>> sourcesByIdentifier = new HashMap<>();

    private final Set<String> pagedTypes;

    /** @param pagedParameter how the project marks a paged statement; null when it does not */
    public JavaCallers(Collection<String> sources, PagedParameter pagedParameter) {
        for (String source : sources) {
            String code = COMMENT.matcher(source).replaceAll(" ");
            Set<String> identifiers = IDENTIFIER
                    .matcher(code)
                    .results()
                    .map(MatchResult::group)
                    .collect(Collectors.toCollection(HashSet::new));
            identifiers.forEach(identifier -> sourcesByIdentifier
                    .computeIfAbsent(identifier, key -> new ArrayList<>())
                    .add(code));
        }
        this.pagedTypes = pagedParameter == null ? Set.of() : pagedTypes(pagedParameter);
    }

    private Set<String> pagedTypes(PagedParameter paged) {
        Pattern field = Pattern.compile("\\b" + Pattern.quote(paged.type()) + "\\s*(<[^>;]*>)?\\s+"
                + Pattern.quote(paged.field()) + "\\s*[;=]");
        return mentioning(paged.type()).stream()
                .filter(source -> field.matcher(source).find())
                .map(CLASS_NAME::matcher)
                .filter(Matcher::find)
                .map(matcher -> matcher.group(1))
                .collect(Collectors.toSet());
    }

    private List<String> mentioning(String identifier) {
        return sourcesByIdentifier.getOrDefault(identifier, List.of());
    }

    private static String simpleName(String namespace) {
        return namespace.substring(namespace.lastIndexOf('.') + 1);
    }

    private List<String> interfaceSources(String simpleName) {
        Pattern declaration = Pattern.compile("\\binterface\\s+" + Pattern.quote(simpleName) + "\\b");
        return mentioning(simpleName).stream()
                .filter(source -> declaration.matcher(source).find())
                .toList();
    }

    /**
     * False only when the mapper interface is in the sources and no variable of that type calls the method. A method
     * inherited from a parent interface, or a mapper used as a type argument, may be called in ways this cannot see.
     */
    public boolean mayBeUsed(String namespace, String statement) {
        String simpleName = simpleName(namespace);
        String quotedName = Pattern.quote(simpleName);
        Pattern method = Pattern.compile("\\b" + Pattern.quote(statement) + "\\s*\\(");
        Pattern typeArgument = Pattern.compile("[<,]\\s*" + quotedName + "\\s*[,>]");
        List<String> interfaces = interfaceSources(simpleName);
        boolean declared =
                interfaces.stream().anyMatch(source -> method.matcher(source).find());
        boolean inherits = interfaces.stream().anyMatch(source -> source.contains(" extends "));
        if (interfaces.isEmpty() || (!declared && inherits)) {
            return true;
        }
        Pattern variable = Pattern.compile("\\b" + quotedName + "\\s+(\\w+)\\s*[;=,)]");
        return mentioning(simpleName).stream()
                .anyMatch(source ->
                        typeArgument.matcher(source).find() || callsThroughVariable(source, variable, statement));
    }

    /**
     * True when the mapper method takes one object, without @Param, that has the paging field of the project: its
     * interceptor then adds OFFSET to the statement.
     */
    public boolean isPaged(String namespace, String statement) {
        Pattern method = Pattern.compile("\\b" + Pattern.quote(statement) + "\\s*\\(\\s*(\\w+)\\s+\\w+\\s*\\)");
        return interfaceSources(simpleName(namespace)).stream()
                .map(method::matcher)
                .filter(Matcher::find)
                .anyMatch(matcher -> pagedTypes.contains(matcher.group(1)));
    }

    private static boolean callsThroughVariable(String source, Pattern variable, String statement) {
        Matcher matcher = variable.matcher(source);
        while (matcher.find()) {
            String call = "\\b" + matcher.group(1) + "\\s*(\\.|::)\\s*" + Pattern.quote(statement) + "\\b";
            if (Pattern.compile(call).matcher(source).find()) {
                return true;
            }
        }
        return false;
    }
}
