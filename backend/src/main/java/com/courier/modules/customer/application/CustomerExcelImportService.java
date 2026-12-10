package com.courier.modules.customer.application;

import com.courier.modules.customer.api.dto.CustomerImportRowResult;
import com.courier.modules.customer.api.dto.CustomerImportSummaryResponse;
import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.command.CustomerImportOptions;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One business's locations (depots, branches) from its own address sheet, each made a
 * separate business (TBB) customer — e.g. Welmade's "PAN INDIA ADDRESS" sheet of 100+ depots.
 *
 * <p><b>Columns.</b> Matched by header text, so the firm's own sheet works as it is: a
 * <i>code</i> column (e.g. "Depot Code"), <i>address</i>, <i>pin</i> code (all three required),
 * and optionally <i>GST</i>, <i>city</i>, <i>state</i>, <i>mobile/phone</i>, <i>contact person</i>
 * and <i>email</i>. A sheet without the three required columns (a notes tab, a list of
 * "updated addresses" with no pincode) is skipped.
 *
 * <p><b>Several sheets.</b> Every usable sheet is read, in workbook order. A location code that
 * appears again on a later sheet takes that later row (a firm's "OUR LOCATION" tab correcting
 * the master list); the row says which earlier one it replaced. The same code twice on one
 * sheet is an error — which is right is unclear.
 *
 * <p><b>Each customer.</b> Code "{prefix}-{location code}", name "{company} - {code} {city}",
 * type BUSINESS (GSTIN required), the row's address as the billing address. The mobile is the
 * row's own, else the one given for the whole import: the firm's locations share it, which
 * {@link CustomerServiceImpl} allows for business customers of one PAN. A code already on file
 * is skipped, so re-running a corrected sheet only adds what is missing.
 *
 * <p><b>Per-row transactions</b>, as in the other Excel imports: each customer is created by
 * {@link CustomerService#create} on its own, so one bad row never blocks the rest.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerExcelImportService {

    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final Pattern GSTIN = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final Pattern MOBILE = Pattern.compile("^[+]?[0-9 \\-]{7,20}$");
    private static final Pattern PINCODE = Pattern.compile("^[0-9]{6}$");
    private static final Pattern PIN_IN_TEXT = Pattern.compile("(?<![0-9])[1-9][0-9]{2} ?[0-9]{3}(?![0-9])");
    private static final int MAX_ROWS = 2000;

    private final CustomerService customerService;
    private final CustomerRepository repository;

    @Transactional(readOnly = true)
    @PreAuthorize(WRITE)
    public CustomerImportSummaryResponse preview(MultipartFile file, CustomerImportOptions options) {
        return run(file, options, true);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(WRITE)
    public CustomerImportSummaryResponse commit(MultipartFile file, CustomerImportOptions options) {
        return run(file, options, false);
    }

    // -------------------------------------------------------------------- pipeline

    private CustomerImportSummaryResponse run(MultipartFile file, CustomerImportOptions options, boolean dryRun) {
        UUID companyId = CompanyContext.requireCompanyId();
        Options opts = Options.of(options);
        List<Location> locations = parse(file);

        List<CustomerImportRowResult> results = new ArrayList<>();
        int succeeded = 0;
        int skipped = 0;
        int failed = 0;
        for (Location loc : locations) {
            String code = opts.codePrefix + "-" + loc.code;
            String name = opts.companyName + " - " + loc.code + (loc.city.isEmpty() ? "" : " " + loc.city);
            String mobile = loc.mobile.isEmpty() ? opts.mobile : loc.mobile;
            String outcome;
            String message = join(loc.note, pincodeMismatch(loc));
            try {
                String problem = loc.problem != null ? loc.problem : validate(loc, code, name, mobile);
                if (problem != null) {
                    throw new BusinessRuleException(problem);
                }
                if (repository.isCodeTaken(companyId, Customer.normaliseCode(code), null)) {
                    outcome = "SKIPPED";
                    message = "Customer " + code + " already exists";
                    skipped++;
                } else {
                    if (!dryRun) {
                        customerService.create(command(loc, code, name, mobile, opts));
                    }
                    outcome = dryRun ? "WOULD_CREATE" : "CREATED";
                    succeeded++;
                }
            } catch (RuntimeException e) {
                outcome = "ERROR";
                message = e.getMessage();
                failed++;
            }
            results.add(new CustomerImportRowResult(loc.source, loc.code, code, name, loc.city, loc.pincode,
                    outcome, message));
        }
        if (!dryRun) {
            log.info("Customer import into company {}: {} created, {} skipped, {} failed",
                    companyId, succeeded, skipped, failed);
        }
        return new CustomerImportSummaryResponse(dryRun, locations.size(), succeeded, skipped, failed, results);
    }

    private static String validate(Location loc, String code, String name, String mobile) {
        if (code.length() > 50) return "Customer code " + code + " is longer than 50 characters";
        if (name.length() > 150) return "Customer name is longer than 150 characters";
        if (loc.address.isEmpty()) return "Address is blank";
        if (loc.address.length() > 255) return "Address is longer than 255 characters";
        if (!PINCODE.matcher(loc.pincode).matches()) return "Pin code '" + loc.rawPincode + "' is not 6 digits";
        if (loc.gstin.isEmpty()) return "GSTIN is blank — a TBB customer needs one";
        if (!GSTIN.matcher(loc.gstin).matches()) return "GSTIN '" + loc.gstin + "' is not a valid 15-character GSTIN";
        if (mobile.isEmpty()) return "No mobile: give one for all locations, or a Mobile column";
        if (!MOBILE.matcher(mobile).matches()) return "Mobile '" + mobile + "' is not a valid phone number";
        if (!loc.email.isEmpty() && !loc.email.contains("@")) return "Email '" + loc.email + "' is not valid";
        return null;
    }

    /** The address text naming a different pincode than the Pin Code column is worth a look
     *  (Welmade 2717: column 411026, address "...Pimpri, Pune 411018"); the column is used. */
    static String pincodeMismatch(Location loc) {
        java.util.regex.Matcher m = PIN_IN_TEXT.matcher(loc.address);
        String other = null;
        while (m.find()) {
            String pin = m.group().replace(" ", "");
            if (pin.equals(loc.pincode)) {
                return null;
            }
            other = other == null ? pin : other;
        }
        return other == null ? null
                : "Check pin code: address says " + other + ", Pin Code column says " + loc.pincode + " (column used)";
    }

    private static String join(String a, String b) {
        return a == null ? b : b == null ? a : a + ". " + b;
    }

    private static CreateCustomerCommand command(Location loc, String code, String name, String mobile, Options opts) {
        String firstName = opts.companyName.length() > 100 ? opts.companyName.substring(0, 100) : opts.companyName;
        return new CreateCustomerCommand(
                code, CustomerType.BUSINESS, name,
                firstName, null, loc.code + (loc.city.isEmpty() ? "" : " " + loc.city),
                mobile, null, loc.email.isEmpty() ? null : loc.email,
                loc.gstin, null,
                null, null, null,
                loc.contactPerson.isEmpty() ? null : loc.contactPerson,
                opts.paymentMode, opts.billingFrequency,
                loc.address, null,
                loc.city.isEmpty() ? null : loc.city,
                loc.state.isEmpty() ? null : loc.state,
                loc.pincode);
    }

    // -------------------------------------------------------------------- parsing

    private List<Location> parse(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessRuleException("Choose an Excel file (.xlsx) to import.");
        }
        Map<String, Location> byCode = new LinkedHashMap<>();
        DataFormatter fmt = new DataFormatter(Locale.ROOT);
        boolean anySheet = false;
        try (InputStream in = file.getInputStream(); Workbook wb = WorkbookFactory.create(in)) {
            for (Sheet sheet : wb) {
                Map<String, Integer> cols = null;
                int headerRow = -1;
                for (int r = sheet.getFirstRowNum(); r <= Math.min(sheet.getLastRowNum(), sheet.getFirstRowNum() + 5); r++) {
                    Map<String, Integer> found = columns(sheet.getRow(r), fmt);
                    if (found.containsKey("code") && found.containsKey("address") && found.containsKey("pincode")) {
                        cols = found;
                        headerRow = r;
                        break;
                    }
                }
                if (cols == null) {
                    continue;
                }
                anySheet = true;
                Map<String, Integer> seenOnSheet = new HashMap<>();
                for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
                    Row row = sheet.getRow(r);
                    String code = cell(row, cols.get("code"), fmt);
                    if (code.isEmpty()) {
                        continue;
                    }
                    String source = sheet.getSheetName() + " #" + (r + 1);
                    Location loc = new Location(source, code,
                            cell(row, cols.get("gstin"), fmt).toUpperCase(Locale.ROOT).replace(" ", ""),
                            cell(row, cols.get("address"), fmt).replaceAll("\\s+", " "),
                            cell(row, cols.get("city"), fmt),
                            cell(row, cols.get("pincode"), fmt),
                            cell(row, cols.get("state"), fmt),
                            cell(row, cols.get("mobile"), fmt),
                            cell(row, cols.get("contact"), fmt),
                            cell(row, cols.get("email"), fmt));
                    Integer firstRow = seenOnSheet.putIfAbsent(code, r + 1);
                    if (firstRow != null) {
                        loc.problem = "Location " + code + " is also on row " + firstRow + " of this sheet";
                        byCode.put(code + "#dup" + r, loc);
                        continue;
                    }
                    Location earlier = byCode.remove(code);
                    if (earlier != null) {
                        loc.note = "Replaces " + earlier.source;
                    }
                    byCode.put(code, loc);
                    if (byCode.size() > MAX_ROWS) {
                        throw new BusinessRuleException("The file has more than " + MAX_ROWS + " locations; split it.");
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof BusinessRuleException bre) {
                throw bre;
            }
            throw new BusinessRuleException("Could not read the file as Excel (.xlsx): " + e.getMessage());
        }
        if (!anySheet) {
            throw new BusinessRuleException("No sheet has the needed columns: a Code column (e.g. 'Depot Code'), "
                    + "an Address column and a Pin Code column.");
        }
        return new ArrayList<>(byCode.values());
    }

    /** Header text to field, by what the header contains (case and punctuation ignored). */
    private static Map<String, Integer> columns(Row header, DataFormatter fmt) {
        Map<String, Integer> cols = new HashMap<>();
        if (header == null) {
            return cols;
        }
        for (Cell c : header) {
            String h = fmt.formatCellValue(c).toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
            if (h.isEmpty()) continue;
            String key = h.contains("gst") ? "gstin"
                    : h.contains("address") ? "address"
                    : h.contains("pin") ? "pincode"
                    : h.contains("contactperson") || h.equals("contact") ? "contact"
                    : h.contains("mobile") || h.contains("phone") ? "mobile"
                    : h.contains("email") ? "email"
                    : h.contains("code") ? "code"
                    : h.contains("city") ? "city"
                    : h.contains("state") ? "state"
                    : null;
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

    // -------------------------------------------------------------------- types

    static final class Location {
        final String source;
        final String code;
        final String gstin;
        final String address;
        final String city;
        final String rawPincode;
        final String pincode;
        final String state;
        final String mobile;
        final String contactPerson;
        final String email;
        String note;
        String problem;

        Location(String source, String code, String gstin, String address, String city, String rawPincode,
                 String state, String mobile, String contactPerson, String email) {
            this.source = source;
            this.code = code;
            this.gstin = gstin;
            this.address = address;
            this.city = city;
            this.rawPincode = rawPincode;
            // "641002," and "641 002" are typing slips, not a different pincode.
            this.pincode = rawPincode.replaceAll("[^0-9]", "");
            this.state = state;
            this.mobile = mobile;
            this.contactPerson = contactPerson;
            this.email = email;
        }
    }

    private record Options(String companyName, String codePrefix, String mobile,
                           CustomerPaymentMode paymentMode, BillingFrequency billingFrequency) {
        static Options of(CustomerImportOptions o) {
            String company = o == null || o.companyName() == null ? "" : o.companyName().trim().replaceAll("\\s+", " ");
            if (company.isEmpty()) {
                throw new BusinessRuleException("Enter the company name the locations belong to.");
            }
            String prefix = o.codePrefix() == null ? "" : o.codePrefix().trim().toUpperCase(Locale.ROOT)
                    .replaceAll("[^A-Z0-9_-]", "");
            if (prefix.length() < 2) {
                throw new BusinessRuleException("Enter a customer code prefix of at least 2 letters or digits.");
            }
            String mobile = o.mobile() == null ? "" : o.mobile().trim();
            return new Options(company, prefix, mobile,
                    o.paymentMode() == null ? CustomerPaymentMode.CREDIT : o.paymentMode(),
                    o.billingFrequency() == null ? BillingFrequency.MONTHLY : o.billingFrequency());
        }
    }
}
