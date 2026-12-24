package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.api.dto.ImportRowResult;
import com.courier.modules.districtfreight.api.dto.ImportSummaryResponse;
import com.courier.modules.districtfreight.api.dto.SaveDistrictToDistrictFreightRequest;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreight;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreightRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ApiException;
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

import static com.courier.modules.districtfreight.application.FreightSheetParsing.cellText;
import static com.courier.modules.districtfreight.application.FreightSheetParsing.tryParseDecimal;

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

/**
 * Bulk District to District Freight setup from a spreadsheet, following
 * {@link DistrictLevelFreightExcelImportService}. The first column is the From District and the
 * second the To District (or State); the six rate columns and the optional ODA column are found
 * by their headers.
 *
 * <p>A blank spacer or note row is ignored; a row with From and To but a blank, non-numeric or
 * negative slab rate is a row error. An existing pair is updated in place; a pair repeated within the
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

    private static final List<String> RATE_COLUMNS = List.of(
            "rate1To15", "rate16To50", "rate51To100", "rate101To1000", "rate1001To1500", "rate1501To2000");

    /** In {@link #RATE_COLUMNS} order. */
    private static final List<String> SLAB_LABELS = List.of(
            "1-15 KG", "16-50 KG", "51-100 KG", "101-1000 KG", "1001-1500 KG", "1501-2000 KG");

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
                requireRates(row);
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
            } catch (ApiException e) {
                results.add(new ImportRowResult(
                        row.rowNumber, row.fromLabel, row.toLabel, stateCell, "ERROR", e.getMessage()));
                failed++;
            }
        }

        log.info("District to District Freight Excel import ({}) in company {}: {} row(s), {} ok, {} failed",
                dryRun ? "preview" : "commit", companyId, parsed.size(), succeeded, failed);
        return new ImportSummaryResponse(dryRun, parsed.size(), succeeded, failed, results);
    }

    private static void requireRates(ParsedRow row) {
        List<BigDecimal> rates = row.rates();
        for (int i = 0; i < rates.size(); i++) {
            if (rates.get(i) == null) {
                throw new BusinessRuleException(
                        "Rate for " + SLAB_LABELS.get(i) + " is missing or not a valid number.");
            }
        }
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
                        fromDistrictId, toDistrictId, toStateId, row.rate(0), row.rate(1), row.rate(2),
                        row.rate(3), row.rate(4), row.rate(5),
                        true, row.odaCharge, null, null));
            }
            return dryRun ? "WOULD_CREATE" : "CREATED";
        }
        if (!dryRun) {
            service.update(existing.getId(), new SaveDistrictToDistrictFreightRequest(
                    fromDistrictId, toDistrictId, toStateId, row.rate(0), row.rate(1), row.rate(2),
                    row.rate(3), row.rate(4), row.rate(5),
                    existing.isOdaApplicable(), row.odaCharge == null ? existing.getOdaCharge() : row.odaCharge,
                    existing.getStatus(), existing.getVersion()));
        }
        return dryRun ? "WOULD_UPDATE" : "UPDATED";
    }

    // --------------------------------------------------------------------- parsing

    /** {@code rates} holds the six slabs in order; a blank or invalid cell is {@code null}. */
    private record ParsedRow(int rowNumber, String fromLabel, String toLabel, List<BigDecimal> rates,
                             BigDecimal odaCharge) {
        BigDecimal rate(int slab) {
            return rates.get(slab);
        }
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
                String toLabel = cellText(excelRow.getCell(1), formatter);
                if (rates.contains(null) && (toLabel.isBlank() || isNoteRow(fromLabel, rates))) {
                    continue;
                }
                rows.add(new ParsedRow(r + 1, fromLabel, toLabel, rates,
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

    /** A note or repeated header: not one usable rate, and column A names no district. */
    private boolean isNoteRow(String fromLabel, List<BigDecimal> rates) {
        if (!rates.stream().allMatch(java.util.Objects::isNull)) {
            return false;
        }
        try {
            return districtLookup.findDistrictByName(fromLabel).isEmpty();
        } catch (BusinessRuleException ambiguous) {
            return false; // it does name a district; the row loop reports it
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
        return FreightSheetParsing.slabColumn(raw);
    }
}
