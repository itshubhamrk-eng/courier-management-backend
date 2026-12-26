package com.courier.modules.districtfreight.application;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Cell and header reading shared by the rate Excel imports. */
public final class FreightSheetParsing {

    /** The six slabs, as the (low, high) KG pair a header cell must contain — in either
     *  order, since real sheets are not consistent about it (e.g. "51 KG TO  KG 100"
     *  instead of "51 KG TO 100 KG"). Matched by extracting every number in the header
     *  text, not by comparing the text itself, because word order, spacing and even which
     *  side the unit sits on vary sheet to sheet. */
    private static final Map<List<Integer>, String> SLAB_BOUNDARIES = Map.of(
            List.of(1, 15), "rate1To15",
            List.of(16, 50), "rate16To50",
            List.of(51, 100), "rate51To100",
            List.of(101, 1000), "rate101To1000",
            List.of(1001, 1500), "rate1001To1500",
            List.of(1501, 2000), "rate1501To2000");

    private static final Pattern NUMBER = Pattern.compile("\\d+");

    private FreightSheetParsing() {
    }

    /** The rate column a header names by its pair of numbers, or {@code null}. */
    static String slabColumn(String header) {
        List<Integer> numbers = extractNumbers(header);
        if (numbers.size() == 2) {
            int lo = Math.min(numbers.get(0), numbers.get(1));
            int hi = Math.max(numbers.get(0), numbers.get(1));
            return SLAB_BOUNDARIES.get(List.of(lo, hi));
        }
        return null;
    }

    public static String cellText(Cell cell, DataFormatter formatter) {
        return cell == null ? "" : formatter.formatCellValue(cell).trim();
    }

    /** {@code null} for blank, non-numeric or negative text. */
    public static BigDecimal tryParseDecimal(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            String cleaned = text.replace(",", "").replace("₹", "").trim();
            BigDecimal value = new BigDecimal(cleaned);
            return value.signum() < 0 ? null : value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Upper case, letters and digits only, so case, spacing and punctuation do not matter. */
    public static String normaliseHeader(String raw) {
        return raw == null ? "" : raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static List<Integer> extractNumbers(String raw) {
        if (raw == null) {
            return List.of();
        }
        List<Integer> numbers = new ArrayList<>();
        Matcher matcher = NUMBER.matcher(raw);
        while (matcher.find()) {
            numbers.add(Integer.parseInt(matcher.group()));
        }
        return numbers;
    }
}
