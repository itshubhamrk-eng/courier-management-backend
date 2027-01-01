package com.courier.modules.shipment.domain;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Package-level identifier printed on each shipment label: {@code <shipment number>-NNN},
 * e.g. {@code PUN-000103-002} is package 2 of shipment {@code PUN-000103}. Labels printed before
 * 2027 carry {@code <AWB>-NNN}, so {@code number} may be either and readers must try both.
 */
public record PackageId(String number, int packageNo) {

    private static final Pattern FORMAT = Pattern.compile("^(.+)-(\\d{3})$");

    /** Splits a scanned value into shipment number (or AWB) + package number; empty when it isn't
     *  package-shaped. Does not check the shipment exists or the package is in range — callers
     *  try the whole value first, so a real number that happens to end in {@code -NNN} wins. */
    public static Optional<PackageId> parse(String scanned) {
        if (scanned == null) return Optional.empty();
        Matcher m = FORMAT.matcher(scanned.trim());
        if (!m.matches()) return Optional.empty();
        int n = Integer.parseInt(m.group(2));
        return n < 1 ? Optional.empty() : Optional.of(new PackageId(m.group(1), n));
    }
}
