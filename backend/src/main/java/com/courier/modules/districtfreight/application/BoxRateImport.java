package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.PessimisticLockingFailureException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.courier.modules.districtfreight.application.FreightSheetParsing.tryParseDecimal;

/**
 * What the customer and CP box rate imports do with their rows. Rows are grouped by destination
 * district: one rate per district is saved through the {@link Target}, a district with differing or
 * unreadable rows is refused as a whole, and nothing is ever deleted.
 *
 * <p>Call it without a transaction, so each district's upsert commits or rolls back on its own.
 */
@Slf4j
@RequiredArgsConstructor
public final class BoxRateImport {

    private static final String OK = "OK";
    private static final String CREATED = "CREATED";
    private static final String UPDATED = "UPDATED";
    private static final String ERROR = "ERROR";

    private static final String ZERO_RATE = "Rate per box must be greater than zero.";
    private static final String NOT_A_NUMBER = "Rate Per Box must be a number.";

    /** A rate and ODA charge as they would be stored. */
    public record Amounts(BigDecimal rate, BigDecimal odaCharge) {
    }

    /** One district's new values; a null ODA field means the sheet says nothing about it. */
    public record Change(UUID districtId, BigDecimal rate, Boolean odaApplicable, BigDecimal odaCharge) {
    }

    /** The rate list being imported into. */
    public interface Target {

        /** Rounds and checks as saving would; a null charge is not being set.
         *  @throws BusinessRuleException when the amounts could not be saved */
        Amounts stored(BigDecimal rate, BigDecimal odaCharge);

        /** Whether the row on file for this district is switched off. Must not need a transaction. */
        boolean isInactive(UUID districtId);

        /** Creates or updates the district's row, in its own transaction. True when created. */
        boolean upsert(Change change);
    }

    /** @param status OK (preview), CREATED, UPDATED or ERROR */
    public record RowResult(int rowNumber, String pincode, String districtName, BigDecimal ratePerBox,
                            String status, String message) {
    }

    public record Result(int totalRows, int okDistricts, int failedRows, List<RowResult> rows) {
    }

    private final PincodeCoverageLookupPort pincodeLookup;
    private final DistrictLookupPort districtLookup;

    public Result run(List<BoxRateSheet.Row> sheetRows, Target target, boolean dryRun) {
        List<RowResult> results = new ArrayList<>();
        Map<UUID, List<Entry>> byDistrict = new LinkedHashMap<>();
        Map<String, Destination> destinations = new HashMap<>();
        // Rows with a known district but unreadable values: that district is not saved at all.
        Map<UUID, List<Integer>> badRows = new HashMap<>();
        for (BoxRateSheet.Row row : sheetRows) {
            Destination destination = null;
            try {
                destination = destination(row, destinations);
                Entry entry = entry(row, destination, target);
                byDistrict.computeIfAbsent(destination.districtId(), k -> new ArrayList<>()).add(entry);
            } catch (BusinessRuleException e) {
                if (destination != null) {
                    badRows.computeIfAbsent(destination.districtId(), k -> new ArrayList<>()).add(row.rowNumber());
                }
                results.add(new RowResult(row.rowNumber(), blankToNull(row.pincode()),
                        destination != null ? destination.name() : blankToNull(row.district()),
                        tryParseDecimal(row.rate()), ERROR, e.getMessage()));
            }
        }

        int okDistricts = 0;
        for (List<Entry> group : byDistrict.values()) {
            List<Integer> bad = badRows.get(group.get(0).destination().districtId());
            Saved saved = bad == null ? save(target, group, dryRun)
                    : new Saved(ERROR, "Fix %s first.".formatted(rowNumbers(bad)));
            if (!ERROR.equals(saved.status())) {
                okDistricts++;
            }
            for (Entry e : group) {
                results.add(new RowResult(e.rowNumber(), blankToNull(e.pincode()), e.destination().name(),
                        e.rate(), saved.status(), saved.message()));
            }
        }
        results.sort(Comparator.comparingInt(RowResult::rowNumber));
        int failed = (int) results.stream().filter(r -> ERROR.equals(r.status())).count();
        return new Result(sheetRows.size(), okDistricts, failed, results);
    }

    /** The district column wins over the pin code. Looked up once per distinct value in the file. */
    private Destination destination(BoxRateSheet.Row row, Map<String, Destination> cache) {
        if (!row.district().isBlank()) {
            return cache.computeIfAbsent("D:" + row.district().toLowerCase(Locale.ROOT), k -> {
                DistrictLookupPort.DistrictRef district = districtLookup.findDistrictByName(row.district())
                        .orElseThrow(() -> new BusinessRuleException(
                                "District \"%s\" is not on file.".formatted(row.district())));
                return new Destination(district.districtId(), district.code(), district.name(), district.active());
            });
        }
        if (row.pincode().isBlank()) {
            throw new BusinessRuleException("Enter a Pin Code or District.");
        }
        return cache.computeIfAbsent("P:" + row.pincode(), k -> {
            PincodeCoverageLookupPort.CoverageRef pin = pincodeLookup.findByPincode(row.pincode())
                    .orElseThrow(() -> new BusinessRuleException(
                            "Pincode %s is not on file.".formatted(row.pincode())));
            return new Destination(pin.districtId(), pin.districtCode(), pin.districtName(), pin.districtActive());
        });
    }

