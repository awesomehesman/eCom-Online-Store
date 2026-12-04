package com.enterprise.fashion.ecommerce.search.application;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class SearchQueryNormalizer {
    private static final Pattern WHITE_SPACE = Pattern.compile("\\p{IsWhite_Space}+");

    List<String> terms(String raw) {
        if (raw == null || raw.length() > 320 || !StandardCharsets.UTF_8.newEncoder().canEncode(raw)
                || raw.getBytes(StandardCharsets.UTF_8).length > 320
                || raw.codePoints().anyMatch(cp -> Character.getType(cp) == Character.FORMAT
                    || (Character.isISOControl(cp) && !WHITE_SPACE.matcher(Character.toString(cp)).matches()))) {
            throw new IllegalArgumentException("Invalid Search query");
        }
        String normalized = normalize(raw);
        int length = normalized.codePointCount(0, normalized.length());
        String[] words = normalized.split(" ");
        if (length < 2 || length > 80 || words.length > 8) {
            throw new IllegalArgumentException("Invalid Search query bounds");
        }
        return Arrays.stream(words).distinct().sorted().toList();
    }

    String normalize(String text) {
        String compact = WHITE_SPACE.matcher(Normalizer.normalize(text, Normalizer.Form.NFC))
                .replaceAll(" ").replaceAll("^ | $", "");
        return Normalizer.normalize(compact.toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
    }
}
