package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerCriteria;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.customerpricing.api.ZoneRateImportDtos.RowResult;
import com.courier.modules.customerpricing.api.ZoneRateImportDtos.Summary;
import com.courier.modules.customerpricing.domain.FallbackScope;
import com.courier.modules.master.application.CityService;
import com.courier.modules.master.application.DistrictService;
import com.courier.modules.master.application.StateService;
import com.courier.modules.master.domain.City;
import com.courier.modules.master.domain.District;
import com.courier.modules.master.domain.MasterDataCriteria;
import com.courier.modules.master.domain.State;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * TBB pricing zones and their rate cards from one Excel sheet: each row is one zone of one
 * customer (by Customer Code) — its districts / cities, the charges, and up to five per-kg weight
 * slabs. The layout is the one {@link #template()} hands out; columns are found by header text.
 *
 * <p><b>Re-running is safe.</b> A zone the customer already has (same name, or for the two
 * catch-all types the existing "Rest of / Out of Maharashtra" zone) is updated, not duplicated:
 * districts / cities it does not yet have are added, ones it has are left, and the rate card is
 * replaced by the row's. A row with no Rate/Kg only creates or extends the zone.
 *
 * <p>Preview resolves every name and checks every number and writes nothing. Import writes each
 * row on its own, through {@link PricingZoneService} and {@link ZoneRateService}, so their own
 * rules (TBB customers only, no district in two zones of one customer, slab order) still apply
 * and one bad row never blocks the rest.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ZoneRateExcelImportService {

    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')"
            + " or hasAuthority('PRICING_ZONE_CREATE')";
    static final String SHEET = "Zones";
    static final int SLABS = 5;
    private static final int MAX_ROWS = 2000;
    private static final String HOME_STATE = "Maharashtra";
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /** Template columns in order: header, key, required, note for the Instructions sheet, example. */
    record Column(String header, String key, boolean required, String note, String example) {
    }

    static final List<Column> COLUMNS = buildColumns();

    private static List<Column> buildColumns() {
        List<Column> c = new ArrayList<>(List.of(
                new Column("Customer Code", "customer", true, "Code of an existing TBB customer.", "SHREE-PUNE"),
                new Column("Zone Name", "zone", true, "e.g. Local, Western MH. A zone the customer already has is updated.", "Western MH"),
                new Column("Zone Type", "type", false, "NORMAL (listed districts / cities), REST_OF_STATE (rest of Maharashtra) "
                        + "or OUT_OF_STATE (outside Maharashtra). Blank = NORMAL. The last two take no districts or cities.", "NORMAL"),
                new Column("Districts", "districts", false, "Whole districts, separated by commas. Add the state in brackets "
                        + "if a name is in two states: Aurangabad (Maharashtra). A NORMAL zone needs Districts or Cities.", "Satara, Sangli, Kolhapur"),
                new Column("Cities", "cities", false, "Single cities, separated by commas; add the district in brackets "
                        + "if needed: Pune City West (Pune).", ""),
                new Column("Description", "description", false, "Optional note.", "Pune region outer districts"),
                new Column("Min Chargeable Weight (kg)", "minWeight", false, "Blank = 0.", "10"),
                new Column("Docket Charge", "docket", false, "₹ per shipment. Blank = 0.", "50"),
                new Column("Mathadi Charge", "mathadi", false, "₹ per shipment. Blank = 0.", "0"),
                new Column("Packing Charge", "packing", false, "₹ per shipment. Blank = 0.", "0"),
                new Column("ODA Charge", "oda", false, "₹, only when the delivery is ODA. Blank = 0.", "100"),
                new Column("Fuel %", "fuel", false, "0-100. Blank = 0.", "10"),
                new Column("FOV %", "fov", false, "0-100, on declared value. Blank = 0.", "0.1"),
                new Column("Effective From", "from", false, "DD-MM-YYYY. Blank = no start date.", "01-01-2027"),
                new Column("Effective To", "to", false, "DD-MM-YYYY. Blank = open-ended.", "")));
        String[][] ex = {{"100", "12"}, {"500", "10"}, {"", "8"}, {"", ""}, {"", ""}};
        for (int i = 1; i <= SLABS; i++) {
            c.add(new Column("Up To Kg " + i, "upto" + i, false, i == 1
                    ? "Slab " + i + " upper weight. Slab 1 starts at 0 kg, each next slab where the previous ends. "
                    + "Leave Up To Kg blank on the last slab for 'and above'."
                    : "Slab " + i + " upper weight (blank on the last slab = and above).", ex[i - 1][0]));
            c.add(new Column("Rate/Kg " + i, "rate" + i, false, i == 1
                    ? "₹ per kg for slab 1. Blank Rate/Kg 1 = save the zone only, no rate card."
                    : "₹ per kg for slab " + i + ".", ex[i - 1][1]));
        }
        return List.copyOf(c);
    }

    private final CustomerService customerService;
    private final PricingZoneService zoneService;
    private final ZoneRateService rateService;
    private final DistrictService districtService;
    private final CityService cityService;
    private final StateService stateService;

    // ------------------------------------------------------------------ template

    @PreAuthorize(WRITE)
    public byte[] template() {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setWrapText(true);
            CellStyle text = wb.createCellStyle();
            text.setDataFormat(wb.createDataFormat().getFormat("@"));

            Sheet sheet = wb.createSheet(SHEET);
            Row h = sheet.createRow(0);
            for (int i = 0; i < COLUMNS.size(); i++) {
                Column c = COLUMNS.get(i);
                Cell cell = h.createCell(i);
                cell.setCellValue(c.header() + (c.required() ? " *" : ""));
                cell.setCellStyle(head);
                sheet.setColumnWidth(i, Math.max(12, Math.min(c.header().length() + 4, 22)) * 256);
                sheet.setDefaultColumnStyle(i, text);
            }
            sheet.setColumnWidth(index("districts"), 36 * 256);
            sheet.setColumnWidth(index("cities"), 28 * 256);
            sheet.setColumnWidth(index("zone"), 20 * 256);
            sheet.createFreezePane(2, 1);
            DataValidationHelper dv = sheet.getDataValidationHelper();
            sheet.addValidationData(dv.createValidation(
                    dv.createExplicitListConstraint(new String[]{"NORMAL", "REST_OF_STATE", "OUT_OF_STATE"}),
                    new CellRangeAddressList(1, MAX_ROWS, index("type"), index("type"))));

            Sheet help = wb.createSheet("Instructions");
            String[] lines = {
                    "One row per zone of a TBB customer on the 'Zones' sheet. Upload in Pricing Zone > Bulk Upload (Excel). "
                            + "Columns marked * are required.",
                    "A customer can have many rows (one per zone). Every TBB customer already has the two catch-all zones "
                            + "'Rest of Maharashtra' and 'Out of Maharashtra': give a row with Zone Type REST_OF_STATE / OUT_OF_STATE to set their rates.",
                    "Uploading again updates: new districts / cities are added to the zone and the rate card is replaced.",
                    "Preview first: it shows each row as Will create / Will update / Error and writes nothing.",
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
            for (Column c : COLUMNS) {
                Row row = help.createRow(r++);
                row.createCell(0).setCellValue(c.header());
                row.createCell(1).setCellValue(c.required() ? "Yes" : "No");
                row.createCell(2).setCellValue(c.note());
                row.createCell(3).setCellValue(c.example());
            }
            help.setColumnWidth(0, 26 * 256);
            help.setColumnWidth(1, 10 * 256);
            help.setColumnWidth(2, 90 * 256);
            help.setColumnWidth(3, 26 * 256);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not build the zone rate template", e);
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

    // ------------------------------------------------------------------ import

    @PreAuthorize(WRITE)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Summary preview(MultipartFile file) {
        return run(file, true);
    }

    @PreAuthorize(WRITE)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Summary commit(MultipartFile file) {
        return run(file, false);
    }

    private Summary run(MultipartFile file, boolean dryRun) {
        List<Line> lines = parse(file);
        Lookups lk = new Lookups();
        List<RowResult> results = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int ok = 0;
        int failed = 0;
        for (Line line : lines) {
            String code = line.get("customer");
            String zoneName = line.get("zone");
            try {
                Plan plan = plan(line, lk);
                String key = plan.customer.getId() + "|" + plan.zoneKey();
                if (!seen.add(key)) {
                    throw new BusinessRuleException("The same zone of this customer is on an earlier row");
                }
                String message = plan.describe();
                if (!dryRun) {
                    apply(plan, lk);
                }
                results.add(new RowResult(line.source, code, zoneName,
                        dryRun ? (plan.existing == null ? "WOULD_CREATE" : "WOULD_UPDATE")
                                : (plan.existing == null ? "CREATED" : "UPDATED"), message));
                ok++;
            } catch (RuntimeException e) {
                results.add(new RowResult(line.source, code, zoneName, "ERROR", e.getMessage()));
                failed++;
            }
        }
        if (!dryRun) {
            log.info("Zone rate import: {} rows saved, {} failed", ok, failed);
        }
        return new Summary(dryRun, lines.size(), ok, failed, results);
    }

    /** Everything a row means, resolved and checked, before anything is written. */
    private Plan plan(Line line, Lookups lk) {
        for (Column c : COLUMNS) {
            if (c.required() && line.get(c.key()).isEmpty()) {
                throw new BusinessRuleException(c.header() + " is blank");
            }
        }
        Customer customer = lk.customer(line.get("customer"));
        String zoneName = line.get("zone");
        if (zoneName.length() > 100) {
            throw new BusinessRuleException("Zone Name is longer than 100 characters");
        }
        String description = line.get("description");
        if (description.length() > 255) {
            throw new BusinessRuleException("Description is longer than 255 characters");
        }
        FallbackScope scope = scope(line.get("type"));
        List<PricingZoneService.LocationInput> locations = new ArrayList<>();
        for (String token : split(line.get("districts"))) {
            locations.add(new PricingZoneService.LocationInput(lk.district(token).getId(), null));
        }
        for (String token : split(line.get("cities"))) {
            City city = lk.city(token);
            locations.add(new PricingZoneService.LocationInput(city.getDistrictId(), city.getId()));
        }
        if (scope != null && !locations.isEmpty()) {
            throw new BusinessRuleException("A " + scope.name() + " zone covers everything else, so leave Districts and Cities blank");
        }
        if (scope == null && locations.isEmpty()) {
            throw new BusinessRuleException("Give the zone's Districts or Cities (or set Zone Type REST_OF_STATE / OUT_OF_STATE)");
        }
        for (int i = 0; i < locations.size(); i++) {
            for (int j = 0; j < i; j++) {
                if (overlaps(locations.get(j), locations.get(i).districtId(), locations.get(i).cityId())) {
                    throw new BusinessRuleException("A district or city is listed twice in this row");
                }
            }
        }

        List<PricingZoneView> zones = lk.zones(customer.getId());
        PricingZoneView existing = null;
        for (PricingZoneView z : zones) {
            boolean match = scope != null ? scope == z.zone().getFallbackScope()
                    : z.zone().getFallbackScope() == null && z.zone().getZoneName().equalsIgnoreCase(zoneName);
            if (match) {
                existing = z;
                break;
            }
        }
        List<PricingZoneService.LocationInput> toAdd = new ArrayList<>();
        int already = 0;
        for (PricingZoneService.LocationInput loc : locations) {
            boolean inThisZone = false;
            for (PricingZoneView z : zones) {
                for (PricingZoneView.LocationView l : z.locations()) {
                    boolean same = Objects.equals(l.districtId(), loc.districtId()) && Objects.equals(l.cityId(), loc.cityId());
                    if (existing != null && z == existing && same) {
                        inThisZone = true;
                    } else if (overlapsView(l, loc)) {
                        throw new BusinessRuleException(lk.placeName(loc) + " is already in zone '" + z.zone().getZoneName()
                                + "' of this customer");
                    }
                }
            }
            if (inThisZone) {
                already++;
            } else {
                toAdd.add(loc);
            }
        }
        if (scope == null && existing == null) {
            for (PricingZoneView z : zones) {
                if (z.zone().getZoneName().equalsIgnoreCase(zoneName)) {
                    throw new BusinessRuleException("Zone name '" + zoneName + "' is already used by a catch-all zone of this customer");
                }
            }
        }
        ZoneRateService.SaveCommand rate = rate(line);
        return new Plan(customer, zoneName, description.isEmpty() ? null : description, scope, existing, toAdd, already, rate);
    }

    private void apply(Plan p, Lookups lk) {
        UUID zoneId;
        if (p.existing == null) {
            String name = p.scope == null ? p.zoneName : p.zoneName;
            PricingZoneView created = zoneService.create(p.customer.getId(), name, p.description, p.scope, p.toAdd);
            zoneId = created.zone().getId();
        } else {
            zoneId = p.existing.zone().getId();
            for (PricingZoneService.LocationInput loc : p.toAdd) {
                zoneService.addLocation(zoneId, loc);
            }
        }
        lk.forget(p.customer.getId());
        if (p.rate != null) {
            try {
                rateService.save(zoneId, p.rate);
            } catch (RuntimeException e) {
                throw new BusinessRuleException("Zone saved, but the rate card was not: " + e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ row values

    static FallbackScope scope(String raw) {
        String v = raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
        return switch (v) {
            case "", "NORMAL", "DISTRICTS", "LOCAL" -> null;
            case "RESTOFSTATE", "RESTOFMAHARASHTRA", "REST" -> FallbackScope.REST_OF_STATE;
            case "OUTOFSTATE", "OUTOFMAHARASHTRA", "OUT" -> FallbackScope.OUT_OF_STATE;
            default -> throw new BusinessRuleException("Zone Type '" + raw + "' must be NORMAL, REST_OF_STATE or OUT_OF_STATE");
        };
    }

    /** Null when the row carries no rate (Rate/Kg 1 blank and no other rate columns). */
    static ZoneRateService.SaveCommand rate(Line line) {
        boolean anyRate = false;
        for (int i = 1; i <= SLABS; i++) {
            anyRate |= !line.get("rate" + i).isEmpty() || !line.get("upto" + i).isEmpty();
        }
        if (!anyRate) {
            return null;
        }
        List<ZoneRateService.SlabInput> slabs = new ArrayList<>();
        BigDecimal min = BigDecimal.ZERO;
        boolean open = false;
        for (int i = 1; i <= SLABS; i++) {
            String rate = line.get("rate" + i);
            String upto = line.get("upto" + i);
            if (rate.isEmpty()) {
                if (!upto.isEmpty()) {
                    throw new BusinessRuleException("Up To Kg " + i + " is given but Rate/Kg " + i + " is blank");
                }
                continue;
            }
            if (open) {
                throw new BusinessRuleException("Only the last slab may leave Up To Kg blank (slab " + (i - 1) + " has no upper weight)");
            }
            if (slabs.isEmpty() && i != 1) {
                throw new BusinessRuleException("Start the slabs at Rate/Kg 1");
            }
            BigDecimal r = number(rate, "Rate/Kg " + i);
            BigDecimal max = upto.isEmpty() ? null : number(upto, "Up To Kg " + i);
            if (max != null && max.compareTo(min) <= 0) {
                throw new BusinessRuleException("Up To Kg " + i + " (" + upto + ") must be more than "
                        + min.stripTrailingZeros().toPlainString() + " kg");
            }
            slabs.add(new ZoneRateService.SlabInput(min, max, r));
            if (max == null) {
                open = true;
            } else {
                min = max;
            }
        }
        if (slabs.isEmpty()) {
            throw new BusinessRuleException("Rate/Kg 1 is blank");
        }
        BigDecimal fuel = numberOrNull(line.get("fuel"), "Fuel %");
        BigDecimal fov = numberOrNull(line.get("fov"), "FOV %");
        if (fuel != null && fuel.compareTo(HUNDRED) > 0) throw new BusinessRuleException("Fuel % must be 0 to 100");
        if (fov != null && fov.compareTo(HUNDRED) > 0) throw new BusinessRuleException("FOV % must be 0 to 100");
        LocalDate from = date(line.get("from"), "Effective From");
        LocalDate to = date(line.get("to"), "Effective To");
        if (from != null && to != null && to.isBefore(from)) {
            throw new BusinessRuleException("Effective To is before Effective From");
        }
        return new ZoneRateService.SaveCommand(numberOrNull(line.get("minWeight"), "Min Chargeable Weight"),
                numberOrNull(line.get("docket"), "Docket Charge"), numberOrNull(line.get("mathadi"), "Mathadi Charge"),
                numberOrNull(line.get("packing"), "Packing Charge"), numberOrNull(line.get("oda"), "ODA Charge"),
                fuel, fov, from, to, slabs, null);
    }

    private static BigDecimal numberOrNull(String raw, String label) {
        return raw.isEmpty() ? null : number(raw, label);
    }

    private static BigDecimal number(String raw, String label) {
        try {
            BigDecimal v = new BigDecimal(raw.replaceAll("[₹,%\\s]", "").replaceAll("(?i)rs\\.?|kg", ""));
            if (v.signum() < 0) {
                throw new BusinessRuleException(label + " cannot be negative");
            }
            return v;
        } catch (NumberFormatException e) {
            throw new BusinessRuleException(label + " '" + raw + "' is not a number");
        }
    }

    private static final List<DateTimeFormatter> DATES = List.of(
            DateTimeFormatter.ofPattern("d-M-uuuu"), DateTimeFormatter.ofPattern("d/M/uuuu"),
            DateTimeFormatter.ofPattern("d.M.uuuu"), DateTimeFormatter.ISO_LOCAL_DATE);

    static LocalDate date(String raw, String label) {
        if (raw.isEmpty()) {
            return null;
        }
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(raw, f);
            } catch (DateTimeParseException ignored) {
                // next format
            }
        }
        throw new BusinessRuleException(label + " '" + raw + "' is not a date; use DD-MM-YYYY");
    }

    static List<String> split(String raw) {
        List<String> out = new ArrayList<>();
        for (String s : raw.split("[,;\\n]")) {
            String t = s.trim().replaceAll("\\s+", " ");
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static boolean overlaps(PricingZoneService.LocationInput a, UUID districtId, UUID cityId) {
        return Objects.equals(a.districtId(), districtId)
                && (a.cityId() == null || cityId == null || Objects.equals(a.cityId(), cityId));
    }

    private static boolean overlapsView(PricingZoneView.LocationView l, PricingZoneService.LocationInput loc) {
        return Objects.equals(l.districtId(), loc.districtId())
                && (l.cityId() == null || loc.cityId() == null || Objects.equals(l.cityId(), loc.cityId()));
    }

    // ------------------------------------------------------------------ lookups

    /** Customers, geography and zones, each read once per import. */
    private final class Lookups {
        private Map<String, Customer> customers;
        private Map<String, List<District>> districts;
        private Map<UUID, District> districtById;
        private Map<String, List<City>> cities;
        private Map<UUID, String> states;
        private final Map<UUID, List<PricingZoneView>> zones = new HashMap<>();

        Customer customer(String code) {
            if (customers == null) {
                customers = new HashMap<>();
                customerService.search(new CustomerCriteria(Set.of(CustomerType.BUSINESS), null, null),
                                PageRequest.of(0, 20000))
                        .forEach(c -> customers.put(c.getCustomerCode().toUpperCase(Locale.ROOT), c));
            }
            Customer c = customers.get(code.trim().toUpperCase(Locale.ROOT).replace(' ', '_'));
            if (c == null) {
                c = customers.get(code.trim().toUpperCase(Locale.ROOT));
            }
            if (c == null) {
                throw new BusinessRuleException("No TBB customer with code " + code);
            }
            return c;
        }

        private void loadGeography() {
            if (districts != null) {
                return;
            }
            states = new HashMap<>();
            for (State s : stateService.search(MasterDataCriteria.none(), Pageable.unpaged())) {
                states.put(s.getId(), s.getName());
            }
            districts = new HashMap<>();
            districtById = new HashMap<>();
            for (District d : districtService.search(MasterDataCriteria.none(), Pageable.unpaged())) {
                districts.computeIfAbsent(norm(d.getName()), k -> new ArrayList<>()).add(d);
                districtById.put(d.getId(), d);
            }
            cities = new HashMap<>();
            for (City c : cityService.search(MasterDataCriteria.none(), Pageable.unpaged())) {
                cities.computeIfAbsent(norm(c.getName()), k -> new ArrayList<>()).add(c);
            }
        }

        /** "Pune" or "Aurangabad (Maharashtra)". Two same-named districts: the Maharashtra one, else ask for the state. */
        District district(String token) {
            loadGeography();
            String[] p = nameAndQualifier(token);
            List<District> found = districts.getOrDefault(norm(p[0]), List.of());
            if (p[1] != null) {
                found = found.stream().filter(d -> norm(states.getOrDefault(d.getStateId(), "")).equals(norm(p[1]))).toList();
            }
            if (found.size() > 1) {
                List<District> home = found.stream()
                        .filter(d -> HOME_STATE.equalsIgnoreCase(states.getOrDefault(d.getStateId(), ""))).toList();
                if (home.size() == 1) {
                    return home.get(0);
                }
                throw new BusinessRuleException("District '" + p[0] + "' is in more than one state; write it as "
                        + p[0] + " (State)");
            }
            if (found.isEmpty()) {
                throw new BusinessRuleException("No district named '" + token + "' in the master list");
            }
            return found.get(0);
        }

        /** "Pune City West" or "Pune City West (Pune)" — the bracket is the district. */
        City city(String token) {
            loadGeography();
            String[] p = nameAndQualifier(token);
            List<City> found = cities.getOrDefault(norm(p[0]), List.of());
            if (p[1] != null) {
                found = found.stream().filter(c -> {
                    District d = districtById.get(c.getDistrictId());
                    return d != null && norm(d.getName()).equals(norm(p[1]));
                }).toList();
            }
            if (found.isEmpty()) {
                throw new BusinessRuleException("No city named '" + token + "' in the master list");
            }
            if (found.size() > 1) {
                throw new BusinessRuleException("City '" + p[0] + "' is in more than one district; write it as "
                        + p[0] + " (District)");
            }
            return found.get(0);
        }

        String placeName(PricingZoneService.LocationInput loc) {
            loadGeography();
            District d = districtById.get(loc.districtId());
            String district = d == null ? "That district" : d.getName();
            if (loc.cityId() == null) {
                return district;
            }
            for (List<City> list : cities.values()) {
                for (City c : list) {
                    if (c.getId().equals(loc.cityId())) {
                        return c.getName() + " (" + district + ")";
                    }
                }
            }
            return "That city in " + district;
        }

        List<PricingZoneView> zones(UUID customerId) {
            return zones.computeIfAbsent(customerId, id -> zoneService.search(id, null, null));
        }

        void forget(UUID customerId) {
            zones.remove(customerId);
        }
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    /** "Name (Qualifier)" -> [Name, Qualifier]; no bracket -> [Name, null]. */
    private static String[] nameAndQualifier(String token) {
        int open = token.lastIndexOf('(');
        if (open > 0 && token.endsWith(")")) {
            return new String[]{token.substring(0, open).trim(), token.substring(open + 1, token.length() - 1).trim()};
        }
        return new String[]{token.trim(), null};
    }

    // ------------------------------------------------------------------ parsing

    private List<Line> parse(MultipartFile file) {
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
                if (found.containsKey("customer") && found.containsKey("zone")) {
                    cols = found;
                    headerRow = r;
                    break;
                }
            }
            if (cols == null) {
                throw new BusinessRuleException("The sheet has no header row with Customer Code and Zone Name. "
                        + "Download the template and fill that in.");
            }
            if (!cols.containsKey("rate1")) {
                throw new BusinessRuleException("Missing column Rate/Kg 1. Download the template and fill that in.");
            }
            List<Line> lines = new ArrayList<>();
            for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                Map<String, String> values = new LinkedHashMap<>();
                boolean any = false;
                for (Map.Entry<String, Integer> col : cols.entrySet()) {
                    String v = cell(row, col.getValue(), fmt, col.getKey().equals("from") || col.getKey().equals("to"));
                    values.put(col.getKey(), v);
                    any |= !v.isEmpty();
                }
                if (any) {
                    lines.add(new Line(sheet.getSheetName() + " #" + (r + 1), values));
                }
                if (lines.size() > MAX_ROWS) {
                    throw new BusinessRuleException("The file has more than " + MAX_ROWS + " rows; split it.");
                }
            }
            if (lines.isEmpty()) {
                throw new BusinessRuleException("The Zones sheet has no rows below the header.");
            }
            return lines;
        } catch (BusinessRuleException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new BusinessRuleException("Could not read the file as Excel (.xlsx): " + e.getMessage());
        }
    }

    /** Header text to key, by the template's names. Text in brackets and the "*" mark are ignored. */
    static Map<String, Integer> columns(Row header, DataFormatter fmt) {
        Map<String, Integer> cols = new HashMap<>();
        if (header == null) {
            return cols;
        }
        Map<String, String> byHeader = new HashMap<>();
        for (Column c : COLUMNS) {
            byHeader.put(key(c.header()), c.key());
        }
        byHeader.put("customer", "customer");
        byHeader.put("zone", "zone");
        byHeader.put("district", "districts");
        byHeader.put("city", "cities");
        byHeader.put("mathadi", "mathadi");
        byHeader.put("packcharge", "packing");
        byHeader.put("fuelsurcharge", "fuel");
        byHeader.put("minchargeableweight", "minWeight");
        for (Cell c : header) {
            String k = byHeader.get(key(fmt.formatCellValue(c)));
            if (k != null) {
                cols.putIfAbsent(k, c.getColumnIndex());
            }
        }
        return cols;
    }

    private static String key(String header) {
        return header.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)", "").replaceAll("[^a-z0-9]", "");
    }

    private static String cell(Row row, Integer col, DataFormatter fmt, boolean date) {
        if (row == null || col == null) {
            return "";
        }
        Cell c = row.getCell(col);
        if (c == null) {
            return "";
        }
        if (date && c.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(c)) {
            return c.getLocalDateTimeCellValue().toLocalDate().format(DateTimeFormatter.ofPattern("dd-MM-uuuu"));
        }
        return fmt.formatCellValue(c).trim();
    }

    // ------------------------------------------------------------------ types

    static final class Line {
        final String source;
        final Map<String, String> values;

        Line(String source, Map<String, String> values) {
            this.source = source;
            this.values = values;
        }

        String get(String key) {
            String v = values.get(key);
            return v == null ? "" : v.trim();
        }
    }

    private record Plan(Customer customer, String zoneName, String description, FallbackScope scope,
                        PricingZoneView existing, List<PricingZoneService.LocationInput> toAdd, int alreadyThere,
                        ZoneRateService.SaveCommand rate) {

        String zoneKey() {
            return scope != null ? scope.name() : zoneName.toLowerCase(Locale.ROOT);
        }

        String describe() {
            StringBuilder b = new StringBuilder(existing == null ? "New zone" : "Existing zone '" + existing.zone().getZoneName() + "'");
            if (scope == null) {
                b.append(existing == null ? " with " + toAdd.size() + " location(s)"
                        : ": " + toAdd.size() + " location(s) added" + (alreadyThere > 0 ? ", " + alreadyThere + " already there" : ""));
            }
            if (rate != null) {
                b.append("; rate card ").append(existing != null && existing.hasRate() ? "replaced" : "set")
                        .append(" (").append(rate.slabs().size()).append(" slab").append(rate.slabs().size() == 1 ? "" : "s").append(')');
            } else {
                b.append("; no rate on this row");
            }
            return b.toString();
        }
    }
}
