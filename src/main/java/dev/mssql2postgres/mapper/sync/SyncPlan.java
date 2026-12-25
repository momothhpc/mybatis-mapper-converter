package dev.mssql2postgres.mapper.sync;

/**
 * Which branches are kept in step. The menu remembers it.
 *
 * @param source branch that is still written for the old database
 * @param target branch for the new database, with the changes made by hand
 * @param folder worktree of the target branch, next to the project
 */
public record SyncPlan(String source, String target, String folder) {

    private static final String AUTO_SUFFIX = "-auto";

    /**
     * The branch that only this tool writes: the source branch, converted, without any change made by hand. Merging it
     * into the target lets git tell new code from manual fixes.
     */
    public String autoBranch() {
        return target + AUTO_SUFFIX;
    }
}
