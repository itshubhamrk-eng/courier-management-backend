package com.courier.modules.shipment.application.bulk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.master.domain.Area;
import com.courier.modules.master.domain.AreaRepository;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.master.domain.PincodeArea;
import com.courier.modules.master.domain.PincodeAreaRepository;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.ShipmentGstCommand;
import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BulkRowMapperTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID SERVICE_ID = UUID.randomUUID();
    private static final UUID PAID_ID = UUID.randomUUID();
    private static final UUID TBB_ID = UUID.randomUUID();

    @Mock private ServiceTypeRepository serviceTypes;
    @Mock private PaymentModeRepository paymentModes;
    @Mock private PincodeRepository pincodes;
    @Mock private PincodeAreaRepository pincodeAreas;
    @Mock private AreaRepository areas;
    @Mock private CustomerRepository customers;

    private BulkRowMapper mapper;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        mapper = new BulkRowMapper(serviceTypes, paymentModes, pincodes, pincodeAreas, areas, customers);
        ServiceType sfc = new ServiceType();
        sfc.setId(SERVICE_ID);
        sfc.setCode("SFC");
        sfc.setName("Surface Cargo");
        when(serviceTypes.findByCodeWithinCompany(anyString(), eq(COMPANY))).thenReturn(Optional.empty());
        when(serviceTypes.findByCodeWithinCompany("sfc", COMPANY)).thenReturn(Optional.of(sfc));
        when(serviceTypes.findByCompanyIdAndNameIgnoreCase(eq(COMPANY), anyString())).thenReturn(List.of());
        when(serviceTypes.findByCompanyIdAndNameIgnoreCase(COMPANY, "surface cargo")).thenReturn(List.of(sfc));
        when(paymentModes.findByCodeWithinCompany(anyString(), eq(COMPANY))).thenReturn(Optional.empty());
        when(paymentModes.findByCodeWithinCompany("PAID", COMPANY)).thenReturn(Optional.of(mode(PAID_ID, "PAID")));
        when(paymentModes.findByCodeWithinCompany("TBB", COMPANY)).thenReturn(Optional.of(mode(TBB_ID, "TBB")));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static PaymentMode mode(UUID id, String code) {
        PaymentMode m = new PaymentMode();
        m.setId(id);
        m.setCode(code);
        return m;
    }

    private static Map<String, String> cashCells() {
        Map<String, String> cells = new HashMap<>();
        cells.put("senderName", "Ravi Traders");
        cells.put("senderPhone", "9876543210");
        cells.put("senderAddress", "Shop 1, Pune");
        cells.put("senderPincode", "411001");
        cells.put("receiverName", "Asha Stores");
        cells.put("receiverPhone", "9123456789");
        cells.put("receiverAddress", "Lane 2, Mumbai");
        cells.put("receiverPincode", "400053");
        cells.put("serviceType", "sfc");
        cells.put("pieces", "3");
        cells.put("weightKg", "2.5");
        cells.put("invoiceValue", "1500");
        return cells;
    }

    private static BulkRow row(Map<String, String> cells) {
        return new BulkRow(2, cells);
    }

    private BulkRowMapper.BulkContext cash() {
        return mapper.context(BulkMode.CASH, BRANCH, null);
    }

    private Customer tbbCustomer(CustomerPaymentMode paymentMode) {
        Customer c = new Customer();
        c.setId(UUID.randomUUID());
        c.setCompanyId(COMPANY);
        c.setCustomerType(CustomerType.BUSINESS);
        c.setCompanyName("Welmade Locks");
        c.setMobile("9000000001");
        c.setBillingAddressLine1("Plot 4");
        c.setBillingCity("Pune");
        c.setBillingPincode("411019");
        c.setGstNumber("27AAACW1234F1Z5");
        c.setDefaultPaymentMode(paymentMode);
        when(customers.findByIdWithinCompany(c.getId(), COMPANY)).thenReturn(Optional.of(c));
        return c;
    }

    @Test
    void cashRowBuildsQuickBookingShapedCommand() {
        BulkRowMapper.Mapped mapped = mapper.map(row(cashCells()), cash(), false);

        assertThat(mapped.errors()).isEmpty();
        CreateShipmentCommand c = mapped.command();
        assertThat(c.bookingBranchId()).isEqualTo(BRANCH);
        assertThat(c.senderName()).isEqualTo("Ravi Traders");
        assertThat(c.senderContact()).isEqualTo("9876543210");
        assertThat(c.pickupPincode()).isEqualTo("411001");
        assertThat(c.deliveryPincode()).isEqualTo("400053");
        assertThat(c.paymentModeId()).isEqualTo(PAID_ID);
        assertThat(c.serviceTypeId()).isEqualTo(SERVICE_ID);
        assertThat(c.shipmentType()).isEqualTo(ShipmentType.NON_DOCUMENT);
        assertThat(c.items()).hasSize(1);
        assertThat(c.items().get(0).itemName()).isEqualTo("Parcel");
        assertThat(c.items().get(0).quantity()).isEqualTo(3);
        assertThat(c.items().get(0).weight()).isEqualByComparingTo("2.5");
        assertThat(c.items().get(0).declaredValue()).isEqualByComparingTo("1500");
        assertThat(c.numberOfPackages()).isEqualTo(3);
        assertThat(c.invoiceValue()).isEqualByComparingTo("1500");
        assertThat(c.declaredValue()).isEqualByComparingTo("1500");
        assertThat(c.deliveryType()).isEqualTo(DeliveryType.DOOR);
        assertThat(c.businessCustomerId()).isNull();
        assertThat(c.ewayBill()).isNull();
    }

    @Test
    void tbbRowTakesSenderAndPaymentModeFromCustomer() {
        Customer customer = tbbCustomer(CustomerPaymentMode.CREDIT);
        Map<String, String> cells = cashCells();
        cells.keySet().removeIf(k -> k.startsWith("sender"));

        BulkRowMapper.Mapped mapped = mapper.map(row(cells), mapper.context(BulkMode.TBB, BRANCH, customer.getId()), false);

        assertThat(mapped.errors()).isEmpty();
        CreateShipmentCommand c = mapped.command();
        assertThat(c.senderName()).isEqualTo("Welmade Locks");
        assertThat(c.senderAddress()).isEqualTo("Plot 4, Pune");
        assertThat(c.senderContact()).isEqualTo("9000000001");
        assertThat(c.pickupPincode()).isEqualTo("411019");
        assertThat(c.paymentModeId()).isEqualTo(TBB_ID);
        assertThat(c.businessCustomerId()).isEqualTo(customer.getId());
        assertThat(c.gst().consignor().gstin()).isEqualTo("27AAACW1234F1Z5");
    }

    @Test
    void serviceTypeMatchesCodeOrName() {
        Map<String, String> byName = cashCells();
        byName.put("serviceType", "surface cargo");

        assertThat(mapper.map(row(cashCells()), cash(), false).command().serviceTypeId()).isEqualTo(SERVICE_ID);
        assertThat(mapper.map(row(byName), cash(), false).command().serviceTypeId()).isEqualTo(SERVICE_ID);
    }

    @Test
    void unknownServiceTypeIsCellError() {
        Map<String, String> cells = cashCells();
        cells.put("serviceType", "Rocket");

        BulkRowMapper.Mapped mapped = mapper.map(row(cells), cash(), false);

        assertThat(mapped.command()).isNull();
        assertThat(mapped.errors()).containsExactly(new BulkCellError("serviceType", "Unknown service type \"Rocket\"."));
    }

    @Test
    void unknownAreaIsCellError() {
        Pincode pin = new Pincode();
        pin.setId(UUID.randomUUID());
        pin.setCode("400053");
        when(pincodes.findByCodeWithinCompany("400053", COMPANY)).thenReturn(Optional.of(pin));
        Area andheri = new Area();
        andheri.setId(UUID.randomUUID());
        andheri.setName("Andheri");
        PincodeArea link = new PincodeArea();
        link.setAreaId(andheri.getId());
        when(pincodeAreas.findByCompanyIdAndPincodeIdOrderByPrimaryDescCreatedAtAsc(COMPANY, pin.getId()))
                .thenReturn(List.of(link));
        when(areas.findByIdWithinCompany(andheri.getId(), COMPANY)).thenReturn(Optional.of(andheri));

        Map<String, String> good = cashCells();
        good.put("receiverArea", "ANDHERI");
        assertThat(mapper.map(row(good), cash(), false).command().destinationAreaId()).isEqualTo(andheri.getId());

        Map<String, String> bad = cashCells();
        bad.put("receiverArea", "Bandra");
        assertThat(mapper.map(row(bad), cash(), false).errors())
                .containsExactly(new BulkCellError("receiverArea", "\"Bandra\" is not an area of pincode 400053."));
    }

    @Test
    void requiredAndFormatErrorsAllReportedAtOnce() {
        Map<String, String> cells = cashCells();
        cells.remove("receiverName");
        cells.put("receiverPhone", "912345678");
        cells.put("pieces", "0");

        BulkRowMapper.Mapped mapped = mapper.map(row(cells), cash(), false);

        assertThat(mapped.command()).isNull();
        assertThat(mapped.errors()).containsExactlyInAnyOrder(
                new BulkCellError("receiverName", "Receiver Name is required."),
                new BulkCellError("receiverPhone", "Receiver Phone must be 10 digits."),
                new BulkCellError("pieces", "Pieces must be a whole number of at least 1."));
    }

    @Test
    void ewayBillRuleAboveThreshold() {
        BulkRowMapper.Mapped none = mapper.map(row(cashCells()), cash(), true);
        assertThat(none.errors()).containsExactly(new BulkCellError("ewayBillNo",
                "E-Way Bill needed: enter the 12 or 14 digit E-Way Bill No, or Invoice No, Invoice Date and HSN Code."));

        Map<String, String> withNumber = cashCells();
        withNumber.put("ewayBillNo", "123456789012");
        BulkRowMapper.Mapped numbered = mapper.map(row(withNumber), cash(), true);
        assertThat(numbered.errors()).isEmpty();
        assertThat(numbered.command().ewayBill().ewayBillNumber()).isEqualTo("123456789012");

        // Numbers issued from 1 January 2027 have 14 digits.
        withNumber.put("ewayBillNo", "12345678901234");
        BulkRowMapper.Mapped longer = mapper.map(row(withNumber), cash(), true);
        assertThat(longer.errors()).isEmpty();
        assertThat(longer.command().ewayBill().ewayBillNumber()).isEqualTo("12345678901234");

        Map<String, String> partA = cashCells();
        partA.put("invoiceNo", "INV-7");
        partA.put("invoiceDate", "19/12/2026");
        partA.put("hsnCode", "8471");
        BulkRowMapper.Mapped later = mapper.map(row(partA), cash(), true);
        assertThat(later.errors()).isEmpty();
        assertThat(later.command().ewayBill().invoiceNumber()).isEqualTo("INV-7");
        assertThat(later.command().items().get(0).hsnCode()).isEqualTo("8471");

        for (String wrong : List.of("12345", "1234567890123", "123456789012345", "12345678901A")) {
            Map<String, String> wrongNumber = cashCells();
            wrongNumber.put("ewayBillNo", wrong);
            assertThat(mapper.map(row(wrongNumber), cash(), true).errors()).as(wrong)
                    .containsExactly(new BulkCellError("ewayBillNo", "An E-Way Bill number is 12 or 14 digits."));
        }
    }

    @Test
    void ewayBillNoPerInvoiceInTheSameOrder() {
        Map<String, String> cells = cashCells();
        cells.put("invoiceNo", "A1, A2");
        cells.put("ewayBillNo", "331000123456, 33100012345678");

        CreateShipmentCommand c = mapper.map(row(cells), cash(), false).command();

        assertThat(c.gst().invoices()).extracting(i -> i.ewayBillNumber())
                .containsExactly("331000123456", "33100012345678");

        // Fewer numbers than invoices: the rest are blank.
        cells.put("ewayBillNo", "331000123456");
        assertThat(mapper.map(row(cells), cash(), false).command().gst().invoices())
                .extracting(i -> i.ewayBillNumber()).containsExactly("331000123456", null);

        // The first number is also the shipment's own E-Way Bill number.
        cells.put("invoiceDate", "2026-12-19");
        cells.put("ewayBillNo", "331000123456, 33100012345678");
        assertThat(mapper.map(row(cells), cash(), true).command().ewayBill().ewayBillNumber())
                .isEqualTo("331000123456");
    }

    @Test
    void singleInvoiceCarriesTheRowValueAndItsNumber() {
        Map<String, String> cells = cashCells();
        cells.put("invoiceNo", "INV-001");
        cells.put("invoiceValue", "62000");
        cells.put("ewayBillNo", "331000123456");

        ShipmentGstCommand.Invoice invoice = mapper.map(row(cells), cash(), false).command().gst().invoices().get(0);

        assertThat(invoice.invoiceValue()).isEqualByComparingTo("62000");
        assertThat(invoice.ewayBillNumber()).isEqualTo("331000123456");
    }

    @Test
    void moreEwayNumbersThanInvoicesRefused() {
        Map<String, String> cells = cashCells();
        cells.put("invoiceNo", "A1");
        cells.put("ewayBillNo", "331000123456, 331000123457");

        assertThat(mapper.map(row(cells), cash(), false).errors()).containsExactly(new BulkCellError("ewayBillNo",
                "There are 2 E-Way Bill numbers but 1 Invoice No: give one E-Way Bill No per invoice, in the same order."));
    }

    @Test
    void wrongEwayNumberRefusedBelowTheLimitToo() {
        Map<String, String> cells = cashCells();
        cells.put("invoiceNo", "A1");
        cells.put("ewayBillNo", "12345");

        assertThat(mapper.map(row(cells), cash(), false).errors())
                .containsExactly(new BulkCellError("ewayBillNo", "An E-Way Bill number is 12 or 14 digits."));
    }

    @Test
    void ewayBillNoColumnSitsBesideTheInvoiceColumns() {
        List<BulkColumn> columns = BulkColumn.forMode(BulkMode.CASH);
        assertThat(columns.indexOf(BulkColumn.EWAY_BILL_NO)).isEqualTo(columns.indexOf(BulkColumn.INVOICE_VALUE) + 1);
    }

    @Test
    void tbbWithoutCustomerRefused() {
        assertThatThrownBy(() -> mapper.context(BulkMode.TBB, BRANCH, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Pick the TBB customer to book for.");
    }

    @Test
    void missingPaymentModeIsRowError() {
        when(paymentModes.findByCodeWithinCompany("PAID", COMPANY)).thenReturn(Optional.empty());

        BulkRowMapper.Mapped mapped = mapper.map(row(cashCells()), cash(), false);

        assertThat(mapped.command()).isNull();
        assertThat(mapped.errors()).containsExactly(new BulkCellError(null, "No payment mode with code PAID is set up."));
    }

    @Test
    void severalInvoicesShareTheDateAndOnlyASingleInvoiceCarriesTheValue() {
        Map<String, String> cells = cashCells();
        cells.put("invoiceNo", "A1, A2");
        cells.put("invoiceDate", "2026-12-19");

        CreateShipmentCommand c = mapper.map(row(cells), cash(), false).command();

        assertThat(c.gst().invoices()).extracting(i -> i.invoiceNumber()).containsExactly("A1", "A2");
        assertThat(c.gst().invoices()).allSatisfy(i -> assertThat(i.invoiceValue()).isNull());
        assertThat(c.invoiceNumber()).isEqualTo("A1, A2");
        assertThat(c.items().get(0).declaredValue()).isEqualByComparingTo(new BigDecimal("1500"));
    }

    @Test
    void bookedAtFromContextGoesOnTheCommand() {
        BulkRowMapper.Mapped mapped = mapper.map(row(cashCells()),
                mapper.context(BulkMode.CASH, BRANCH, null, com.courier.modules.shipment.domain.BookedAt.CUSTOMER), false);

        assertThat(mapped.errors()).isEmpty();
        assertThat(mapped.command().bookedAt()).isEqualTo(com.courier.modules.shipment.domain.BookedAt.CUSTOMER);
    }

    @Test
    void onBehalfOfBranchFromContextGoesOnEveryCommand() {
        UUID cp = UUID.randomUUID();
        BulkRowMapper.Mapped mapped = mapper.map(row(cashCells()),
                mapper.context(BulkMode.CASH, BRANCH, null, null, cp), false);

        assertThat(mapped.errors()).isEmpty();
        assertThat(mapped.command().bookingBranchId()).isEqualTo(BRANCH);
        assertThat(mapped.command().onBehalfOfBranchId()).isEqualTo(cp);
        assertThat(mapper.map(row(cashCells()), cash(), false).command().onBehalfOfBranchId()).isNull();
    }

    @Test
    void bookedAtDefaultsToHub() {
        assertThat(mapper.map(row(cashCells()), cash(), false).command().bookedAt())
                .isEqualTo(com.courier.modules.shipment.domain.BookedAt.HUB);
        assertThat(mapper.context(BulkMode.CASH, BRANCH, null, null).bookedAt())
                .isEqualTo(com.courier.modules.shipment.domain.BookedAt.HUB);
    }
}
