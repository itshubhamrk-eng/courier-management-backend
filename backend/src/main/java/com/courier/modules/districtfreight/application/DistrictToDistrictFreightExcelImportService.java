package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.api.dto.ImportRowResult;
import com.courier.modules.districtfreight.api.dto.ImportSummaryResponse;
import com.courier.modules.districtfreight.api.dto.SaveDistrictToDistrictFreightRequest;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreight;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreightRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bulk District to District Freight setup from a spreadsheet, following
 * {@link DistrictLevelFreightExcelImportService}. The first column is the From District and the
 * second the To District (or State); the six rate columns and the optional ODA column are found
 * by their headers.
 *
 * <p>A row counts as data only with a From District and six numeric rates; anything else (blank
 * spacer, ODA note) is ignored. An existing pair is updated in place; a pair repeated within the
 * file is an error on the repeat. Each row commits in its own transaction.
 *
 * <p>In the result rows {@code fromStation} carries the From District, {@code district} the To
 * cell, and {@code state} the To cell again when it resolved to a State.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DistrictToDistrictFreightExcelImportService {

    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    /** The six slabs, as the (low, high) KG pair a header cell must contain, in either order. */
    private static final Map<List<Integer>, String> SLAB_BOUNDARIES = Map.of(
            List.of(1, 15), "rate1To15",
            List.of(16, 50), "rate16To50",
            List.of(51, 100), "rate51To100",
            List.of(101, 1000), "rate101To1000",
            List.of(1001, 1500), "rate1001To1500",
            List.of(1501, 2000), "rate1501To2000");

    private static final Pattern NUMBER = Pattern.compile("\\d+");

    private static final List<String> RATE_COLUMNS = List.of(
            "rate1To15", "rate16To50", "rate51To100", "rate101To1000", "rate1001To1500", "rate1501To2000");

    private final DistrictToDistrictFreightRepository repository;
    private final DistrictToDistrictFreightService service;
    private final DistrictLookupPort districtLookup;

    @Transactional(readOnly = true)
    @PreAuthorize(WRITE)
    public ImportSummaryResponse preview(MultipartFile file) {
        return run(file, true);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(WRITE)
    public ImportSummaryResponse commit(MultipartFile file) {
        return run(file, false);
    }

    // -------------------------------------------------------------------- pipeline

    private ImportSummaryResponse run(MultipartFile file, boolean dryRun) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<ParsedRow> parsed = parse(file);

        List<ImportRowResult> results = new ArrayList<>();
        Set<String> seenInFile = new HashSet<>();
        int succeeded = 0;
        int failed = 0;

        for (ParsedRow row : parsed) {
            String stateCell = null;
            try {
                DistrictLookupPort.DistrictRef from = districtLookup.findDistrictByName(row.fromLabel)
                        .orElseThrow(() -> new BusinessRuleException(
                                "No district matches \"" + row.fromLabel + "\"."));
                requireActive(from.active(), "District", from.name());
                if (row.toLabel.isBlank()) {
                    throw new BusinessRuleException("Fill the To District (or State) on each row.");
                }

                UUID toDistrictId = null;
                UUID toStateId = null;
                String toName;
                var district = districtLookup.findDistrictByName(row.toLabel);
                if (district.isPresent()) {
                    requireActive(district.get().active(), "District", district.get().name());
                    toDistrictId = district.get().districtId();
                    toName = district.get().name();
                } else {
                    DistrictLookupPort.StateRef state = districtLookup.findStateByName(row.toLabel)
                            .orElseThrow(() -> new BusinessRuleException(
                                    "No district or state matches \"" + row.toLabel + "\"."));
                    stateCell = row.toLabel;
                    requireActive(state.active(), "State", state.name());
                    toStateId = state.stateId();
                    toName = state.name();
                }

                String pairKey = from.districtId()
                        + (toStateId != null ? "|S:" + toStateId : "|D:" + toDistrictId);
                if (!seenInFile.add(pairKey)) {
                    throw new BusinessRuleException(
                            "Duplicate From + To in this file: " + from.name() + " + " + toName + ".");
                }

                var existing = toStateId != null
                        ? repository.findByCompanyIdAndFromDistrictIdAndToStateId(
                                companyId, from.districtId(), toStateId)
                        : repository.findByCompanyIdAndFromDistrictIdAndToDistrictId(
                                companyId, from.districtId(), toDistrictId);
                if (existing.isEmpty()) {
                    // The finders do not see deleted rows, the unique keys do.
                    boolean taken = toStateId != null
                            ? repository.isStatePairTaken(companyId, from.districtId(), toStateId, null)
                            : repository.isDistrictPairTaken(companyId, from.districtId(), toDistrictId, null);
                    if (taken) {
                        throw new BusinessRuleException("A District to District Freight rate from "
                                + from.name() + " to " + toName + " already exists (deleted).");
                    }
                }

                String outcome = applyRow(row, from.districtId(), toDistrictId, toStateId,
                        existing.orElse(null), dryRun);
                results.add(new ImportRowResult(
                        row.rowNumber, row.fromLabel, row.toLabel, stateCell, outcome, null));
                succeeded++;
            } catch (BusinessRuleException e) {
                results.add(new ImportRowResult(
                        row.rowNumber, row.fromLabel, row.toLabel, stateCell, "ERROR", e.getMessage()));
                failed++;
            }
        }

        log.info("District to District Freight Excel import ({}) in company {}: {} row(s), {} ok, {} failed",
                dryRun ? "preview" : "commit", companyId, parsed.size(), succeeded, failed);
        return new ImportSummaryResponse(dryRun, parsed.size(), succeeded, failed, results);
    }

    private static void requireActive(boolean active, String kind, String name) {
        if (!active) {
            throw new BusinessRuleException(kind + " \"" + name + "\" is inactive.");
        }
    }

    private String applyRow(ParsedRow row, UUID fromDistrictId, UUID toDistrictId, UUID toStateId,
                            DistrictToDistrictFreight existing, boolean dryRun) {
        if (existing == null) {
            if (!dryRun) {
                service.create(new SaveDistrictToDistrictFreightRequest(
                        fromDistrictId, toDistrictId, toStateId, row.rate1To15, row.rate16To50, row.rate51To100,
                        row.rate101To1000, row.rate1001To1500, row.rate1501To2000,
                        true, row.odaCharge, null));
            }
            return dryRun ? "WOULD_CREATE" : "CREATED";
        }
        if (!dryRun) {
            service.update(existing.getId(), new SaveDistrictToDistrictFreightRequest(
                    fromDistrictId, toDistrictId, toStateId, row.rate1To15, row.rate16To50, row.rate51To100,
                    row.rate101To1000, row.rate1001To1500, row.rate1501To2000,
                    existing.isOdaApplicable(), row.odaCharge == null ? existing.getOdaCharge() : row.odaCharge,
                    existing.getStatus()));
        }
        return dryRun ? "WOULD_UPDATE" : "UPDATED";
    }

    // --------------------------------------------------------------------- parsing

    private record ParsedRow(
            int rowNumber, String fromLabel, String toLabel,
            BigDecimal rate1To15, BigDecimal rate16To50, BigDecimal rate51To100,
            BigDecimal rate101To1000, BigDecimal rate1001To1500, BigDecimal rate1501To2000,
            BigDecimal odaCharge) {
    }

    private List<ParsedRow> parse(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessRuleException("Choose an Excel file to import.");
        }
        DataFormatter formatter = new DataFormatter();
        try (InputStream in = file.getInputStream(); Workbook workbook = WorkbookFactory.create(in)) {
            Sheet sheet = workbook.getSheetAt(0);
            Map<Integer, String> columns = readHeader(sheet, formatter);

            List<ParsedRow> rows = new ArrayList<>();
            for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row excelRow = sheet.getRow(r);
                if (excelRow == null) {
                    continue;
                }
                String fromLabel = cellText(excelRow.getCell(0), formatter);
                if (fromLabel.isBlank()) {
                    continue; // blank spacer row or a note row
                }
                Map<String, String> cells = new LinkedHashMap<>();
                columns.forEach((colIndex, purpose) -> cells.put(purpose, cellText(excelRow.getCell(colIndex), formatter)));

                List<BigDecimal> rates = RATE_COLUMNS.stream().map(c -> tryParseDecimal(cells.get(c))).toList();
                if (rates.contains(null)) {
                    continue; // the ODA note row
                }
                rows.add(new ParsedRow(r + 1, fromLabel, cellText(excelRow.getCell(1), formatter),
                        rates.get(0), rates.get(1), rates.get(2), rates.get(3), rates.get(4), rates.get(5),
                        tryParseDecimal(cells.get("odaCharge"))));
            }
            if (rows.isEmpty()) {
                throw new BusinessRuleException(
                        "No data rows found. Check the sheet has a header row and at least one rate row.");
            }
            return rows;
        } catch (IOException e) {
            throw new BusinessRuleException("Could not read the Excel file: " + e.getMessage());
        }
    }

    /** Rate and ODA columns by header; the first two columns are From and To by position. */
    private Map<Integer, String> readHeader(Sheet sheet, DataFormatter formatter) {
        Row header = sheet.getRow(sheet.getFirstRowNum());
        if (header == null) {
            throw new BusinessRuleException("The sheet has no header row.");
        }
        Map<Integer, String> columns = new LinkedHashMap<>();
        for (Cell cell : header) {
            String purpose = cell.getColumnIndex() < 2 ? null : classifyHeader(cellText(cell, formatter));
            if (purpose != null) {
                columns.put(cell.getColumnIndex(), purpose);
            }
        }
        Set<String> found = new HashSet<>(columns.values());
        List<String> missing = RATE_COLUMNS.stream().filter(c -> !found.contains(c)).toList();
        if (!missing.isEmpty()) {
            throw new BusinessRuleException(
                    "The sheet is missing expected column(s): " + String.join(", ", missing)
                            + ". Expected From District, To District, and the six weight-slab rate columns.");
        }
        return columns;
    }

    private static String classifyHeader(String raw) {
        if (raw.toUpperCase().contains("ODA")) {
            return "odaCharge";
        }
        List<Integer> numbers = extractNumbers(raw);
        if (numbers.size() == 2) {
            int lo = Math.min(numbers.get(0), numbers.get(1));
            int hi = Math.max(numbers.get(0), numbers.get(1));
            return SLAB_BOUNDARIES.get(List.of(lo, hi));
        }
        return null;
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

    private static String cellText(Cell cell, DataFormatter formatter) {
        return cell == null ? "" : formatter.formatCellValue(cell).trim();
    }

    private static BigDecimal tryParseDecimal(String text) {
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
}
