package com.pos.backend.dto;

import com.pos.backend.exception.NotFoundException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Uploaded pictures are stored as data URLs inside the product row. Responses carry a link to the
 * picture instead, so lists stay small and the browser caches each picture.
 *
 * <p>An &lt;img&gt; tag cannot send the login token, so the picture endpoint is open. The link
 * contains a key derived from the picture itself: only someone who received the link can use it,
 * and a new picture gets a new link.
 */
public record ProductImage(String contentType, byte[] bytes) {

    private static final String API = "/api/v1/products/";
    private static final int TAIL = 64;

    /** True in SQL for a picture that is served through a link. SVG stays inline: it can hold scripts. */
    private static final String STORED =
            "(%1$s LIKE 'data:image/%%;base64,%%' AND %1$s NOT LIKE 'data:image/svg%%')";

    /** Select list giving {@code image_link} and {@code image_tag} without reading the picture out. */
    public static String columns(String column) {
        String stored = STORED.formatted(column);
        return "CASE WHEN " + stored + " THEN NULL ELSE " + column + " END AS image_link, "
                + "CASE WHEN " + stored + " THEN CONCAT(CHAR_LENGTH(" + column + "), ':', RIGHT(" + column + ", " + TAIL
                + ")) END AS image_tag";
    }

    public static String url(long productId, String link, String tag) {
        return tag == null ? link : API + productId + "/image?v=" + key(tag);
    }

    public static String url(long productId, String raw) {
        return url(productId, raw, isStored(raw) ? tag(raw) : null);
    }

    /** True when a client sends back the link it was given, meaning "keep the current picture". */
    public static boolean isLinkOf(long productId, String value) {
        return value != null && value.trim().startsWith(API + productId + "/image");
    }

    public static ProductImage open(String raw, String key) {
        if (!isStored(raw) || !key(tag(raw)).equals(key)) {
            throw new NotFoundException("ไม่พบรูปสินค้า");
        }
        int comma = raw.indexOf(',');
        String type = raw.substring("data:".length(), raw.indexOf(';'));
        return new ProductImage(type, Base64.getMimeDecoder().decode(raw.substring(comma + 1)));
    }

    private static boolean isStored(String raw) {
        return raw != null && raw.matches("(?s)data:image/(?!svg)[A-Za-z0-9.+-]+;base64,.*");
    }

    private static String tag(String raw) {
        return raw.length() + ":" + raw.substring(Math.max(0, raw.length() - TAIL));
    }

    private static String key(String tag) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(tag.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
