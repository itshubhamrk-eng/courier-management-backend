package com.courier.modules.ewaybill.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/** Vehicle numbers as the E-Way Bill system accepts them: no spaces, in one of its published formats. */
public final class VehicleNumber {

    /** MH12AB1234, MH121234, an old ABC1234, or a DF / TM / BP / NP (defence, temporary, border) number. */
    private static final Pattern FORMAT = Pattern.compile(
            "^([A-Z]{2}\\d{2,3}[A-Z]{0,3}\\d{4}|[A-Z]{3}\\d{4}|(DF|TM|BP|NP)[A-Z0-9]{5,13})$");

    private VehicleNumber() {
    }

    /** Upper case without spaces and dashes; null when nothing is left. */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        return cleaned.isEmpty() ? null : cleaned;
    }

    /** @param number already {@link #normalize normalized} */
    public static boolean isValid(String number) {
        return number != null && number.length() >= 7 && number.length() <= 15 && FORMAT.matcher(number).matches();
    }
}
