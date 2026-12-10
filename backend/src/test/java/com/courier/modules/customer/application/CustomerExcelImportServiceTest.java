package com.courier.modules.customer.application;

import com.courier.modules.customer.api.dto.CustomerImportRowResult;
import com.courier.modules.customer.api.dto.CustomerImportSummaryResponse;
import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.command.CustomerImportOptions;
import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerExcelImportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final String[] HEADER = {"Depot Code", "Depot GSTIN No.", "Depot Address_1", "City", "Pin Code", "State"};
    private static final CustomerImportOptions OPTIONS = new CustomerImportOptions(
            "Welmade Locking Systems Pvt. Ltd.", "welmade", "9876543210", CustomerPaymentMode.CREDIT, BillingFrequency.MONTHLY);

    @Mock private CustomerService customerService;
    @Mock private CustomerRepository repository;

    private CustomerExcelImportService service;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new CustomerExcelImportService(customerService, repository);
        when(repository.isCodeTaken(any(), any(), any())).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("every sheet is read; a later sheet's row replaces an earlier one for the same code")
    void laterSheetWins() throws IOException {
        MockMultipartFile file = workbook(Map.of(
                "Sheet1", new String[][]{
                        {"2701", "27AAACW1588J1ZY", "J61, MIDC, Bhosari, Pune", "Pune", "411026", "Maharashtra"},
                        {"2717", "27AAACW1588J1ZY", "BLOCK, J-52/6, MIDC, BHOSARI", "Pcmc", "411026", "Maharashtra"}},
                "OUR LOCATION", new String[][]{
                        {"2717", "27AAACW1588J1ZY", "Plot No A-54/55, H Block MIDC Pimpri", "Pcmc", "411018", "Maharashtra"}}),
                List.of("Sheet1", "OUR LOCATION"));

        CustomerImportSummaryResponse s = service.preview(file, OPTIONS);

        assertThat(s.totalLocations()).isEqualTo(2);
        Map<String, CustomerImportRowResult> rows = byCode(s);
        assertThat(rows.get("2717").source()).isEqualTo("OUR LOCATION #2");
        assertThat(rows.get("2717").message()).isEqualTo("Replaces Sheet1 #3");
        assertThat(rows.get("2717").pincode()).isEqualTo("411018");
        assertThat(rows.get("2701").message()).isNull();
        assertThat(rows.get("2701").outcome()).isEqualTo("WOULD_CREATE");
        assertThat(rows.get("2701").customerCode()).isEqualTo("WELMADE-2701");
        assertThat(rows.get("2701").customerName()).isEqualTo("Welmade Locking Systems Pvt. Ltd. - 2701 Pune");
        verify(customerService, never()).create(any());
    }

    @Test
    @DisplayName("import creates TBB customers sharing the given mobile, with the row as billing address")
    void commitCreatesBusinessCustomers() throws IOException {
        MockMultipartFile file = workbook(Map.of("Sheet1", new String[][]{
                {"3303", "33AAACW1588J1Z5", "New No.37, R.S.Puram, Coimbatore", "Coimbatore", "641002,", "Tamil Nadu"},
                {"2701", "27AAACW1588J1ZY", "J61, MIDC, Bhosari, Pune", "Pune", "411026", "Maharashtra"}}), List.of("Sheet1"));

        CustomerImportSummaryResponse s = service.commit(file, OPTIONS);

        assertThat(s.succeeded()).isEqualTo(2);
        ArgumentCaptor<CreateCustomerCommand> cmd = ArgumentCaptor.forClass(CreateCustomerCommand.class);
        verify(customerService, times(2)).create(cmd.capture());
        CreateCustomerCommand first = cmd.getAllValues().get(0);
        assertThat(first.customerCode()).isEqualTo("WELMADE-3303");
        assertThat(first.customerType()).isEqualTo(CustomerType.BUSINESS);
        assertThat(first.mobile()).isEqualTo("9876543210");
        assertThat(first.gstNumber()).isEqualTo("33AAACW1588J1Z5");
        assertThat(first.defaultPaymentMode()).isEqualTo(CustomerPaymentMode.CREDIT);
        assertThat(first.billingPincode()).isEqualTo("641002");  // trailing comma dropped
        assertThat(first.billingCity()).isEqualTo("Coimbatore");
        assertThat(cmd.getAllValues().get(1).mobile()).isEqualTo("9876543210");
    }

    @Test
    @DisplayName("a code already on file is skipped; bad rows fail alone")
    void skipsExistingAndReportsBadRows() throws IOException {
        when(repository.isCodeTaken(eq(COMPANY), eq("WELMADE-2701"), any())).thenReturn(true);
        MockMultipartFile file = workbook(Map.of("Sheet1", new String[][]{
                {"2701", "27AAACW1588J1ZY", "J61, MIDC, Bhosari, Pune", "Pune", "411026", "Maharashtra"},
                {"2702", "BADGSTIN", "Chakan", "Pune", "410510", "Maharashtra"},
                {"2703", "27AAACW1588J1ZY", "S196, MIDC", "Pune", "4110", "Maharashtra"},
                {"2703", "27AAACW1588J1ZY", "Duplicate", "Pune", "411026", "Maharashtra"},
                {"2704", "27AAACW1588J1ZY", "Gat No. 229", "Pune", "410510", "Maharashtra"}}), List.of("Sheet1"));

        CustomerImportSummaryResponse s = service.commit(file, OPTIONS);

        assertThat(s.skipped()).isEqualTo(1);
        assertThat(s.succeeded()).isEqualTo(1);
        assertThat(s.failed()).isEqualTo(3);
        List<String> messages = s.rows().stream().filter(r -> "ERROR".equals(r.outcome()))
                .map(CustomerImportRowResult::message).toList();
        assertThat(messages).anyMatch(m -> m.contains("GSTIN"))
                .anyMatch(m -> m.contains("not 6 digits"))
                .anyMatch(m -> m.contains("also on row"));
        verify(customerService, times(1)).create(any());
    }

    @Test
    @DisplayName("an address naming another pincode than the Pin Code column is flagged, not refused")
    void flagsPincodeMismatch() throws IOException {
        MockMultipartFile file = workbook(Map.of("OUR LOCATION", new String[][]{
                {"2717", "27AAACW1588J1ZY", "Plot No A-54/55, H Block MIDC Pimpri, Pune 411018", "Pcmc", "411026", "Maharashtra"},
                {"2718", "27AAACW1588J1ZY", "Plot 12, Bhosari, Pune 411 026", "Pune", "411026", "Maharashtra"}}),
                List.of("OUR LOCATION"));

        Map<String, CustomerImportRowResult> rows = byCode(service.preview(file, OPTIONS));

        assertThat(rows.get("2717").outcome()).isEqualTo("WOULD_CREATE");
        assertThat(rows.get("2717").message()).contains("address says 411018").contains("411026");
        assertThat(rows.get("2718").message()).isNull();
    }

    @Test
    @DisplayName("a sheet without code, address and pin code columns is ignored; none at all is refused")
    void sheetsWithoutColumns() throws IOException {
        MockMultipartFile notesOnly = workbook(Map.of("Notes", new String[][]{{"x"}}), List.of("Notes"),
                new String[]{"DepotSAPCode", "Updated Address"});

        assertThatThrownBy(() -> service.preview(notesOnly, OPTIONS))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Pin Code");
    }

    @Test
    @DisplayName("without a shared mobile or a Mobile column, rows fail with a clear reason")
    void needsAMobile() throws IOException {
        MockMultipartFile file = workbook(Map.of("Sheet1", new String[][]{
                {"2701", "27AAACW1588J1ZY", "J61, MIDC, Bhosari, Pune", "Pune", "411026", "Maharashtra"}}), List.of("Sheet1"));

        CustomerImportSummaryResponse s = service.preview(file, new CustomerImportOptions(
                "Welmade", "WELMADE", " ", null, null));

        assertThat(s.rows().get(0).outcome()).isEqualTo("ERROR");
        assertThat(s.rows().get(0).message()).contains("No mobile");
    }

    // ------------------------------------------------------------------ helpers

    private static Map<String, CustomerImportRowResult> byCode(CustomerImportSummaryResponse s) {
        return s.rows().stream().collect(Collectors.toMap(CustomerImportRowResult::locationCode, Function.identity()));
    }

    private static MockMultipartFile workbook(Map<String, String[][]> sheets, List<String> order) throws IOException {
        return workbook(sheets, order, HEADER);
    }

    private static MockMultipartFile workbook(Map<String, String[][]> sheets, List<String> order, String[] header)
            throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String name : order) {
                Sheet sheet = wb.createSheet(name);
                Row h = sheet.createRow(0);
                for (int c = 0; c < header.length; c++) h.createCell(c).setCellValue(header[c]);
                String[][] data = sheets.get(name);
                for (int r = 0; r < data.length; r++) {
                    Row row = sheet.createRow(r + 1);
                    for (int c = 0; c < data[r].length; c++) row.createCell(c).setCellValue(data[r][c]);
                }
            }
            wb.write(out);
            return new MockMultipartFile("file", "locations.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        }
    }
}
