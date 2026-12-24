package com.hotelmanagement.hotel;

/**
 * Trimming rules for the free-text hotel, room type and room fields.
 *
 * <p>"Blank" means any kind of whitespace, not only the space bar: tab, newline, carriage return, form feed,
 * vertical tab, non-breaking space and the other Unicode space characters. This is at least as wide as the set the
 * V8 migration's CHECK constraints reject, so a value that passes through {@link #strip} can never be refused by
 * the database for being untrimmed or blank.
 */
public final class HotelText {

    private HotelText() {}

    /** True for every character the V8 constraints treat as whitespace, and a few more. */
    static boolean isBlankChar(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u0085';
    }

    /** The text without leading and trailing whitespace of any kind; null stays null. */
    public static String strip(String value) {
        if (value == null) {
            return null;
        }
        int start = 0;
        int end = value.length();
        while (start < end && isBlankChar(value.charAt(start))) {
            start++;
        }
        while (end > start && isBlankChar(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    /** Stripped text, or null when nothing is left. For optional fields, where blank means "not set". */
    public static String stripToNull(String value) {
        String stripped = strip(value);
        return stripped == null || stripped.isEmpty() ? null : stripped;
    }

    public static boolean isBlank(String value) {
        String stripped = strip(value);
        return stripped == null || stripped.isEmpty();
    }
}