    /** Validates one row's values the way saving them would, so preview and import refuse the same rows. */
    private static Entry entry(BoxRateSheet.Row row, Destination destination, Target target) {
        if (!destination.active()) {
            throw new BusinessRuleException(
                    "District %s is inactive and cannot be used as a destination.".formatted(destination.code()));
        }
        BigDecimal rate = tryParseDecimal(row.rate());
        if (rate == null) {
            // tryParseDecimal also gives null for a negative number, which is still a number.
            throw new BusinessRuleException(row.rate().isBlank() || isNumber(row.rate()) ? ZERO_RATE : NOT_A_NUMBER);
        }
        Boolean odaApplicable = yesNo(row.odaApplicable());
        BigDecimal odaCharge = null;
        if (!row.odaCharge().isBlank()) {
            odaCharge = tryParseDecimal(row.odaCharge());
            if (odaCharge == null) {
                throw new BusinessRuleException("ODA charge must be a number of zero or more.");
            }
        }
        Amounts stored = target.stored(rate, odaCharge);
        return new Entry(row.rowNumber(), row.pincode(), destination, stored.rate(), odaApplicable,
                odaCharge == null ? null : stored.odaCharge());
    }

    private static boolean isNumber(String text) {
        try {
            new BigDecimal(text.replace(",", "").replace("₹", "").trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static Boolean yesNo(String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "" -> null;
            case "yes", "y", "true", "1" -> true;
            case "no", "n", "false", "0" -> false;
            default -> throw new BusinessRuleException("ODA Applicable must be Yes or No.");
        };
    }

    /** One district's rows: refused if they disagree, otherwise one upsert (none on a dry run). */
    private Saved save(Target target, List<Entry> group, boolean dryRun) {
        Destination destination = group.get(0).destination();

        Map<BigDecimal, List<Entry>> byRate = group.stream()
                .collect(Collectors.groupingBy(Entry::rate, LinkedHashMap::new, Collectors.toList()));
        if (byRate.size() > 1) {
            String rates = byRate.entrySet().stream()
                    .map(e -> "₹%s (%s)".formatted(e.getKey().stripTrailingZeros().toPlainString(),
                            rowList(e.getValue())))
                    .collect(Collectors.joining(", "));
            return new Saved(ERROR, "%s has different rates in this sheet: %s. Keep one rate per district."
                    .formatted(destination.name(), rates));
        }
        // Blank ODA cells say nothing; two different filled ones cannot both be saved.
        List<Boolean> applicable = distinct(group, Entry::odaApplicable);
        List<BigDecimal> charges = distinct(group, Entry::odaCharge);
        if (applicable.size() > 1 || charges.size() > 1) {
            return new Saved(ERROR, "%s has different ODA settings in this sheet (%s). Keep one per district."
                    .formatted(destination.name(), rowList(group)));
        }

        boolean inactive = target.isInactive(destination.districtId());
        String note = inactive ? "updated (inactive)" : null;
        if (dryRun) {
            return new Saved(OK, note);
        }
        Change change = new Change(destination.districtId(), group.get(0).rate(),
                applicable.isEmpty() ? null : applicable.get(0), charges.isEmpty() ? null : charges.get(0));
        try {
            boolean created = upsertRetryingOnce(target, change);
            return new Saved(created ? CREATED : UPDATED, note);
        } catch (BusinessRuleException e) {
            return new Saved(ERROR, e.getMessage());
        } catch (PessimisticLockingFailureException e) {
            // The exception's own text is raw SQL; keep it in the log, not on the screen.
            log.warn("Box rate for district {} not saved after a retry", destination.districtId(), e);
            return new Saved(ERROR, "Could not save %s because it was being changed at the same time. "
                    .formatted(destination.name()) + "Upload the sheet again.");
        }
    }

    /** A deadlock rolls back only this district's transaction, so it is safe to run it again. */
    private static boolean upsertRetryingOnce(Target target, Change change) {
        try {
            return target.upsert(change);
        } catch (PessimisticLockingFailureException e) {
            log.warn("Retrying box rate for district {} after a lock failure: {}", change.districtId(),
                    e.getMessage());
            return target.upsert(change);
        }
    }

    private static <T> List<T> distinct(List<Entry> group, Function<Entry, T> field) {
        return group.stream().map(field).filter(Objects::nonNull).distinct().toList();
    }

    private static String rowList(List<Entry> entries) {
        return rowNumbers(entries.stream().map(Entry::rowNumber).toList());
    }

    private static String rowNumbers(List<Integer> rows) {
        return (rows.size() == 1 ? "row " : "rows ")
                + rows.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    private static String blankToNull(String text) {
        return text.isBlank() ? null : text;
    }

    private record Destination(UUID districtId, String code, String name, boolean active) {
    }

    private record Entry(int rowNumber, String pincode, Destination destination, BigDecimal rate,
                         Boolean odaApplicable, BigDecimal odaCharge) {
    }

    private record Saved(String status, String message) {
    }
}
