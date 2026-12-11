package com.courier.modules.customer.application;

import com.courier.modules.customer.api.dto.CustomerImportRowResult;
import com.courier.modules.customer.api.dto.CustomerImportSummaryResponse;
import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Bulk TBB (business) customers from one Excel sheet that carries everything — no form to fill
 * in first: each row is one complete customer (company, contact, mobile, GSTIN, payment mode,
 * billing cycle, billing address). The layout is the one {@link #template()} hands out; columns
 * are found by header text, so their order may change and the "*" marks may be dropped.
 *
 * <p>Same shape as the location import ({@link CustomerExcelImportService}): Preview writes
 * nothing; Import creates each row on its own (one bad row never blocks the rest); a Customer
 * Code already on file is skipped, so re-running a corrected sheet only adds what is missing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerBulkExcelImportService {

    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final Pattern GSTIN = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final Pattern PAN = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_ -]{1,48}[A-Za-z0-9]$");
    private static final Pattern PINCODE = Pattern.compile("^[0-9]{6}$");
    private static final int MAX_ROWS = 2000;
    static final String SHEET = "Customers";

    /** Template columns in order: header text, field key, required, note for the Instructions sheet. */
    record Column(String header, String key, boolean required, String note) {
    }

    static final List<Column> COLUMNS = List.of(
            new Column("Customer Code", "code", false, "Optional. Letters, digits, - or _ (3-50). Blank = generated. A code already on file is skipped."),
            new Column("Company Name", "company", true, "Firm name shown on bookings and bills."),
            new Column("Contact Person", "contact", true, "Person to speak to, e.g. Ramesh Kadam."),
            new Column("Mobile", "mobile", true, "10-digit mobile. +91 or a leading 0 is dropped."),
            new Column("Alternate Mobile", "altMobile", false, "10-digit mobile."),
            new Column("Email", "email", false, "e.g. accounts@firm.com"),
            new Column("GSTIN", "gstin", true, "15 characters, e.g. 27ABCDE1234F1Z5."),
            new Column("PAN", "pan", false, "10 characters, e.g. ABCDE1234F."),
            new Column("Payment Mode", "paymentMode", false, "CREDIT (TBB, billed later), PAID or TOPAY. Blank = CREDIT."),
            new Column("Billing Cycle", "billing", false, "MONTHLY, FIFTEEN_DAYS or WEEKLY. Blank = MONTHLY."),
            new Column("Address", "address", true, "Billing address line 1."),
            new Column("Address Line 2", "address2", false, "Area, landmark."),
            new Column("City", "city", true, ""),
            new Column("State", "state", true, ""),
            new Column("Pin Code", "pincode", true, "6 digits."),
            new Column("CFT", "cft", false, "Kg per cubic foot for volumetric weight, e.g. 6. Blank = standard volumetric."));

    private final CustomerService customerService;
    private final CustomerRepository repository;

    // -------------------------------------------------------------------- template

    /** The blank sheet to fill in: headers (required ones marked *), drop-downs for payment mode
     *  and billing cycle, and an Instructions sheet with one example row. */
    @PreAuthorize(WRITE)
    public byte[] template() {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            CellStyle text = wb.createCellStyle();
            text.setDataFormat(wb.createDataFormat().getFormat("@"));

            Sheet sheet = wb.createSheet(SHEET);
            Row h = sheet.createRow(0);
            for (int i = 0; i < COLUMNS.size(); i++) {
                Column c = COLUMNS.get(i);
                Cell cell = h.createCell(i);
                cell.setCellValue(c.header() + (c.required() ? " *" : ""));
                cell.setCellStyle(head);
                sheet.setColumnWidth(i, Math.max(14, c.header().length() + 6) * 256);
                // Text, so mobiles, pin codes and codes keep their leading zeros.
                sheet.setDefaultColumnStyle(i, text);
            }
            sheet.setColumnWidth(index("company"), 32 * 256);
            sheet.setColumnWidth(index("address"), 40 * 256);
            sheet.createFreezePane(0, 1);
            DataValidationHelper dv = sheet.getDataValidationHelper();
            sheet.addValidationData(dv.createValidation(
                    dv.createExplicitListConstraint(new String[]{"CREDIT", "PAID", "TOPAY"}),
                    new CellRangeAddressList(1, MAX_ROWS, index("paymentMode"), index("paymentMode"))));
            sheet.addValidationData(dv.createValidation(
                    dv.createExplicitListConstraint(new String[]{"MONTHLY", "FIFTEEN_DAYS", "WEEKLY"}),
                    new CellRangeAddressList(1, MAX_ROWS, index("billing"), index("billing"))));

            Sheet help = wb.createSheet("Instructions");
            String[] lines = {
                    "Fill one row per TBB customer on the 'Customers' sheet, then upload this file in "
                            + "Customers > Import > Full customer sheet. Columns marked * are required.",
                    "Preview first: it shows each row as Will create / Skipped / Error and writes nothing.",
                    "Do not type anything below the data on the Customers sheet; empty rows are ignored.",
                    ""};
            int r = 0;
            for (String line : lines) {
                help.createRow(r++).createCell(0).setCellValue(line);
            }
            Row hh = help.createRow(r++);
            String[] heads = {"Column", "Required", "What to enter", "Example"};
            for (int i = 0; i < heads.length; i++) {
                Cell cell = hh.createCell(i);
                cell.setCellValue(heads[i]);
                cell.setCellStyle(head);
            }
            Map<String, String> example = Map.ofEntries(
                    Map.entry("code", "SHREE-PUNE"), Map.entry("company", "Shree Traders Pvt. Ltd."),
                    Map.entry("contact", "Ramesh Kadam"), Map.entry("mobile", "9876543210"),
                    Map.entry("altMobile", "9822012345"), Map.entry("email", "accounts@shreetraders.in"),
                    Map.entry("gstin", "27ABCDE1234F1Z5"), Map.entry("pan", "ABCDE1234F"),
                    Map.entry("paymentMode", "CREDIT"), Map.entry("billing", "MONTHLY"),
                    Map.entry("address", "Shop 12, Market Yard"), Map.entry("address2", "Gultekdi"),
                    Map.entry("city", "Pune"), Map.entry("state", "Maharashtra"), Map.entry("pincode", "411037"));
            for (Column c : COLUMNS) {
                Row row = help.createRow(r++);
                row.createCell(0).setCellValue(c.header());
                row.createCell(1).setCellValue(c.required() ? "Yes" : "No");
                row.createCell(2).setCellValue(c.note());
                row.createCell(3).setCellValue(example.getOrDefault(c.key(), ""));
            }
            help.setColumnWidth(0, 20 * 256);
            help.setColumnWidth(1, 10 * 256);
            help.setColumnWidth(2, 80 * 256);
            help.setColumnWidth(3, 28 * 256);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not build the customer import template", e);
        }
    }

    private static int index(String key) {
        for (int i = 0; i < COLUMNS.size(); i++) {
            if (COLUMNS.get(i).key().equals(key)) {
                return i;
            }
        }
        throw new IllegalArgumentException(key);
    }

    // -------------------------------------------------------------------- import

    @Transactional(readOnly = true)
    @PreAuthorize(WRITE)
    public CustomerImportSummaryResponse preview(MultipartFile file) {
        return run(file, true);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(WRITE)
    public CustomerImportSummaryResponse commit(MultipartFile file) {
        return run(file, false);
    }

    private CustomerImportSummaryResponse run(MultipartFile file, boolean dryRun) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<Entry> entries = parse(file);
        List<CustomerImportRowResult> results = new ArrayList<>();
        int succeeded = 0;
        int skipped = 0;
        int failed = 0;
        for (Entry e : entries) {
            String outcome;
            String message = null;
            try {
                String problem = e.problem != null ? e.problem : validate(e);
                if (problem != null) {
                    throw new BusinessRuleException(problem);
                }
                if (!e.code.isEmpty() && repository.isCodeTaken(companyId, Customer.normaliseCode(e.code), null)) {
                    outcome = "SKIPPED";
                    message = "Customer " + e.code + " already exists";
                    skipped++;
                } else {
                    if (!dryRun) {
                        customerService.create(command(e));
                    }
                    outcome = dryRun ? "WOULD_CREATE" : "CREATED";
                    succeeded++;
                }
            } catch (RuntimeException ex) {
                outcome = "ERROR";
                message = ex.getMessage();
                failed++;
            }
            results.add(new CustomerImportRowResult(e.source, e.code, e.code.isEmpty() ? "(generated)" : e.code,
                    e.get("company"), e.get("city"), e.pincode(), outcome, message));
        }
        if (!dryRun) {
            log.info("Bulk customer import into company {}: {} created, {} skipped, {} failed",
                    companyId, succeeded, skipped, failed);
        }
        return new CustomerImportSummaryResponse(dryRun, entries.size(), succeeded, skipped, failed, results);
    }

    static String validate(Entry e) {
        for (Column c : COLUMNS) {
            if (c.required() && e.get(c.key()).isEmpty()) {
                return c.header() + " is blank";
            }
        }
        if (!e.code.isEmpty() && !CODE.matcher(e.code).matches()) {
            return "Customer Code '" + e.code + "' must be 3-50 letters, digits, space, - or _";
        }
        if (e.get("company").length() > 150) return "Company Name is longer than 150 characters";
        if (e.get("contact").length() > 150) return "Contact Person is longer than 150 characters";
        if (e.mobile().length() != 10) return "Mobile '" + e.get("mobile") + "' is not a 10-digit number";
        if (!e.get("altMobile").isEmpty() && e.altMobile().length() != 10) {
            return "Alternate Mobile '" + e.get("altMobile") + "' is not a 10-digit number";
        }
        if (!e.get("email").isEmpty() && !e.get("email").matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            return "Email '" + e.get("email") + "' is not valid";
        }
        if (!GSTIN.matcher(e.gstin()).matches()) return "GSTIN '" + e.get("gstin") + "' is not a valid 15-character GSTIN";
        if (!e.pan().isEmpty() && !PAN.matcher(e.pan()).matches()) return "PAN '" + e.get("pan") + "' is not a valid 10-character PAN";
        if (paymentMode(e.get("paymentMode")) == null) {
            return "Payment Mode '" + e.get("paymentMode") + "' must be CREDIT, PAID or TOPAY";
        }
        if (billing(e.get("billing")) == null) {
            return "Billing Cycle '" + e.get("billing") + "' must be MONTHLY, FIFTEEN_DAYS or WEEKLY";
        }
        if (!e.get("cft").isEmpty() && cft(e.get("cft")) == null) {
            return "CFT '" + e.get("cft") + "' must be a number above 0 and up to 100";
        }
        if (e.get("address").length() > 255) return "Address is longer than 255 characters";
        if (e.get("address2").length() > 255) return "Address Line 2 is longer than 255 characters";
        if (e.get("city").length() > 100) return "City is longer than 100 characters";
        if (e.get("state").length() > 100) return "State is longer than 100 characters";
        if (!PINCODE.matcher(e.pincode()).matches()) return "Pin Code '" + e.get("pincode") + "' is not 6 digits";
        return null;
    }

    private static CreateCustomerCommand command(Entry e) {
        String contact = e.get("contact");
        int space = contact.indexOf(' ');
        String first = space < 0 ? contact : contact.substring(0, space);
        String last = space < 0 ? "" : contact.substring(space + 1).trim();
        return new CreateCustomerCommand(
                e.code.isEmpty() ? null : e.code, CustomerType.BUSINESS, e.get("company"),
                cut(first, 100), null, cut(last, 100),
                e.mobile(), e.get("altMobile").isEmpty() ? null : e.altMobile(),
                e.get("email").isEmpty() ? null : e.get("email"),
                e.gstin(), e.pan().isEmpty() ? null : e.pan(),
                null, null, null,
                contact, paymentMode(e.get("paymentMode")), billing(e.get("billing")),
                e.get("address"), e.get("address2").isEmpty() ? null : e.get("address2"),
                e.get("city"), e.get("state"), e.pincode(),
                e.get("cft").isEmpty() ? null : cft(e.get("cft")));
    }

    /** A CFT cell as kg per cubic foot, or null when it is not a number in (0, 100]. */
    static java.math.BigDecimal cft(String raw) {
        try {
            java.math.BigDecimal v = new java.math.BigDecimal(raw.trim()).setScale(2, java.math.RoundingMode.HALF_UP);
            return v.signum() > 0 && v.compareTo(java.math.BigDecimal.valueOf(100)) <= 0 ? v : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** Blank = CREDIT (a TBB customer is billed later); a few everyday spellings accepted. */
    static CustomerPaymentMode paymentMode(String raw) {
        String v = raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
        return switch (v) {
            case "", "CREDIT", "TBB", "TOBEBILLED" -> CustomerPaymentMode.CREDIT;
            case "PAID", "CASH" -> CustomerPaymentMode.PAID;
            case "TOPAY" -> CustomerPaymentMode.TOPAY;
            default -> null;
        };
    }

    /** Blank = MONTHLY. */
    static BillingFrequency billing(String raw) {
        String v = raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return switch (v) {
            case "", "MONTHLY", "MONTH" -> BillingFrequency.MONTHLY;
            case "FIFTEENDAYS", "15DAYS", "FORTNIGHTLY", "15" -> BillingFrequency.FIFTEEN_DAYS;
            case "WEEKLY", "WEEK" -> BillingFrequency.WEEKLY;
            default -> null;
        };
    }

    // -------------------------------------------------------------------- parsing

    private List<Entry> parse(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessRuleException("Choose an Excel file (.xlsx) to import.");
        }
        DataFormatter fmt = new DataFormatter(Locale.ROOT);
        try (InputStream in = file.getInputStream(); Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheet(SHEET) != null ? wb.getSheet(SHEET) : wb.getSheetAt(0);
            Map<String, Integer> cols = null;
            int headerRow = -1;
            for (int r = sheet.getFirstRowNum(); r <= Math.min(sheet.getLastRowNum(), sheet.getFirstRowNum() + 5); r++) {
                Map<String, Integer> found = columns(sheet.getRow(r), fmt);
                if (found.containsKey("company") && found.containsKey("mobile") && found.containsKey("gstin")) {
                    cols = found;
                    headerRow = r;
                    break;
                }
            }
            if (cols == null) {
                throw new BusinessRuleException("The sheet has no header row with Company Name, Mobile and GSTIN. "
                        + "Download the template and fill that in.");
            }
            List<String> missing = new ArrayList<>();
            for (Column c : COLUMNS) {
                if (c.required() && !cols.containsKey(c.key())) {
                    missing.add(c.header());
                }
            }
            if (!missing.isEmpty()) {
                throw new BusinessRuleException("Missing column(s): " + String.join(", ", missing)
                        + ". Download the template and fill that in.");
            }
            List<Entry> entries = new ArrayList<>();
            Map<String, Integer> codes = new HashMap<>();
            for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                Map<String, String> values = new LinkedHashMap<>();
                boolean any = false;
                for (Map.Entry<String, Integer> col : cols.entrySet()) {
                    String v = cell(row, col.getValue(), fmt).replaceAll("\\s+", " ");
                    values.put(col.getKey(), v);
                    any |= !v.isEmpty();
                }
                if (!any) {
                    continue;
                }
                Entry e = new Entry(sheet.getSheetName() + " #" + (r + 1), values);
                if (!e.code.isEmpty()) {
                    Integer first = codes.putIfAbsent(e.code.toUpperCase(Locale.ROOT), r + 1);
                    if (first != null) {
                        e.problem = "Customer Code " + e.code + " is also on row " + first;
                    }
                }
                entries.add(e);
                if (entries.size() > MAX_ROWS) {
                    throw new BusinessRuleException("The file has more than " + MAX_ROWS + " customers; split it.");
                }
            }
            if (entries.isEmpty()) {
                throw new BusinessRuleException("The Customers sheet has no rows below the header.");
            }
            return entries;
        } catch (BusinessRuleException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new BusinessRuleException("Could not read the file as Excel (.xlsx): " + e.getMessage());
        }
    }

    /** Header text to field key. Text in brackets and the "*" mark are ignored. */
    static Map<String, Integer> columns(Row header, DataFormatter fmt) {
        Map<String, Integer> cols = new HashMap<>();
        if (header == null) {
            return cols;
        }
        for (Cell c : header) {
            String h = fmt.formatCellValue(c).toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)", "").replaceAll("[^a-z0-9]", "");
            String key = switch (h) {
                case "customercode", "code" -> "code";
                case "companyname", "customername", "firmname", "company", "name" -> "company";
                case "contactperson", "contactname", "contact" -> "contact";
                case "mobile", "mobileno", "mobilenumber", "phone" -> "mobile";
                case "alternatemobile", "alternatemobileno", "altmobile", "alternatephone" -> "altMobile";
                case "email", "emailid", "emailaddress" -> "email";
                case "gstin", "gst", "gstno", "gstnumber" -> "gstin";
                case "pan", "panno", "pannumber" -> "pan";
                case "paymentmode", "payment" -> "paymentMode";
                case "billingcycle", "billingfrequency", "billing" -> "billing";
                case "address", "addressline1", "address1", "billingaddress" -> "address";
                case "addressline2", "address2" -> "address2";
                case "city" -> "city";
                case "state" -> "state";
                case "pincode", "pin", "pinno" -> "pincode";
                default -> null;
            };
            if (key != null) {
                cols.putIfAbsent(key, c.getColumnIndex());
            }
        }
        return cols;
    }

    private static String cell(Row row, Integer col, DataFormatter fmt) {
        if (row == null || col == null) {
            return "";
        }
        Cell c = row.getCell(col);
        return c == null ? "" : fmt.formatCellValue(c).trim();
    }

    static final class Entry {
        final String source;
        final Map<String, String> values;
        final String code;
        String problem;

        Entry(String source, Map<String, String> values) {
            this.source = source;
            this.values = values;
            this.code = get("code");
        }

        String get(String key) {
            String v = values.get(key);
            return v == null ? "" : v;
        }

        String mobile() {
            return digits10(get("mobile"));
        }

        String altMobile() {
            return digits10(get("altMobile"));
        }

        String gstin() {
            return get("gstin").toUpperCase(Locale.ROOT).replace(" ", "");
        }

        String pan() {
            return get("pan").toUpperCase(Locale.ROOT).replace(" ", "");
        }

        String pincode() {
            return get("pincode").replaceAll("[^0-9]", "");
        }

        /** Same rule as the mobile fields on screen: digits only, +91 / leading 0 dropped. */
        static String digits10(String raw) {
            String d = raw.replaceAll("[^0-9]", "");
            if (d.length() == 12 && d.startsWith("91")) {
                d = d.substring(2);
            } else if (d.length() == 11 && d.startsWith("0")) {
                d = d.substring(1);
            }
            return d;
        }
    }
}
