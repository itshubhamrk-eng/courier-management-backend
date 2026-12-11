package com.courier.modules.customer.application;

import com.courier.modules.customer.api.dto.CustomerImportSummaryResponse;
import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;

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
class CustomerBulkExcelImportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();

    @Mock private CustomerService customerService;
    @Mock private CustomerRepository repository;

    private CustomerBulkExcelImportService service;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new CustomerBulkExcelImportService(customerService, repository);
        when(repository.isCodeTaken(any(), any(), any())).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    /** Fills the real template's Customers sheet, so the template and the reader stay in step. */
    private MockMultipartFile filledTemplate(String[]... rows) throws IOException {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(service.template()));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.getSheet("Customers");
            for (int r = 0; r < rows.length; r++) {
                Row row = sheet.createRow(r + 1);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            wb.write(out);
            return new MockMultipartFile("file", "c.xlsx", null, out.toByteArray());
        }
    }

    // Code, Company, Contact, Mobile, Alt, Email, GSTIN, PAN, Payment, Billing, Address, Line2, City, State, Pin
    private static String[] good(String code, String mobile) {
        return new String[]{code, "Shree Traders Pvt. Ltd.", "Ramesh Kadam", mobile, "", "a@shree.in",
                "27ABCDE1234F1Z5", "ABCDE1234F", "", "fifteen days", "Shop 12, Market Yard", "", "Pune",
                "Maharashtra", "411037"};
    }

    @Test
    @DisplayName("template has the Customers sheet with every column, required ones marked *")
    void template() throws IOException {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(service.template()))) {
            Row h = wb.getSheet("Customers").getRow(0);
            assertThat(h.getCell(0).getStringCellValue()).isEqualTo("Customer Code");
            assertThat(h.getCell(1).getStringCellValue()).isEqualTo("Company Name *");
            assertThat(h.getLastCellNum()).isEqualTo((short) CustomerBulkExcelImportService.COLUMNS.size());
            assertThat(wb.getSheet("Instructions")).isNotNull();
        }
    }

    @Test
    @DisplayName("each complete row becomes a TBB customer with every detail from the sheet")
    void createsFromSheet() throws IOException {
        CustomerImportSummaryResponse r = service.commit(filledTemplate(good("SHREE-PUNE", "+91 98765 43210")));

        assertThat(r.succeeded()).isEqualTo(1);
        ArgumentCaptor<CreateCustomerCommand> cmd = ArgumentCaptor.forClass(CreateCustomerCommand.class);
        verify(customerService).create(cmd.capture());
        CreateCustomerCommand c = cmd.getValue();
        assertThat(c.customerCode()).isEqualTo("SHREE-PUNE");
        assertThat(c.customerType()).isEqualTo(CustomerType.BUSINESS);
        assertThat(c.companyName()).isEqualTo("Shree Traders Pvt. Ltd.");
        assertThat(c.firstName()).isEqualTo("Ramesh");
        assertThat(c.lastName()).isEqualTo("Kadam");
        assertThat(c.mobile()).isEqualTo("9876543210");
        assertThat(c.gstNumber()).isEqualTo("27ABCDE1234F1Z5");
        assertThat(c.defaultPaymentMode()).isEqualTo(CustomerPaymentMode.CREDIT);
        assertThat(c.billingFrequency()).isEqualTo(BillingFrequency.FIFTEEN_DAYS);
        assertThat(c.billingCity()).isEqualTo("Pune");
        assertThat(c.billingPincode()).isEqualTo("411037");
    }

    @Test
    @DisplayName("bad rows are errors with the reason; good rows still go in; preview writes nothing")
    void rowErrors() throws IOException {
        String[] badMobile = good("A-1", "98765");
        String[] badGst = good("A-2", "9876543211");
        badGst[6] = "27ABC";
        String[] noCity = good("A-3", "9876543212");
        noCity[12] = "";

        CustomerImportSummaryResponse r = service.preview(filledTemplate(good("A-0", "9876543213"), badMobile, badGst, noCity));

        assertThat(r.succeeded()).isEqualTo(1);
        assertThat(r.failed()).isEqualTo(3);
        assertThat(r.rows().get(1).message()).contains("10-digit");
        assertThat(r.rows().get(2).message()).contains("GSTIN");
        assertThat(r.rows().get(3).message()).isEqualTo("City is blank");
        verify(customerService, never()).create(any());
    }

    @Test
    @DisplayName("a code already on file is skipped; the same code twice in the sheet is an error")
    void duplicates() throws IOException {
        when(repository.isCodeTaken(eq(COMPANY), eq("OLD-1"), any())).thenReturn(true);
        CustomerImportSummaryResponse r = service.commit(filledTemplate(
                good("OLD-1", "9876543210"), good("NEW-1", "9876543211"), good("new-1", "9876543212")));

        assertThat(r.skipped()).isEqualTo(1);
        assertThat(r.succeeded()).isEqualTo(1);
        assertThat(r.rows().get(2).message()).contains("also on row");
        verify(customerService, times(1)).create(any());
    }

    @Test
    @DisplayName("a sheet without the template's columns is refused with what is missing")
    void missingColumns() throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Row h = wb.createSheet("Customers").createRow(0);
            h.createCell(0).setCellValue("Company Name");
            h.createCell(1).setCellValue("Mobile");
            h.createCell(2).setCellValue("GSTIN");
            wb.write(out);
            MockMultipartFile file = new MockMultipartFile("file", "x.xlsx", null, out.toByteArray());
            assertThatThrownBy(() -> service.preview(file))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("Missing column(s): Contact Person");
        }
    }

    @org.junit.jupiter.api.Test
    void cftCellParsesKgPerCubicFoot() {
        org.assertj.core.api.Assertions.assertThat(CustomerBulkExcelImportService.cft("6")).isEqualByComparingTo("6.00");
        org.assertj.core.api.Assertions.assertThat(CustomerBulkExcelImportService.cft(" 7.5 ")).isEqualByComparingTo("7.50");
        org.assertj.core.api.Assertions.assertThat(CustomerBulkExcelImportService.cft("0")).isNull();
        org.assertj.core.api.Assertions.assertThat(CustomerBulkExcelImportService.cft("abc")).isNull();
        org.assertj.core.api.Assertions.assertThat(CustomerBulkExcelImportService.cft("150")).isNull();
    }
}
