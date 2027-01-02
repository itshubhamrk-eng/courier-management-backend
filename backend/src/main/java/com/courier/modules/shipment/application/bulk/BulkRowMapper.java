package com.courier.modules.shipment.application.bulk;

import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.master.domain.Area;
import com.courier.modules.master.domain.AreaRepository;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.master.domain.PincodeArea;
import com.courier.modules.master.domain.PincodeAreaRepository;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.shipment.application.command.ShipmentGstCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * Turns one Bulk Booking row into the same {@link CreateShipmentCommand} Quick Booking
 * sends for one parcel (see {@code quick-booking.ts} {@code book()}), reporting every
 * problem it can see on its own column.
 *
 * <p>It checks only what it must to build the command — required cells, number formats,
 * and names that must resolve to master rows. Every booking rule (serviceability, pricing,
 * GSTIN checksum, wallet) is left to {@code ShipmentService.preview} / {@code create}, so
 * a bulk row is never accepted when a single booking would be refused.
 */
@Component
public class BulkRowMapper {

    /**
     * Who and where the file books for, resolved once per request.
     *
     * @param bookedAt where every row is booked: HUB, or CUSTOMER (hub branches only — the
     *                 single-booking preview and create refuse it elsewhere)
     */
    public record BulkContext(BulkMode mode, UUID branchId, Customer customer, BookedAt bookedAt,
                              UUID onBehalfOfBranchId) {

        public BulkContext {
            bookedAt = bookedAt == null ? BookedAt.HUB : bookedAt;
        }

        public BulkContext(BulkMode mode, UUID branchId, Customer customer, BookedAt bookedAt) {
            this(mode, branchId, customer, bookedAt, null);
        }

        public BulkContext(BulkMode mode, UUID branchId, Customer customer) {
            this(mode, branchId, customer, BookedAt.HUB);
        }
    }

    /** The row's command, or why there is none. */
    public record Mapped(CreateShipmentCommand command, List<BulkCellError> errors) {
    }

    /** Quick Booking's mapping from a TBB customer's default payment mode to payment-mode codes. */
    private static final Map<CustomerPaymentMode, List<String>> MODE_CODES = Map.of(
            CustomerPaymentMode.CREDIT, List.of("TBB"),
            CustomerPaymentMode.TOPAY, List.of("TOPAY", "TO_PAY"),
            CustomerPaymentMode.PAID, List.of("PAID"));

