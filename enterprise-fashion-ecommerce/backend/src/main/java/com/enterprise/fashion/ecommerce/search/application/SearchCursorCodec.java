package com.enterprise.fashion.ecommerce.search.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

final class SearchCursorCodec {
    record Cursor(int version, String anchor, byte[] marker) {
        @Override public String toString() { return "Cursor[redacted]"; }
    }

    Cursor decode(String value) {
        if (value == null) return null;
        if (value.length() > 512 || !value.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid Search cursor");
        }
        byte[] bytes = Base64.getUrlDecoder().decode(value);
        if (bytes.length < 34 || (bytes[0] != 1 && bytes[0] != 2 && bytes[0] != 3 && bytes[0] != 4)
                || !encodeBytes(bytes).equals(value)) {
            throw new IllegalArgumentException("Invalid Search cursor");
        }
        String anchor = new String(bytes, 1, bytes.length - 33, StandardCharsets.US_ASCII);
        if (!anchor.matches("[A-Za-z0-9_-]{1,128}")) throw new IllegalArgumentException("Invalid Search anchor");
        return new Cursor(bytes[0], anchor, Arrays.copyOfRange(bytes, bytes.length - 32, bytes.length));
    }

    String encode(String anchor, byte[] marker) {
        return encode(1, anchor, marker);
    }

    String encode(int version, String anchor, byte[] marker) {
        byte[] id = anchor.getBytes(StandardCharsets.US_ASCII);
        return encodeBytes(ByteBuffer.allocate(1 + id.length + marker.length)
                .put((byte) version).put(id).put(marker).array());
    }

    private String encodeBytes(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    byte[] marker(List<String> terms, int pageSize, List<SearchStorefrontProducts.Match> matches) {
        return marker("public-product-id-unsigned-utf8-v1", terms, pageSize, List.of(), matches);
    }

    byte[] filteredMarker(List<String> terms, String size, String colour, String sort, int pageSize,
            List<SearchStorefrontProducts.Match> matches) {
        return marker("storefront-product-filter-sort-v2", terms, pageSize,
                List.of(size == null ? "" : size, colour == null ? "" : colour, sort), matches);
    }

    byte[] priceMarker(List<String> terms, String size, String colour, String min, String max, String sort, int pageSize,
            List<SearchStorefrontProducts.Match> matches) {
        return marker("storefront-product-price-filter-v3", terms, pageSize,
                List.of(size == null ? "" : size, colour == null ? "" : colour, min, max, "ZAR", sort), matches);
    }

    /**
     * Creates a v4 cursor marker for Category-filtered search results.
     * Binds the Category ID, navigation revision, and all filter criteria.
     */
    byte[] categoryMarker(List<String> terms, String size, String colour, String categoryId, long navigationRevision,
            String sort, int pageSize, List<SearchStorefrontProducts.Match> matches) {
        return marker("storefront-product-category-filter-v4", terms, pageSize,
                List.of(size == null ? "" : size, colour == null ? "" : colour, categoryId,
                        Long.toString(navigationRevision), sort), matches);
    }

    /**
     * Creates a v4 cursor marker for combined Category and Price filtered search results.
     */
    byte[] categoryPriceMarker(List<String> terms, String size, String colour, String categoryId,
            long navigationRevision, String min, String max, String sort, int pageSize,
            List<SearchStorefrontProducts.Match> matches) {
        return marker("storefront-product-category-price-filter-v4", terms, pageSize,
                List.of(size == null ? "" : size, colour == null ? "" : colour, categoryId,
                        Long.toString(navigationRevision), min, max, "ZAR", sort), matches);
    }

    private byte[] marker(String scope, List<String> terms, int pageSize, List<String> criteria,
            List<SearchStorefrontProducts.Match> matches) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            frame(digest, scope);
            number(digest, pageSize);
            number(digest, terms.size());
            terms.forEach(term -> frame(digest, term));
            criteria.forEach(value -> frame(digest, value));
            number(digest, matches.size());
            for (var match : matches) {
                frame(digest, match.productId());
                frame(digest, match.name());
            }
            return digest.digest();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private void frame(MessageDigest digest, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        number(digest, bytes.length);
        digest.update(bytes);
    }

    private void number(MessageDigest digest, int value) {
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value).array());
    }
}
