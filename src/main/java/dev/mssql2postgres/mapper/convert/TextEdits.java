package dev.mssql2postgres.mapper.convert;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Small replacements on one text, collected first and applied together. */
public final class TextEdits {

    private record Edit(int start, int end, String replacement) {}

    private final List<Edit> edits = new ArrayList<>();

    public void replace(int start, int end, String replacement) {
        for (Edit edit : edits) {
            boolean overlaps = start < edit.end && edit.start < end;
            if (overlaps) {
                throw new IllegalStateException("Two rules change the same text at offset " + start);
            }
        }
        edits.add(new Edit(start, end, replacement));
    }

    public void insert(int offset, String addition) {
        replace(offset, offset, addition);
    }

    public void delete(int start, int end) {
        replace(start, end, "");
    }

    public boolean isEmpty() {
        return edits.isEmpty();
    }

    public String apply(String text) {
        return apply(text, 0, text.length());
    }

    /** The part of the text between two offsets after the edits inside it. */
    public String apply(String text, int start, int end) {
        List<Edit> inside = sorted(edits.stream()
                .filter(edit -> edit.start >= start && edit.end <= end)
                .toList());
        StringBuilder result = new StringBuilder();
        int position = start;
        for (Edit edit : inside) {
            result.append(text, position, edit.start).append(edit.replacement);
            position = edit.end;
        }
        return result.append(text, position, end).toString();
    }

    /** Where an offset of the edited text was before the edits; inside a replacement, the start of that edit. */
    public int originalOffset(int editedOffset) {
        int shift = 0;
        for (Edit edit : sorted(edits)) {
            int editedStart = edit.start + shift;
            if (editedOffset < editedStart) {
                break;
            }
            if (editedOffset < editedStart + edit.replacement.length()) {
                return edit.start;
            }
            shift += edit.replacement.length() - (edit.end - edit.start);
        }
        return editedOffset - shift;
    }

    private static List<Edit> sorted(List<Edit> unsorted) {
        return unsorted.stream()
                .sorted(Comparator.comparingInt(Edit::start).thenComparingInt(Edit::end))
                .toList();
    }
}
