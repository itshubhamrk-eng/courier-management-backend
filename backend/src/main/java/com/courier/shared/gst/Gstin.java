package com.courier.shared.gst;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The one place a GSTIN (GST Identification Number) is checked. Two levels:
 *
 * <ul>
 *   <li>{@link #isWellFormed} — the 15-character shape only (2-digit state code, PAN,
 *       entity number, {@code Z}, check character). What every pre-existing screen
 *       (branches, billing firms, customers, customer imports) has always enforced; those
 *       keep this level so a stored GSTIN with a bad check character never blocks an
 *       unrelated edit.</li>
 *   <li>{@link #isValid} — shape plus the check character (the GSTN mod-36 checksum over
 *       the first 14 characters). Used for E-Way Bill party GSTINs, where a typo would
 *       otherwise only surface as a rejection from the government portal.</li>
 * </ul>
 *
 * <p>{@link #URP} ("unregistered person") is the conventional stand-in where a party has no
 * GSTIN. It is not a GSTIN, so neither check accepts it; callers that allow an unregistered
 * party test {@link #isUnregistered} first.
 */
public final class Gstin {

    /** Stand-in for a party without a GSTIN (unregistered person). */
    public static final String URP = "URP";

    private static final Pattern SHAPE = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final String CHARSET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private Gstin() {
    }

    /** Trimmed and upper-cased; null or blank becomes null. */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    public static boolean isWellFormed(String gstin) {
        return gstin != null && SHAPE.matcher(gstin).matches();
    }

    /** Well-formed and the 15th character is the right check character. */
    public static boolean isValid(String gstin) {
        return isWellFormed(gstin) && checkCharacter(gstin) == gstin.charAt(14);
    }

    public static boolean isUnregistered(String value) {
        return URP.equalsIgnoreCase(value == null ? null : value.trim());
    }

    /** The two-digit GST state code a well-formed GSTIN starts with, e.g. "27" for Maharashtra. */
    public static Optional<String> stateCode(String gstin) {
        return isWellFormed(gstin) ? Optional.of(gstin.substring(0, 2)) : Optional.empty();
    }

    /** GSTN mod-36 checksum over the first 14 characters. */
    static char checkCharacter(String gstin) {
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int product = CHARSET.indexOf(gstin.charAt(i)) * (i % 2 == 0 ? 1 : 2);
            sum += product / 36 + product % 36;
        }
        return CHARSET.charAt((36 - sum % 36) % 36);
    }
}
