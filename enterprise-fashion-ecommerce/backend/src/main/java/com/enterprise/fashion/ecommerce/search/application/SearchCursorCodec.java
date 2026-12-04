package com.enterprise.fashion.ecommerce.search.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

final class SearchCursorCodec {
    private static final byte VERSION = 1;
    record Cursor(String anchor, byte[] marker) {
        @Override public String toString() { return "Cursor[redacted]"; }
    }

    Cursor decode(String value) {
        if (value == null) return null;
        if (value.length() > 512 || !value.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid Search cursor");
        }
        byte[] bytes = Base64.getUrlDecoder().decode(value);
        if (bytes.length < 34 || bytes[0] != VERSION || !encodeBytes(bytes).equals(value)) {
            throw new IllegalArgumentException("Invalid Search cursor");
        }
        String anchor = new String(bytes, 1, bytes.length - 33, StandardCharsets.US_ASCII);
        if (!anchor.matches("[A-Za-z0-9_-]{1,128}")) throw new IllegalArgumentException("Invalid Search anchor");
        return new Cursor(anchor, Arrays.copyOfRange(bytes, bytes.length - 32, bytes.length));
    }

    String encode(String anchor, byte[] marker) {
        byte[] id = anchor.getBytes(StandardCharsets.US_ASCII);
        return encodeBytes(ByteBuffer.allocate(1 + id.length + marker.length)
                .put(VERSION).put(id).put(marker).array());
    }

    private String encodeBytes(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    byte[] marker(List<String> terms, int pageSize, List<SearchStorefrontProducts.Match> matches) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            frame(digest, "public-product-id-unsigned-utf8-v1");
            number(digest, pageSize);
            number(digest, terms.size());
            terms.forEach(term -> frame(digest, term));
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
