package dev.mssql2postgres.mapper.sync;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A place that git could not merge.
 *
 * @param file path inside the repository
 * @param line 1-based line of the conflict; 0 when the whole file is in conflict
 * @param description the statements it touches, or why the whole file is in conflict
 */
public record MergeConflict(String file, int line, String description) {

    private static final Pattern MARKER_OR_TAG = Pattern.compile(
            "(?m)^(?<marker><<<<<<<|>>>>>>>) "
                    + "|<(?<close>/?)(?:select|insert|update|delete|sql|resultMap)\\b(?:[^>]*?\\bid\\s*=\\s*[\"'](?<id>[^\"']+))?");

    /** The conflicts that git marked in a file, with the id of every statement they touch. */
    static List<MergeConflict> inText(String file, String text) {
        List<MergeConflict> result = new ArrayList<>();
        Set<String> touched = new LinkedHashSet<>();
        String open = null;
        int start = -1;
        Matcher matcher = MARKER_OR_TAG.matcher(text);
        while (matcher.find()) {
            String marker = matcher.group("marker");
            if (marker == null) {
                open = matcher.group("close").isEmpty() ? matcher.group("id") : null;
            } else if (marker.startsWith("<")) {
                start = matcher.start();
                touched.clear();
            } else if (start >= 0) {
                int line = (int) text.substring(0, start).lines().count() + 1;
                result.add(new MergeConflict(
                        file, line, touched.isEmpty() ? "ngoài câu SQL" : "câu " + String.join(", ", touched)));
                start = -1;
            }
            if (start >= 0 && open != null) {
                touched.add(open);
            }
        }
        return result;
    }
}
