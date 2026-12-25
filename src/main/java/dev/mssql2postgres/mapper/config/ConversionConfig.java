package dev.mssql2postgres.mapper.config;

import dev.mssql2postgres.mapper.convert.Level;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The rules of conversion.yml.
 *
 * @param wrappingFunctions functions that keep an index from being used when they are put around a column
 * @param pagedParameter null when the project has no paging interceptor
 */
public record ConversionConfig(
        Map<String, String> functionRenames,
        Map<String, String> callReplacements,
        Map<String, TypeMapping> types,
        Map<String, String> jdbcTypes,
        Set<String> droppableTableHints,
        List<Construct> constructs,
        List<ProjectLine> projectLines,
        Map<String, String> checkSubstitutions,
        Set<String> reservedWords,
        Set<String> wrappingFunctions,
        PagedParameter pagedParameter) {

    public ConversionConfig {
        wrappingFunctions = wrappingFunctions == null ? Set.of() : wrappingFunctions;
    }

    /** @param keepArguments null means true */
    public record TypeMapping(String target, String defaultArguments, String targetWhenMax, Boolean keepArguments) {}

    /** The field that makes a parameter object paged, for example {@code Page page}. */
    public record PagedParameter(String type, String field) {}

    public record Construct(String match, Level level, String advice) {}

    /** @param files comma-separated file extensions */
    public record ProjectLine(String files, String regex, String advice) {}
}
