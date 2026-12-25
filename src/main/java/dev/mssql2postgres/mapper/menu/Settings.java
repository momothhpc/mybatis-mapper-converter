package dev.mssql2postgres.mapper.menu;

import dev.mssql2postgres.mapper.database.DatabaseType;
import dev.mssql2postgres.mapper.sync.SyncPlan;
import java.nio.file.Path;
import java.util.List;

/**
 * What the menu remembers between runs. Paths are kept as text so that the file stays easy to edit.
 *
 * @param from database the mappers are written for; null until the user chooses one
 * @param to database they are rewritten for; null until the user chooses one
 * @param project the working folder, which holds the modules and is rewritten in place; null until the user chooses one
 * @param modules names of the chosen module folders inside the project
 * @param schemas V1__tables.sql files
 * @param out folder for reports
 * @param config rules file; null uses the bundled rules
 * @param sync branches that are kept in step; null until the user does that once
 */
public record Settings(
        DatabaseType from,
        DatabaseType to,
        String project,
        List<String> modules,
        List<String> schemas,
        String out,
        String config,
        boolean skipCheck,
        SyncPlan sync) {

    public Settings {
        modules = modules == null ? List.of() : List.copyOf(modules);
        schemas = schemas == null ? List.of() : List.copyOf(schemas);
    }

    static Settings defaults(Path reports) {
        return new Settings(null, null, null, List.of(), List.of(), reports.toString(), null, false, null);
    }

    Settings withDatabases(DatabaseType newFrom, DatabaseType newTo) {
        return new Settings(newFrom, newTo, project, modules, schemas, out, config, skipCheck, sync);
    }

    Settings withProject(String newProject, List<String> newModules) {
        return new Settings(
                from,
                to,
                newProject,
                newModules,
                schemas,
                out,
                config,
                skipCheck,
                newProject.equals(project) ? sync : null);
    }

    Settings withSchemas(List<String> newSchemas) {
        return new Settings(from, to, project, modules, newSchemas, out, config, skipCheck, sync);
    }

    Settings withOut(String newOut) {
        return new Settings(from, to, project, modules, schemas, newOut, config, skipCheck, sync);
    }

    Settings withConfig(String newConfig) {
        return new Settings(from, to, project, modules, schemas, out, newConfig, skipCheck, sync);
    }

    Settings withSkipCheck(boolean newSkipCheck) {
        return new Settings(from, to, project, modules, schemas, out, config, newSkipCheck, sync);
    }

    Settings withSync(SyncPlan newSync) {
        return new Settings(from, to, project, modules, schemas, out, config, skipCheck, newSync);
    }
}
