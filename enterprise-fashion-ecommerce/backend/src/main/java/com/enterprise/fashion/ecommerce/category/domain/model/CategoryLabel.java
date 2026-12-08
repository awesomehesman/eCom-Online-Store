package com.enterprise.fashion.ecommerce.category.domain.model;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;

/**
 * Governed Category label with display form and comparison key.
 *
 * <p>Accepts Unicode letters, marks, numbers, punctuation and symbols plus U+0020 (ASCII space).
 * Rejects other whitespace, controls, formatting, and other general categories.
 *
 * <p>Prepares display label in NFC, collapses space runs, trims, and requires at least one
 * letter or number. Comparison key is NFC of the prepared label lowercased with Locale.ROOT.
 * Accents and compatibility distinctions remain distinct.
 */
public final class CategoryLabel {

    private static final int MAX_BYTES = 320;
    private static final int MAX_DISPLAY_CODE_POINTS = 80;

    private final String display;
    private final String comparisonKey;

    private CategoryLabel(String display, String comparisonKey) {
        this.display = display;
        this.comparisonKey = comparisonKey;
    }

    /**
     * Prepares a valid Category label from raw input.
     *
     * @param raw the raw input label (at most 320 UTF-8 bytes)
     * @return the prepared label with display and comparison key
     * @throws IllegalArgumentException if the input is invalid
     */
    public static CategoryLabel prepare(String raw) {
        if (raw == null || raw.length() > MAX_BYTES
                || !raw.codePoints().allMatch(CategoryLabel::supported)
                || utf8Bytes(raw) > MAX_BYTES) {
            throw invalid();
        }
        String display = Normalizer.normalize(raw, Normalizer.Form.NFC).trim().replaceAll(" +", " ");
        if (display.codePointCount(0, display.length()) > MAX_DISPLAY_CODE_POINTS
                || display.codePoints().noneMatch(CategoryLabel::letterOrNumber)) {
            throw invalid();
        }
        String key = Normalizer.normalize(display.toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
        if (utf8Bytes(key) > MAX_BYTES) {
            throw invalid();
        }
        return new CategoryLabel(display, key);
    }

    private static boolean letterOrNumber(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isLetterOrDigit(codePoint)
                || type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER;
    }

    private static boolean supported(int codePoint) {
        if (codePoint == ' ') return true;
        return switch (Character.getType(codePoint)) {
            case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                    Character.MODIFIER_LETTER, Character.OTHER_LETTER, Character.NON_SPACING_MARK,
                    Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.DECIMAL_DIGIT_NUMBER,
                    Character.LETTER_NUMBER, Character.OTHER_NUMBER, Character.CONNECTOR_PUNCTUATION,
                    Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
                    Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION,
                    Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL,
                    Character.OTHER_SYMBOL -> true;
            default -> false;
        };
    }

    private static int utf8Bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid Category label");
    }

    /** The normalized display form. */
    public String display() {
        return display;
    }

    /** The comparison key for semantic uniqueness. */
    public String comparisonKey() {
        return comparisonKey;
    }
}
