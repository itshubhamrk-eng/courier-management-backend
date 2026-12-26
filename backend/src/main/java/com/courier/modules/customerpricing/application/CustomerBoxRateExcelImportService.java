package com.courier.modules.customerpricing.application;

import com.courier.modules.customerpricing.application.CustomerBoxRateService.SaveCommand;
import com.courier.modules.customerpricing.application.CustomerBoxRateService.UpsertOutcome;
import com.courier.modules.customerpricing.domain.CustomerBoxRate;
import com.courier.modules.customerpricing.domain.CustomerBoxRateRepository;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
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

import static com.courier.modules.districtfreight.application.FreightSheetParsing.cellText;
import static com.courier.modules.districtfreight.application.FreightSheetParsing.normaliseHeader;
import static com.courier.modules.districtfreight.application.FreightSheetParsing.tryParseDecimal;

/**
 * Sets up a per-box customer's rates from one chosen From district, from a spreadsheet with a Rate Per
 * Box column and a Pin Code or District column (the To district). Rows are grouped by To district: one
 * rate per district is saved (created, or updated if on file for that From district), a district with
 * differing rows is refused as a whole, and nothing is ever deleted.
 *
 * <p>Neither method runs in a transaction, so each district's {@link CustomerBoxRateService#upsert}
 * commits or rolls back on its own.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerBoxRateExcelImportService {

    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "') "
            + "or hasAuthority('CUSTOMER_RATE_CREATE') or hasAuthority('CUSTOMER_RATE_UPDATE')";

    private static final String OK = "OK";
    private static final String CREATED = "CREATED";
    private static final String UPDATED = "UPDATED";
    private static final String ERROR = "ERROR";

    private static final List<String> TEMPLATE_HEADERS =
            List.of("District", "Pin Code", "Rate Per Box", "ODA Applicable", "ODA Charge");

    private static final String ZERO_RATE = "Rate per box must be greater than zero.";
    private static final String NOT_A_NUMBER = "Rate Per Box must be a number.";

    /** @param status OK (preview), CREATED, UPDATED or ERROR */
    public record RowResult(int rowNumber, String pincode, String districtName, BigDecimal ratePerBox,
                            String status, String message) {
    }

    public record ImportResult(int totalRows, int okDistricts, int failedRows, List<RowResult> rows) {
    }

    private final CustomerBoxRateService rateService;
    private final CustomerBoxRateRepository repository;
    private final PincodeCoverageLookupPort pincodeLookup;
    private final DistrictLookupPort districtLookup;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(WRITE)
    public ImportResult preview(UUID customerId, UUID fromDistrictId, MultipartFile file) {
        return run(customerId, fromDistrictId, file, true);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(WRITE)
    public ImportResult importRates(UUID customerId, UUID fromDistrictId, MultipartFile file) {
        return run(customerId, fromDistrictId, file, false);
    }

    public byte[] template() {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Box Rates");
            Row header = sheet.createRow(0);
            for (int i = 0; i < TEMPLATE_HEADERS.size(); i++) {
                header.createCell(i).setCellValue(TEMPLATE_HEADERS.get(i));
                sheet.setColumnWidth(i, 18 * 256);
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // -------------------------------------------------------------------- pipeline

    private ImportResult run(UUID customerId, UUID fromDistrictId, MultipartFile file, boolean dryRun) {
        UUID companyId = CompanyContext.requireCompanyId();
        rateService.requireBoxRateCustomer(customerId);
        requireFromDistrict(fromDistrictId);
        List<SheetRow> sheetRows = parse(file);

        List<RowResult> results = new ArrayList<>();
        Map<UUID, List<Entry>> byDistrict = new LinkedHashMap<>();
        Map<String, Destination> destinations = new HashMap<>();
        // Rows with a known district but unreadable values: that district is not saved at all.
        Map<UUID, List<Integer>> badRows = new HashMap<>();
        for (SheetRow row : sheetRows) {
            Destination destination = null;
            try {
                destination = destination(row, destinations);
                Entry entry = entry(row, destination);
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
            Saved saved = bad == null ? save(companyId, customerId, fromDistrictId, group, dryRun)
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

        log.info("Customer box rate Excel import ({}) for customer {} from district {} in company {}: {} row(s), "
                        + "{} district(s) ok, {} row(s) failed",
                dryRun ? "preview" : "commit", customerId, fromDistrictId, companyId, sheetRows.size(), okDistricts,
                failed);
        return new ImportResult(sheetRows.size(), okDistricts, failed, results);
    }

    /** Checked before the file is read, so a bad From district never yields row results. */
    private void requireFromDistrict(UUID fromDistrictId) {
        if (fromDistrictId == null) {
            throw new BusinessRuleException("A From district is required.");
        }
        DistrictLookupPort.DistrictRef from = districtLookup.findDistrict(fromDistrictId)
                .orElseThrow(() -> new BusinessRuleException("From district is not on file."));
        if (!from.active()) {
            throw new BusinessRuleException(
                    "District %s is inactive and cannot be used as a From district.".formatted(from.code()));
        }
    }

    /** The district column wins over the pin code. Looked up once per distinct value in the file. */
    private Destination destination(SheetRow row, Map<String, Destination> cache) {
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
    private static Entry entry(SheetRow row, Destination destination) {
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
        // The entity rounds to the stored scale and checks the limits.
        CustomerBoxRate probe = CustomerBoxRate.builder().ratePerBox(rate).build();
        if (odaCharge != null) {
            probe.setOdaCharge(odaCharge);
        }
        probe.applyInvariants();
        return new Entry(row.rowNumber(), row.pincode(), destination, probe.getRatePerBox(), odaApplicable,
                odaCharge == null ? null : probe.getOdaCharge());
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
    private Saved save(UUID companyId, UUID customerId, UUID fromDistrictId, List<Entry> group, boolean dryRun) {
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

        boolean inactive = repository
                .findByCustomerAndDistricts(companyId, customerId, fromDistrictId, destination.districtId())
                .map(r -> !r.isActive())
                .orElse(false);
        String note = inactive ? "updated (inactive)" : null;
        if (dryRun) {
            return new Saved(OK, note);
        }
        SaveCommand command = new SaveCommand(customerId, fromDistrictId, destination.districtId(),
                group.get(0).rate(), applicable.isEmpty() ? null : applicable.get(0),
                charges.isEmpty() ? null : charges.get(0), null);
        try {
            UpsertOutcome outcome = upsertRetryingOnce(command);
            return new Saved(outcome == UpsertOutcome.CREATED ? CREATED : UPDATED, note);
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
    private UpsertOutcome upsertRetryingOnce(SaveCommand command) {
        try {
            return rateService.upsert(command);
        } catch (PessimisticLockingFailureException e) {
            log.warn("Retrying box rate for district {} after a lock failure: {}", command.districtId(),
                    e.getMessage());
            return rateService.upsert(command);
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

    // --------------------------------------------------------------------- parsing

    private record SheetRow(int rowNumber, String district, String pincode, String rate, String odaApplicable,
                            String odaCharge) {
    }

    private record Destination(UUID districtId, String code, String name, boolean active) {
    }

    private record Entry(int rowNumber, String pincode, Destination destination, BigDecimal rate,
                         Boolean odaApplicable, BigDecimal odaCharge) {
    }

    private record Saved(String status, String message) {
    }

    private List<SheetRow> parse(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessRuleException("Choose an Excel file to import.");
        }
        DataFormatter formatter = new DataFormatter();
        try (InputStream in = file.getInputStream(); Workbook workbook = WorkbookFactory.create(in)) {
            Sheet sheet = workbook.getSheetAt(0);
            Map<String, Integer> columns = readHeader(sheet, formatter);

            List<SheetRow> rows = new ArrayList<>();
            for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row excelRow = sheet.getRow(r);
                if (excelRow == null) {
                    continue;
                }
                Function<String, String> value = column -> columns.containsKey(column)
                        ? valueOf(excelRow.getCell(columns.get(column)), formatter) : "";
                SheetRow row = new SheetRow(r + 1, value.apply("district"),
                        value.apply("pincode").replaceFirst("\\.0+$", ""), value.apply("rate"),
                        value.apply("odaApplicable"), value.apply("odaCharge"));
                if (!(row.district() + row.pincode() + row.rate() + row.odaApplicable() + row.odaCharge())
                        .isBlank()) {
                    rows.add(row);
                }
            }
            if (rows.isEmpty()) {
                throw new BusinessRuleException(
                        "No data rows found. Check the sheet has a header row and at least one rate row.");
            }
            return rows;
        } catch (IOException | IllegalArgumentException e) {
            throw new BusinessRuleException("Could not read the Excel file: " + e.getMessage());
        }
    }

    /** Column index by purpose, from the first row. Other columns are ignored. */
    private static Map<String, Integer> readHeader(Sheet sheet, DataFormatter formatter) {
        Map<String, Integer> columns = new HashMap<>();
        Row header = sheet.getRow(sheet.getFirstRowNum());
        if (header != null) {
            for (Cell cell : header) {
                String purpose = switch (normaliseHeader(cellText(cell, formatter))) {
                    case "DISTRICT" -> "district";
                    case "PINCODE", "PIN" -> "pincode";
                    case "RATEPERBOX" -> "rate";
                    case "ODAAPPLICABLE" -> "odaApplicable";
                    case "ODACHARGE" -> "odaCharge";
                    default -> null;
                };
                if (purpose != null) {
                    columns.putIfAbsent(purpose, cell.getColumnIndex());
                }
            }
        }
        if (!columns.containsKey("rate") || !(columns.containsKey("pincode") || columns.containsKey("district"))) {
            throw new BusinessRuleException(
                    "The sheet needs a Rate Per Box column and a Pin Code or District column.");
        }
        return columns;
    }

    /** A numeric cell gives its number, whatever its display format; anything else gives its text. */
    private static String valueOf(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        if (type == CellType.NUMERIC) {
            return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
        }
        if (cell.getCellType() == CellType.FORMULA) {
            return type == CellType.STRING ? cell.getStringCellValue().trim() : "";
        }
        return cellText(cell, formatter).replace('\u00a0', ' ').trim();
    }
}
