package dev.mssql2postgres.mapper.convert;

import dev.mssql2postgres.mapper.config.ConversionConfig;
import dev.mssql2postgres.mapper.performance.RowNumberPagingRule;
import dev.mssql2postgres.mapper.rule.ApplyRule;
import dev.mssql2postgres.mapper.rule.BracketRule;
import dev.mssql2postgres.mapper.rule.CastRule;
import dev.mssql2postgres.mapper.rule.ConstructRule;
import dev.mssql2postgres.mapper.rule.FunctionRule;
import dev.mssql2postgres.mapper.rule.GeneratedKeyRule;
import dev.mssql2postgres.mapper.rule.JdbcTypeRule;
import dev.mssql2postgres.mapper.rule.JsonRule;
import dev.mssql2postgres.mapper.rule.MapResultRule;
import dev.mssql2postgres.mapper.rule.ModificationRule;
import dev.mssql2postgres.mapper.rule.NationalStringRule;
import dev.mssql2postgres.mapper.rule.SqlRule;
import dev.mssql2postgres.mapper.rule.TableDefinitionRule;
import dev.mssql2postgres.mapper.rule.TableHintRule;
import dev.mssql2postgres.mapper.rule.TopRule;
import dev.mssql2postgres.mapper.xml.MapperDocument;
import dev.mssql2postgres.mapper.xml.MapperXmlParser;
import dev.mssql2postgres.mapper.xml.XmlElement;
import dev.mssql2postgres.mapper.xml.XmlNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Runs every rule on a mapper and returns the new text; the file itself is not touched. */
public final class MapperConverter {

    private static final Set<String> MAPPING_ELEMENTS = Set.of("resultMap", "parameterMap");

    private final ConversionConfig config;
    private final SqlRule mappingRule = new JdbcTypeRule();
    private final List<SqlRule> rules = List.of(
            mappingRule,
            new GeneratedKeyRule(),
            new CastRule(),
            new JsonRule(),
            new FunctionRule(),
            new BracketRule(),
            new TableDefinitionRule(),
            new NationalStringRule(),
            new TableHintRule(),
            new ApplyRule(),
            new ModificationRule(),
            new MapResultRule(),
            // LIMIT goes to the very end, after anything another rule adds there.
            new TopRule(),
            new ConstructRule());
    private final SqlRule pagingRule = new RowNumberPagingRule();

    public MapperConverter(ConversionConfig config) {
        this.config = config;
    }

    public ConvertedMapper convert(MapperDocument document) {
        TextEdits edits = new TextEdits();
        List<SqlContext> contexts = new ArrayList<>();
        for (XmlElement element : document.sqlElements()) {
            SqlContext context = new SqlContext(document, element, config, edits);
            rules.forEach(rule -> rule.apply(context));
            contexts.add(context);
        }
        for (XmlNode child : document.root().children()) {
            if (child instanceof XmlElement element && MAPPING_ELEMENTS.contains(element.name())) {
                SqlContext context = new SqlContext(document, element, config, edits);
                mappingRule.apply(context);
                contexts.add(context);
            }
        }
        List<Finding> findings = new ArrayList<>();
        contexts.forEach(context -> findings.addAll(context.findings()));
        String postgresText = edits.apply(document.text());
        TextEdits pagingEdits = new TextEdits();
        findings.addAll(rewritePaging(document, edits, postgresText, pagingEdits));
        return new ConvertedMapper(document, pagingEdits.apply(postgresText), findings);
    }

    /** Runs on the text that is already PostgreSQL, because it moves whole clauses that other rules edit inside. */
    private List<Finding> rewritePaging(
            MapperDocument original, TextEdits edits, String postgresText, TextEdits pagingEdits) {
        MapperDocument postgres = MapperXmlParser.parse(original.name(), postgresText);
        List<Finding> findings = new ArrayList<>();
        for (XmlElement element : postgres.sqlElements()) {
            SqlContext context = new SqlContext(postgres, element, config, pagingEdits);
            pagingRule.apply(context);
            findings.addAll(context.findings(offset -> original.lineOf(edits.originalOffset(offset))));
        }
        return findings;
    }
}
