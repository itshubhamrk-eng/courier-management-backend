package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.application.CpBoxRateExcelImportService.ImportResult;
import com.courier.modules.districtfreight.application.CpBoxRateExcelImportService.RowResult;
import com.courier.modules.districtfreight.application.CpBoxRateService.SaveCommand;
import com.courier.modules.districtfreight.application.CpBoxRateService.UpsertOutcome;
import com.courier.modules.districtfreight.domain.CpBoxRate;
import com.courier.modules.districtfreight.domain.CpBoxRateRepository;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CpBoxRateExcelImportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CP = UUID.randomUUID();
    private static final UUID KOLHAPUR = UUID.randomUUID();
    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID GOA = UUID.randomUUID();

    @Mock CpBoxRateService rateService;
    @Mock CpBoxRateRepository repository;
    @Mock PincodeCoverageLookupPort pincodeLookup;
    @Mock DistrictLookupPort districtLookup;

    private CpBoxRateExcelImportService importService;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        importService = new CpBoxRateExcelImportService(rateService, repository, pincodeLookup, districtLookup);
        stubDistrict(KOLHAPUR, "Kolhapur");
        stubDistrict(PUNE, "Pune");
        stubDistrict(GOA, "North Goa");
        stubPincode("411001", PUNE, "Pune");
        stubPincode("403206", GOA, "North Goa");
        when(rateService.upsert(any())).thenReturn(UpsertOutcome.CREATED);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void districtColumnWinsOverPin() {
        ImportResult result = importService.importRates(CP, sheet(new Object[] {"District", "Pin Code", "Rate Per Box"},
                new Object[] {"Kolhapur", 411001, 300}));

        assertThat(result.rows()).extracting(RowResult::districtName, RowResult::status)
                .containsExactly(tuple("Kolhapur", "CREATED"));
        assertThat(saved()).singleElement().satisfies(c -> {
            assertThat(c.branchId()).isEqualTo(CP);
            assertThat(c.districtId()).isEqualTo(KOLHAPUR);
            assertThat(c.ratePerBox()).isEqualByComparingTo("300");
            assertThat(c.odaApplicable()).isNull();
            assertThat(c.odaCharge()).isNull();
            assertThat(c.expectedVersion()).isNull();
        });
    }

    @Test
    void pinNotOnFileErrorsThatRowOnly() {
        ImportResult result = importService.importRates(CP, sheet(new Object[] {"Pin Code", "Rate Per Box"},
                new Object[] {999999, 300},
                new Object[] {411001, 300}));

        assertThat(result.totalRows()).isEqualTo(2);
        assertThat(result.failedRows()).isEqualTo(1);
        assertThat(result.okDistricts()).isEqualTo(1);
        assertThat(result.rows()).extracting(RowResult::status, RowResult::message).containsExactly(
                tuple("ERROR", "Pincode 999999 is not on file."), tuple("CREATED", null));
    }

    @Test
    void mixedRatesForOneDistrictRefuseThatDistrict() {
        ImportResult result = importService.importRates(CP, sheet(new Object[] {"District", "Rate Per Box"},
                new Object[] {"Pune", 300},
                new Object[] {"Pune", 350},
                new Object[] {"North Goa", 400}));

        String message = "Pune has different rates in this sheet: ₹300 (row 2), ₹350 (row 3). "
                + "Keep one rate per district.";
        assertThat(result.rows()).extracting(RowResult::status, RowResult::message)
                .containsExactly(tuple("ERROR", message), tuple("ERROR", message), tuple("CREATED", null));
        assertThat(result.okDistricts()).isEqualTo(1);
        assertThat(saved()).extracting(SaveCommand::districtId).containsExactly(GOA);
    }

    @Test
    void oneDistrictThatCannotBeSavedDoesNotStopTheOthers() {
        when(rateService.upsert(any()))
                .thenThrow(new BusinessRuleException("Not allowed."))
                .thenReturn(UpsertOutcome.UPDATED);

        ImportResult result = importService.importRates(CP, sheet(new Object[] {"District", "Rate Per Box"},
                new Object[] {"Pune", 300},
                new Object[] {"North Goa", 400}));

        assertThat(result.rows()).extracting(RowResult::status, RowResult::message)
                .containsExactly(tuple("ERROR", "Not allowed."), tuple("UPDATED", null));
    }

    @Test
    void previewWritesNothing() {
        CpBoxRate inactive = CpBoxRate.builder().branchId(CP).districtId(PUNE)
                .ratePerBox(new BigDecimal("250")).build();
        inactive.deactivate();
        when(repository.findByBranch(COMPANY, CP)).thenReturn(List.of(inactive));

        ImportResult result = importService.preview(CP, sheet(new Object[] {"District", "Rate Per Box"},
                new Object[] {"Pune", 300},
                new Object[] {"North Goa", 400}));

        assertThat(result.rows()).extracting(RowResult::status, RowResult::message)
                .containsExactly(tuple("OK", "updated (inactive)"), tuple("OK", null));
        verify(rateService, never()).upsert(any());
        // The import has no transaction, so the locking read must not be used.
        verify(repository, never()).findByBranchAndDistrict(any(), any(), any());
    }

    @Test
    void nonCpBranchIsRefused() {
        doThrow(new BusinessRuleException("Box rates are only for CP branches."))
                .when(rateService).requireBoxRateCp(CP);

        assertThatThrownBy(() -> importService.preview(CP, sheet(new Object[] {"District", "Rate Per Box"},
                new Object[] {"Pune", 300})))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Box rates are only for CP branches.");
    }

    @Test
    void templateHasTheHeadersTheImportReads() throws IOException {
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(importService.template()))) {
            assertThat(workbook.getSheetAt(0).getRow(0)).extracting(c -> c.getStringCellValue())
                    .containsExactly("District", "Pin Code", "Rate Per Box", "ODA Applicable", "ODA Charge");
        }
    }

    // ------------------------------------------------------------------ helpers

    private List<SaveCommand> saved() {
        ArgumentCaptor<SaveCommand> captor = ArgumentCaptor.forClass(SaveCommand.class);
        verify(rateService, org.mockito.Mockito.atLeastOnce()).upsert(captor.capture());
        return captor.getAllValues();
    }

    private void stubDistrict(UUID id, String name) {
        when(districtLookup.findDistrictByName(name))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(id, name, name, true)));
    }

    private void stubPincode(String pin, UUID district, String name) {
        when(pincodeLookup.findByPincode(pin)).thenReturn(Optional.of(new PincodeCoverageLookupPort.CoverageRef(
                UUID.randomUUID(), pin, true, false, district, name, name, true, name, UUID.randomUUID())));
    }

    /** First array is the header. Numbers become numeric cells. */
    private static MultipartFile sheet(Object[]... rows) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet();
            for (int r = 0; r < rows.length; r++) {
                Row row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    if (rows[r][c] instanceof Number n) {
                        row.createCell(c).setCellValue(n.doubleValue());
                    } else if (rows[r][c] != null) {
                        row.createCell(c).setCellValue(rows[r][c].toString());
                    }
                }
            }
            workbook.write(out);
            return new MockMultipartFile("file", "rates.xlsx", null, out.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
