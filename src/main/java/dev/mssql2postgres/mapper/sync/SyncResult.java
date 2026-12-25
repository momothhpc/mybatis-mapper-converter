package dev.mssql2postgres.mapper.sync;

import java.util.List;

/**
 * @param outcome how the run ended
 * @param conflicts places to solve by hand; empty unless the merge stopped
 */
public record SyncResult(Outcome outcome, List<MergeConflict> conflicts) {

    public enum Outcome {
        /** The target branch was made from the converted source. */
        CREATED,
        MERGED,
        /** The source has nothing that the target does not have yet. */
        UP_TO_DATE,
        /** This run stopped at conflicts, which are left in the folder. */
        CONFLICTS,
        /** An earlier run stopped at conflicts that are not solved yet; nothing was done. */
        STILL_IN_CONFLICT
    }
}