    private static final List<DateTimeFormatter> DATES = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd-MM-uuuu"),
            DateTimeFormatter.ofPattern("dd/MM/uuuu"));

    private final ServiceTypeRepository serviceTypes;
    private final PaymentModeRepository paymentModes;
    private final PincodeRepository pincodes;
    private final PincodeAreaRepository pincodeAreas;
    private final AreaRepository areas;
    private final CustomerRepository customers;

    public BulkRowMapper(ServiceTypeRepository serviceTypes, PaymentModeRepository paymentModes,
                         PincodeRepository pincodes, PincodeAreaRepository pincodeAreas, AreaRepository areas,
                         CustomerRepository customers) {
        this.serviceTypes = serviceTypes;
        this.paymentModes = paymentModes;
        this.pincodes = pincodes;
        this.pincodeAreas = pincodeAreas;
        this.areas = areas;
        this.customers = customers;
    }

    public BulkContext context(BulkMode mode, UUID branchId, UUID customerId) {
        return context(mode, branchId, customerId, BookedAt.HUB);
    }

    public BulkContext context(BulkMode mode, UUID branchId, UUID customerId, BookedAt bookedAt) {
        return context(mode, branchId, customerId, bookedAt, null);
    }

    /** @param onBehalfOfBranchId a hub's "Book on behalf of" branch, carried into every row's command */
    public BulkContext context(BulkMode mode, UUID branchId, UUID customerId, BookedAt bookedAt,
                               UUID onBehalfOfBranchId) {
        if (mode != BulkMode.TBB) {
            return new BulkContext(mode, branchId, null, bookedAt, onBehalfOfBranchId);
        }
        if (customerId == null) {
            throw new BusinessRuleException("Pick the TBB customer to book for.");
        }
        Customer customer = customers.findByIdWithinCompany(customerId, CompanyContext.requireCompanyId())
                .filter(c -> c.getCustomerType() == CustomerType.BUSINESS)
                .orElseThrow(() -> new ResourceNotFoundException("TBB customer", customerId));
        return new BulkContext(mode, branchId, customer, bookedAt, onBehalfOfBranchId);
    }

    public Mapped map(BulkRow row, BulkContext ctx, boolean withEwayBill) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<BulkCellError> errors = new ArrayList<>();
        for (BulkColumn c : BulkColumn.forMode(ctx.mode())) {
            if (c.required(ctx.mode()) && row.get(c).isEmpty()) {
                errors.add(new BulkCellError(c.key(), c.header() + " is required."));
            }
        }

        // Sender: the row's own (cash) or the picked customer (TBB).
        String senderName;
        String senderAddress;
        String senderPhone;
        String pickupPincode;
        String senderGstin = row.get(BulkColumn.SENDER_GSTIN);
        List<String> modeCodes;
        UUID businessCustomerId = null;
        if (ctx.mode() == BulkMode.CASH) {
            senderName = row.get(BulkColumn.SENDER_NAME);
            senderAddress = row.get(BulkColumn.SENDER_ADDRESS);
            senderPhone = phone(row, BulkColumn.SENDER_PHONE, errors);
            pickupPincode = pincode(row, BulkColumn.SENDER_PINCODE, errors);
            modeCodes = List.of("PAID");
        } else {
            Customer c = ctx.customer();
            senderName = displayName(c);
            senderAddress = Stream.of(c.getBillingAddressLine1(), c.getBillingAddressLine2(), c.getBillingCity())
                    .filter(s -> s != null && !s.isBlank()).map(String::trim).collect(Collectors.joining(", "));
            if (senderAddress.isEmpty()) {
                senderAddress = senderName;
            }
            senderPhone = c.getMobile();
            pickupPincode = c.getBillingPincode();
            if (senderGstin.isEmpty() && c.getGstNumber() != null) {
                senderGstin = c.getGstNumber().trim();
            }
            modeCodes = c.getDefaultPaymentMode() == null ? List.of("TBB") : MODE_CODES.get(c.getDefaultPaymentMode());
            businessCustomerId = c.getId();
        }

        String receiverPhone = phone(row, BulkColumn.RECEIVER_PHONE, errors);
        String deliveryPincode = pincode(row, BulkColumn.RECEIVER_PINCODE, errors);
        Integer pieces = pieces(row, errors);
        BigDecimal weight = positive(row, BulkColumn.WEIGHT_KG, errors);
        BigDecimal invoiceValue = positive(row, BulkColumn.INVOICE_VALUE, errors);
        LocalDate invoiceDate = date(row, errors);
        ShipmentType shipmentType = shipmentType(row, errors);
        UUID serviceTypeId = serviceType(row, companyId, errors);
        UUID areaId = area(row, deliveryPincode, companyId, errors);

        Optional<PaymentMode> paymentMode = modeCodes.stream()
                .map(code -> paymentModes.findByCodeWithinCompany(code, companyId))
                .flatMap(Optional::stream).findFirst();
        if (paymentMode.isEmpty()) {
            errors.add(new BulkCellError(null, "No payment mode with code " + String.join("/", modeCodes) + " is set up."));
        }

        List<String> invoiceNumbers = Arrays.stream(row.get(BulkColumn.INVOICE_NO).split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
        String hsn = row.get(BulkColumn.HSN_CODE);
        // One E-Way Bill No per Invoice No, comma separated in the same order (owner, 2027-01-02).
        // The first is also the shipment's own E-Way Bill number.
        List<String> ewayNumbers = Arrays.stream(row.get(BulkColumn.EWAY_BILL_NO).split(","))
                .map(n -> n.replaceAll("\\s", "")).filter(n -> !n.isEmpty()).toList();
        String ewayBillNo = ewayNumbers.isEmpty() ? "" : ewayNumbers.get(0);
        // 12 digits until 31 December 2026, 14 from 1 January 2027 (GSTN advisory, 4 Nov 2026).
        if (ewayNumbers.stream().anyMatch(n -> !n.matches("\\d{12}|\\d{14}"))) {
            errors.add(new BulkCellError(BulkColumn.EWAY_BILL_NO.key(), "An E-Way Bill number is 12 or 14 digits."));
        } else if (ewayNumbers.size() > Math.max(1, invoiceNumbers.size())) {
            errors.add(new BulkCellError(BulkColumn.EWAY_BILL_NO.key(), "There are " + ewayNumbers.size()
                    + " E-Way Bill numbers but " + invoiceNumbers.size()
                    + " Invoice No: give one E-Way Bill No per invoice, in the same order."));
        }
        if (withEwayBill && ewayBillNo.isEmpty()
                && (invoiceNumbers.isEmpty() || invoiceDate == null || !hsn.matches("\\d{4}|\\d{6}|\\d{8}"))) {
            errors.add(new BulkCellError(BulkColumn.EWAY_BILL_NO.key(),
                    "E-Way Bill needed: enter the 12 or 14 digit E-Way Bill No, or Invoice No, Invoice Date and HSN Code."));
        }

        if (!errors.isEmpty()) {
            return new Mapped(null, dedupe(errors));
        }

        String receiverGstin = row.get(BulkColumn.RECEIVER_GSTIN);
        boolean document = shipmentType == ShipmentType.DOCUMENT;
        ShipmentItemCommand item = new ShipmentItemCommand(document ? "Document" : "Parcel", pieces, weight,
                null, null, null, invoiceValue, null, null,
                hsn.isEmpty() ? null : hsn, hsn.isEmpty() ? null : "NOS", null, null, null, null, null, null);

        ShipmentGstCommand gst = gst(invoiceNumbers, ewayNumbers, invoiceDate, invoiceValue, senderGstin, receiverGstin);
        EwayBillDataCommand eway = withEwayBill
                ? new EwayBillDataCommand(ewayBillNo.isEmpty() ? null : ewayBillNo,
                        invoiceNumbers.isEmpty() ? "" : invoiceNumbers.get(0), invoiceDate, null, "INVOICE",
                        null, null, null, null, null, null, null, null, null,
                        blankToNull(senderGstin.toUpperCase(Locale.ROOT)),
                        blankToNull(receiverGstin.toUpperCase(Locale.ROOT)), null, null, null)
                : null;
        String shipmentNo = row.get(BulkColumn.SHIPMENT_NO);
        String remarks = row.get(BulkColumn.REMARKS);

        CreateShipmentCommand command = new CreateShipmentCommand(
                ctx.branchId(), blankToNull(shipmentNo), pickupPincode, deliveryPincode,
                senderName, senderAddress, senderPhone,
                row.get(BulkColumn.RECEIVER_NAME), row.get(BulkColumn.RECEIVER_ADDRESS), receiverPhone,
                serviceTypeId, null, paymentMode.get().getId(), shipmentType,
                null, invoiceValue, pieces, blankToNull(remarks), null, null,
                null, List.of(item), null, null, null, null, null, null, null, invoiceValue,
                eway, areaId, null, null, null, null, null, null, DeliveryType.DOOR, null,
                null, null, businessCustomerId, null,
                invoiceNumbers.isEmpty() ? null : String.join(", ", invoiceNumbers),
                null, null, null, null, gst, null, ctx.bookedAt(), ctx.onBehalfOfBranchId());
        return new Mapped(command, List.of());
    }

    // ------------------------------------------------------------------ cells

    private static String displayName(Customer c) {
        if (c.getCompanyName() != null && !c.getCompanyName().isBlank()) {
            return c.getCompanyName().trim();
        }
        return Stream.of(c.getFirstName(), c.getLastName()).filter(s -> s != null && !s.isBlank())
                .map(String::trim).collect(Collectors.joining(" "));
    }

    private static String phone(BulkRow row, BulkColumn column, List<BulkCellError> errors) {
        String value = row.get(column).replaceAll("[\\s-]", "");
        if (!value.isEmpty() && !value.matches("\\d{10}")) {
            errors.add(new BulkCellError(column.key(), column.header() + " must be 10 digits."));
        }
        return value;
    }

    private static String pincode(BulkRow row, BulkColumn column, List<BulkCellError> errors) {
        String value = row.get(column).replace(" ", "");
        if (!value.isEmpty() && !value.matches("\\d{6}")) {
            errors.add(new BulkCellError(column.key(), column.header() + " must be 6 digits."));
        }
        return value;
    }

    private static Integer pieces(BulkRow row, List<BulkCellError> errors) {
        String value = row.get(BulkColumn.PIECES);
        if (value.isEmpty()) {
            return null;
        }
        try {
            int n = new BigDecimal(value).intValueExact();
            if (n >= 1) {
                return n;
            }
        } catch (NumberFormatException | ArithmeticException ignored) {
            // reported below
        }
        errors.add(new BulkCellError(BulkColumn.PIECES.key(), "Pieces must be a whole number of at least 1."));
        return null;
    }

    private static BigDecimal positive(BulkRow row, BulkColumn column, List<BulkCellError> errors) {
        String value = row.get(column).replace(",", "");
        if (value.isEmpty()) {
            return null;
        }
        try {
            BigDecimal n = new BigDecimal(value);
            if (n.signum() > 0) {
                return n;
            }
        } catch (NumberFormatException ignored) {
            // reported below
        }
        errors.add(new BulkCellError(column.key(), column.header() + " must be more than 0."));
        return null;
    }

    private static LocalDate date(BulkRow row, List<BulkCellError> errors) {
        String value = row.get(BulkColumn.INVOICE_DATE);
        if (value.isEmpty()) {
            return null;
        }
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(value, f);
            } catch (DateTimeParseException ignored) {
                // try the next shape
            }
        }
        errors.add(new BulkCellError(BulkColumn.INVOICE_DATE.key(), "Invoice Date must be a date like 2026-12-19."));
        return null;
    }

    private static ShipmentType shipmentType(BulkRow row, List<BulkCellError> errors) {
        String value = row.get(BulkColumn.TYPE).toUpperCase(Locale.ROOT);
        if (value.isEmpty() || value.equals("PARCEL")) {
            return ShipmentType.NON_DOCUMENT;
        }
        if (value.equals("DOCUMENT")) {
            return ShipmentType.DOCUMENT;
        }
        errors.add(new BulkCellError(BulkColumn.TYPE.key(), "Type must be PARCEL or DOCUMENT."));
        return null;
    }

    private UUID serviceType(BulkRow row, UUID companyId, List<BulkCellError> errors) {
        String value = row.get(BulkColumn.SERVICE_TYPE);
        if (value.isEmpty()) {
            return null;
        }
        Optional<ServiceType> found = serviceTypes.findByCodeWithinCompany(value, companyId)
                .or(() -> serviceTypes.findByCompanyIdAndNameIgnoreCase(companyId, value).stream()
                        .filter(s -> s.getStatus() == null || s.getStatus().isUsable()).findFirst());
        if (found.isEmpty()) {
            errors.add(new BulkCellError(BulkColumn.SERVICE_TYPE.key(), "Unknown service type \"" + value + "\"."));
            return null;
        }
        return found.get().getId();
    }

    private UUID area(BulkRow row, String pincode, UUID companyId, List<BulkCellError> errors) {
        String value = row.get(BulkColumn.RECEIVER_AREA);
        if (value.isEmpty() || !pincode.matches("\\d{6}")) {
            return null;
        }
        Optional<UUID> areaId = pincodes.findByCodeWithinCompany(pincode, companyId)
                .map(p -> pincodeAreas.findByCompanyIdAndPincodeIdOrderByPrimaryDescCreatedAtAsc(companyId, p.getId()))
                .orElse(List.of()).stream()
                .map(PincodeArea::getAreaId)
                .map(id -> areas.findByIdWithinCompany(id, companyId))
                .flatMap(Optional::stream)
                .filter(a -> a.getName() != null && a.getName().trim().equalsIgnoreCase(value))
                .map(Area::getId)
                .findFirst();
        if (areaId.isEmpty()) {
            errors.add(new BulkCellError(BulkColumn.RECEIVER_AREA.key(),
                    "\"" + value + "\" is not an area of pincode " + pincode + "."));
            return null;
        }
        return areaId.get();
    }

    /** Quick Booking's {@code quickGstBlock}: every invoice, and party GSTINs; null when nothing given. */
    private static ShipmentGstCommand gst(List<String> invoiceNumbers, List<String> ewayNumbers, LocalDate invoiceDate,
                                          BigDecimal invoiceValue, String senderGstin, String receiverGstin) {
        BigDecimal perInvoice = invoiceNumbers.size() == 1 ? invoiceValue : null;
        List<ShipmentGstCommand.Invoice> invoices = new ArrayList<>();
        for (int i = 0; i < invoiceNumbers.size(); i++) {
            invoices.add(new ShipmentGstCommand.Invoice(invoiceNumbers.get(i), invoiceDate, perInvoice, null,
                    i < ewayNumbers.size() ? ewayNumbers.get(i) : null));
        }
        ShipmentGstCommand.Party consignor = senderGstin.isEmpty() ? null
                : new ShipmentGstCommand.Party(senderGstin.toUpperCase(Locale.ROOT), null, null);
        ShipmentGstCommand.Party consignee = receiverGstin.isEmpty() ? null
                : new ShipmentGstCommand.Party(receiverGstin.toUpperCase(Locale.ROOT), null, null);
        if (invoices.isEmpty() && consignor == null && consignee == null) {
            return null;
        }
        return new ShipmentGstCommand(invoices, consignor, consignee);
    }

    /** A required blank cell that also fails a format check is reported once. */
    private static List<BulkCellError> dedupe(List<BulkCellError> errors) {
        return errors.stream().distinct().toList();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
