package com.courier.modules.shipment.domain;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which package labels of each shipment were scanned during a manifest In Scan. A label carries
 * {@code <AWB>-NNN} ({@link PackageId}); a plain AWB scan stands for the only package of a
 * single-package shipment. A shipment is received only when every one of its packages
 * (1..numberOfPackages) is in the tally. AWBs compare case-insensitively.
 */
public final class PackageScanTally {

    private final Map<String, Set<Integer>> packagesByAwb = new HashMap<>();
    private final Set<String> plainAwbs = new HashSet<>();

    private PackageScanTally() {
    }

    public static PackageScanTally of(List<String> scanned) {
        PackageScanTally tally = new PackageScanTally();
        if (scanned == null) return tally;
        for (String raw : scanned) {
            if (raw == null || raw.isBlank()) continue;
            String value = raw.trim();
            PackageId.parse(value).ifPresentOrElse(
                    p -> tally.packagesByAwb.computeIfAbsent(key(p.number()), k -> new TreeSet<>()).add(p.packageNo()),
                    () -> tally.plainAwbs.add(key(value)));
        }
        return tally;
    }

    /** Package numbers 1..numberOfPackages scanned for this AWB, ascending. */
    public Set<Integer> packagesOf(String awb, int numberOfPackages) {
        Set<Integer> found = new TreeSet<>();
        for (int n : packagesByAwb.getOrDefault(key(awb), Set.of())) {
            if (n >= 1 && n <= numberOfPackages) found.add(n);
        }
        if (numberOfPackages == 1 && plainAwbs.contains(key(awb))) found.add(1);
        return found;
    }

    public int scannedCount(String awb, int numberOfPackages) {
        return packagesOf(awb, numberOfPackages).size();
    }

    /** Distinct package numbers scanned for this AWB, whatever the shipment's count. */
    public int scannedCount(String awb) {
        return packagesByAwb.getOrDefault(key(awb), Set.of()).size();
    }

    public boolean isComplete(String awb, int numberOfPackages) {
        return numberOfPackages >= 1 && scannedCount(awb, numberOfPackages) == numberOfPackages;
    }

    private static String key(String awb) {
        return awb.trim().toUpperCase(Locale.ROOT);
    }
}
