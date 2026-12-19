package com.courier.shared.gst;

import java.util.regex.Pattern;

/**
 * HSN (goods) or SAC (services) code as stated on an invoice line: 4, 6 or 8 digits.
 * Only the shape is checked; whether the code exists is the government master's call.
 */
public final class HsnCode {

    private static final Pattern SHAPE = Pattern.compile("^([0-9]{4}|[0-9]{6}|[0-9]{8})$");

    private HsnCode() {
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.replace(" ", "").trim();
    }

    public static boolean isValid(String code) {
        return code != null && SHAPE.matcher(code).matches();
    }
}
