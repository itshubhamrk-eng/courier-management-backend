package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.customerpricing.application.CustomerBoxRateExcelImportService.ImportResult;
import com.courier.modules.customerpricing.application.CustomerBoxRateExcelImportService.RowResult;
import com.courier.modules.customerpricing.domain.CustomerBoxRate;
import com.courier.modules.customerpricing.domain.CustomerBoxRateRepository;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.master.application.DistrictService;
import com.courier.modules.master.application.StateService;
import com.courier.shared.audit.application.AuditService;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Runs the import over the real box rate service, with a list standing in for its table. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerBoxRateExcelImportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID INDIVIDUAL = UUID.randomUUID();
    private static final UUID SOUTH_GOA = UUID.randomUUID();
    private static final UUID NORTH_GOA = UUID.randomUUID();
    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID KOLHAPUR = UUID.randomUUID();
    private static final UUID MUMBAI = UUID.randomUUID();

    private static final Object[] JOCKEY_HEADER =
            {"Sr. No.", "Location1", "Locality", "City", "Pin Code", "Rate Per Box"};

    private static final String RAW_LOCK_ERROR =
            "could not execute statement [Deadlock found] [update customer_box_rates set ...]; SQL [n/a]";

    @Mock CustomerBoxRateRepository repository;
    @Mock CustomerService customerService;
    @Mock DistrictLookupPort districtLookup;
    @Mock PincodeCoverageLookupPort pincodeLookup;
    @Mock DistrictService districtService;
    @Mock StateService stateService;
    @Mock AuditService auditService;

    private CustomerBoxRateExcelImportService importService;
    private final List<CustomerBoxRate> table = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        CustomerBoxRateService rates = new CustomerBoxRateServiceImpl(repository, customerService, districtLookup,
                districtService, stateService, auditService);
        importService = new CustomerBoxRateExcelImportService(rates, repository, pincodeLookup, districtLookup);
        stubCustomer(CUSTOMER, CustomerType.BUSINESS, "Jockey");
        stubCustomer(INDIVIDUAL, CustomerType.INDIVIDUAL, "Asha");
        stubDistrict(SOUTH_GOA, "South Goa");
        stubDistrict(NORTH_GOA, "North Goa");
        stubDistrict(PUNE, "Pune");
        stubDistrict(KOLHAPUR, "Kolhapur");
        stubDistrict(MUMBAI, "Mumbai");
        stubPincode("403601", SOUTH_GOA, "South Goa");
        stubPincode("403801", SOUTH_GOA, "South Goa");
        stubPincode("403206", NORTH_GOA, "North Goa");
        stubPincode("403521", NORTH_GOA, "North Goa");
        stubPincode("411001", PUNE, "Pune");

        when(repository.lockCustomer(any(), any())).thenReturn(Optional.of(new byte[16]));
        when(repository.saveAndFlush(any())).thenAnswer(i -> {
            CustomerBoxRate row = i.getArgument(0);
            if (!table.contains(row)) {
                table.add(row);
            }
            return row;
        });
        when(repository.lockByCustomerAndDistricts(any(), any(), any(), any())).thenAnswer(i -> matching(
                i.getArgument(1), i.getArgument(2), i.getArgument(3)).toList());
        when(repository.findByCustomerAndDistricts(any(), any(), any(), any())).thenAnswer(i -> matching(
                i.getArgument(1), i.getArgument(2), i.getArgument(3)).findFirst());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void jockeyShapedSheetImports() {
        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR, sheet(JOCKEY_HEADER,
                new Object[] {1, "Margao-Salcete ( Mens )", "Margao", " South Goa", 403601, 350},
                new Object[] {1, "Kadamba Plateau", "Panaji", "North Goa", 403206, 350},
                new Object[] {1, "Chogm Road", "Porvorim", "North Goa", 403521, 350}));

        assertThat(result.totalRows()).isEqualTo(3);
        assertThat(result.okDistricts()).isEqualTo(2);
        assertThat(result.failedRows()).isZero();
        assertThat(result.rows()).extracting(RowResult::rowNumber, RowResult::pincode, RowResult::districtName,
                        RowResult::status)
                .containsExactly(tuple(2, "403601", "South Goa", "CREATED"),
                        tuple(3, "403206", "North Goa", "CREATED"),
                        tuple(4, "403521", "North Goa", "CREATED"));
        assertThat(table).extracting(CustomerBoxRate::getDistrictId).containsExactlyInAnyOrder(SOUTH_GOA, NORTH_GOA);
        assertThat(table).allSatisfy(r -> assertThat(r.getRatePerBox()).isEqualByComparingTo("350"));
    }

    @Test
    void headersMatchInAnyCaseAndSpacingAndTextCellsResolve() {
        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR, sheet(
                new Object[] {" PIN ", "rate per box"},
                new Object[] {"403601.0", "₹ 1,350.00"}));

        assertThat(result.failedRows()).isZero();
        assertThat(table).singleElement()
                .satisfies(r -> assertThat(r.getRatePerBox()).isEqualByComparingTo("1350"));
    }

    @Test
    void displayFormatOfNumericCellsDoesNotMatter() {
        MultipartFile file = styled(sheet(new Object[] {"Pin Code", "Rate Per Box"},
                new Object[] {403601, 350}), "\"Rs.\" #,##0.00");

        assertThat(importService.importRates(CUSTOMER, KOLHAPUR, file).failedRows()).isZero();
        assertThat(table).singleElement()
                .satisfies(r -> assertThat(r.getRatePerBox()).isEqualByComparingTo("350"));
    }

    @Test
    void districtColumnWinsOverPinCode() {
        importService.importRates(CUSTOMER, KOLHAPUR, sheet(new Object[] {"District", "Pin Code", "Rate Per Box"},
                new Object[] {"pune", 403601, 400}));

        assertThat(table).singleElement().satisfies(r -> assertThat(r.getDistrictId()).isEqualTo(PUNE));
    }

    @Test
    void conflictingRatesInOneDistrictFailThatDistrictOnly() {
        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR, sheet(new Object[] {"Pin Code", "Rate Per Box"},
                new Object[] {403601, 250},
                new Object[] {403206, 300},
                new Object[] {403801, 300},
                new Object[] {403601, 250}));

        String message = "South Goa has different rates in this sheet: ₹250 (rows 2, 5), ₹300 (row 4). "
                + "Keep one rate per district.";
        assertThat(result.rows()).extracting(RowResult::rowNumber, RowResult::status, RowResult::message)
                .containsExactly(tuple(2, "ERROR", message), tuple(3, "CREATED", null),
                        tuple(4, "ERROR", message), tuple(5, "ERROR", message));
        assertThat(result.okDistricts()).isEqualTo(1);
        assertThat(result.failedRows()).isEqualTo(3);
        assertThat(table).singleElement().satisfies(r -> assertThat(r.getDistrictId()).isEqualTo(NORTH_GOA));
    }

    @Test
    void oneBadRowFailsItsWholeDistrict() {
        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR, sheet(new Object[] {"Pin Code", "Rate Per Box"},
                new Object[] {403601, "300/-"},
                new Object[] {403206, 300},
                new Object[] {403801, 250},
                new Object[] {403601, 250}));

        assertThat(result.rows()).extracting(RowResult::rowNumber, RowResult::status, RowResult::message)
                .containsExactly(tuple(2, "ERROR", "Rate Per Box must be a number."),
                        tuple(3, "CREATED", null),
                        tuple(4, "ERROR", "Fix row 2 first."),
                        tuple(5, "ERROR", "Fix row 2 first."));
        assertThat(result.okDistricts()).isEqualTo(1);
        assertThat(table).singleElement().satisfies(r -> assertThat(r.getDistrictId()).isEqualTo(NORTH_GOA));
    }

    @Test
    void goodRowsListEveryBadRowOfTheirDistrict() {
        ImportResult result = importService.preview(CUSTOMER, KOLHAPUR, sheet(new Object[] {"Pin Code", "Rate Per Box"},
                new Object[] {403601, 250},
                new Object[] {403601, "Rs 300/-"},
                new Object[] {403801, 0}));

        assertThat(result.rows().get(0).message()).isEqualTo("Fix rows 3, 4 first.");
        assertThat(result.okDistricts()).isZero();
    }

    @Test
    void nonNumericAndNonPositiveRatesGetDifferentMessages() {
        ImportResult result = importService.preview(CUSTOMER, KOLHAPUR, sheet(new Object[] {"Pin Code", "Rate Per Box"},
                new Object[] {403601, "Rs 300/-"},
                new Object[] {403206, -5},
                new Object[] {411001, 0}));

        assertThat(result.rows()).extracting(RowResult::message).containsExactly(
                "Rate Per Box must be a number.",
                "Rate per box must be greater than zero.",
                "Rate per box must be greater than zero.");
    }

    @Test
    void unknownPincodeIsRowError() {
        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR, sheet(new Object[] {"Pin Code", "Rate Per Box"},
                new Object[] {999999, 250},
                new Object[] {403601, 250}));

        assertThat(result.rows().get(0).status()).isEqualTo("ERROR");
        assertThat(result.rows().get(0).message()).isEqualTo("Pincode 999999 is not on file.");
        assertThat(table).hasSize(1);
    }

    @Test
    void badRowsEachGetTheirOwnMessage() {
        when(districtLookup.findDistrictByName("Twin")).thenThrow(new BusinessRuleException("ambiguous Twin"));
        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR, sheet(
                new Object[] {"District", "Pin Code", "Rate Per Box", "ODA Applicable", "ODA Charge"},
                new Object[] {"Atlantis", null, 250, null, null},
                new Object[] {null, null, 250, null, null},
                new Object[] {null, 403601, 0, null, null},
                new Object[] {null, 403601, null, null, null},
                new Object[] {null, 403601, "abc", null, null},
                new Object[] {null, 403601, 250, "maybe", null},
                new Object[] {null, 403601, 250, null, -5},
                new Object[] {"Twin", null, 250, null, null},
                new Object[] {null, null, null, null, null},
                new Object[] {null, 403601, 0.00001, null, null}));

        assertThat(result.rows()).extracting(RowResult::message).containsExactly(
                "District \"Atlantis\" is not on file.",
                "Enter a Pin Code or District.",
                "Rate per box must be greater than zero.",
                "Rate per box must be greater than zero.",
                "Rate Per Box must be a number.",
                "ODA Applicable must be Yes or No.",
                "ODA charge must be a number of zero or more.",
                "ambiguous Twin",
                "Rate per box must be greater than zero.");
        assertThat(result.totalRows()).isEqualTo(9);
        assertThat(table).isEmpty();
    }

    @Test
    void inactiveDistrictIsRejectedByPreviewAsByImport() {
        when(districtLookup.findDistrict(PUNE))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(PUNE, "PUN", "Pune", false)));
        when(pincodeLookup.findByPincode("411001")).thenReturn(Optional.of(coverage("411001", PUNE, "Pune", false)));
        MultipartFile file = sheet(new Object[] {"Pin Code", "Rate Per Box"}, new Object[] {411001, 250});

        assertThat(importService.preview(CUSTOMER, KOLHAPUR, file).rows()).extracting(RowResult::status)
                .containsExactly("ERROR");
        assertThat(importService.importRates(CUSTOMER, KOLHAPUR, file).rows()).extracting(RowResult::status)
                .containsExactly("ERROR");
        assertThat(table).isEmpty();
    }

    @Test
    void odaColumnsAreSavedAndBlankCellsKeepWhatIsOnFile() {
        Object[] header = {"Pin Code", "Rate Per Box", "ODA Applicable", "ODA Charge"};
        importService.importRates(CUSTOMER, KOLHAPUR, sheet(header,
                new Object[] {403601, 250, "No", 100},
                new Object[] {403801, 250, null, null}));
        importService.importRates(CUSTOMER, KOLHAPUR, sheet(header, new Object[] {403601, 260, null, null}));

        assertThat(table).singleElement().satisfies(r -> {
            assertThat(r.getRatePerBox()).isEqualByComparingTo("260");
            assertThat(r.isOdaApplicable()).isFalse();
            assertThat(r.getOdaCharge()).isEqualByComparingTo("100");
        });
    }

    @Test
    void differentOdaSettingsInOneDistrictFailThatDistrict() {
        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR, sheet(
                new Object[] {"Pin Code", "Rate Per Box", "ODA Applicable"},
                new Object[] {403601, 250, "Yes"},
                new Object[] {403801, 250, "No"}));

        assertThat(result.rows()).extracting(RowResult::message).containsOnly(
                "South Goa has different ODA settings in this sheet (rows 2, 3). Keep one per district.");
        assertThat(table).isEmpty();
    }

    @Test
    void reuploadUpdatesAndNeverDeletes() {
        CustomerBoxRate southGoa = existing(SOUTH_GOA, "250");
        CustomerBoxRate northGoa = existing(NORTH_GOA, "300");

        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR,
                sheet(new Object[] {"District", "Rate Per Box"}, new Object[] {"South Goa", 280}));

        assertThat(result.rows()).extracting(RowResult::status, RowResult::message)
                .containsExactly(tuple("UPDATED", null));
        assertThat(table).containsExactly(southGoa, northGoa);
        assertThat(southGoa.getRatePerBox()).isEqualByComparingTo("280");
        assertThat(northGoa.getRatePerBox()).isEqualByComparingTo("300");
        assertThat(northGoa.isDeleted()).isFalse();
    }

    @Test
    void inactiveRowTakesTheNewRateAndStaysInactive() {
        CustomerBoxRate row = existing(SOUTH_GOA, "250");
        row.deactivate();

        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR,
                sheet(new Object[] {"District", "Rate Per Box"}, new Object[] {"South Goa", 280}));

        assertThat(result.rows()).extracting(RowResult::status, RowResult::message)
                .containsExactly(tuple("UPDATED", "updated (inactive)"));
        assertThat(row.getRatePerBox()).isEqualByComparingTo("280");
        assertThat(row.isActive()).isFalse();
    }

    @Test
    void previewWritesNothing() {
        CustomerBoxRate row = existing(SOUTH_GOA, "250");

        ImportResult result = importService.preview(CUSTOMER, KOLHAPUR, sheet(new Object[] {"Pin Code", "Rate Per Box"},
                new Object[] {403601, 280},
                new Object[] {403206, 300}));

        assertThat(result.rows()).extracting(RowResult::status).containsExactly("OK", "OK");
        assertThat(result.okDistricts()).isEqualTo(2);
        assertThat(table).containsExactly(row);
        assertThat(row.getRatePerBox()).isEqualByComparingTo("250");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void lockFailureIsRetriedOnce() {
        doThrow(new CannotAcquireLockException("Deadlock found"))
                .doAnswer(i -> i.getArgument(0))
                .when(repository).saveAndFlush(any());

        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR,
                sheet(new Object[] {"Pin Code", "Rate Per Box"}, new Object[] {403601, 250}));

        assertThat(result.rows()).extracting(RowResult::status).containsExactly("CREATED");
        verify(repository, times(2)).saveAndFlush(any());
    }

    @Test
    void secondLockFailureFailsThatDistrictAndTheImportGoesOn() {
        doThrow(new CannotAcquireLockException(RAW_LOCK_ERROR))
                .doThrow(new CannotAcquireLockException(RAW_LOCK_ERROR))
                .doAnswer(i -> i.getArgument(0))
                .when(repository).saveAndFlush(any());

        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR, sheet(new Object[] {"Pin Code", "Rate Per Box"},
                new Object[] {403601, 250},
                new Object[] {403206, 300}));

        assertThat(result.rows()).extracting(RowResult::status, RowResult::message)
                .containsExactly(tuple("ERROR", "Could not save South Goa because it was being changed at "
                        + "the same time. Upload the sheet again."), tuple("CREATED", null));
        assertThat(result.rows()).extracting(RowResult::message).filteredOn(java.util.Objects::nonNull)
                .noneMatch(text -> text.contains("Deadlock") || text.contains("SQL"));
        assertThat(result.okDistricts()).isEqualTo(1);
        assertThat(result.failedRows()).isEqualTo(1);
    }

    @Test
    void missingRateColumnRejected() {
        MultipartFile file = sheet(new Object[] {"Pin Code", "City"}, new Object[] {403601, "Margao"});

        assertThatThrownBy(() -> importService.preview(CUSTOMER, KOLHAPUR, file))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The sheet needs a Rate Per Box column and a Pin Code or District column.");
    }

    @Test
    void individualCustomerAndUnreadableFileAreRefused() {
        MultipartFile file = sheet(new Object[] {"Pin Code", "Rate Per Box"}, new Object[] {403601, 250});

        assertThatThrownBy(() -> importService.preview(INDIVIDUAL, KOLHAPUR, file))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Box rates are for TBB customers; Asha is an individual customer.");
        assertThatThrownBy(() -> importService.preview(CUSTOMER, KOLHAPUR,
                new MockMultipartFile("file", "x.xlsx", null, "not excel".getBytes())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageStartingWith("Could not read the Excel file");
    }

    @Test
    void templateHasTheHeadersTheImportReads() throws IOException {
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(importService.template()))) {
            Row header = workbook.getSheetAt(0).getRow(0);
            assertThat(header).extracting(c -> c.getStringCellValue())
                    .containsExactly("District", "Pin Code", "Rate Per Box", "ODA Applicable", "ODA Charge");
        }
    }

    // ------------------------------------------------------------------ helpers

    private static org.assertj.core.groups.Tuple tuple(Object... values) {
        return org.assertj.core.groups.Tuple.tuple(values);
    }

    /** Like SQL: a null From district (= NULL) matches no row. */
    private java.util.stream.Stream<CustomerBoxRate> matching(UUID customer, UUID from, UUID to) {
        return table.stream().filter(r -> r.getCustomerId().equals(customer) && from != null
                && from.equals(r.getFromDistrictId()) && r.getDistrictId().equals(to));
    }

    /** From Kolhapur. */
    private CustomerBoxRate existing(UUID district, String rate) {
        return existing(KOLHAPUR, district, rate);
    }

    private CustomerBoxRate existing(UUID from, UUID district, String rate) {
        CustomerBoxRate row = CustomerBoxRate.builder().customerId(CUSTOMER).fromDistrictId(from).districtId(district)
                .ratePerBox(new BigDecimal(rate)).build();
        table.add(row);
        return row;
    }

    private void stubCustomer(UUID id, CustomerType type, String name) {
        Customer c = mock(Customer.class);
        when(c.getId()).thenReturn(id);
        when(c.getCustomerType()).thenReturn(type);
        when(c.displayName()).thenReturn(name);
        when(customerService.getById(id)).thenReturn(c);
    }

    private void stubDistrict(UUID id, String name) {
        Optional<DistrictLookupPort.DistrictRef> ref =
                Optional.of(new DistrictLookupPort.DistrictRef(id, name, name, true));
        when(districtLookup.findDistrict(id)).thenReturn(ref);
        when(districtLookup.findDistrictByName(org.mockito.ArgumentMatchers.argThat(
                n -> n != null && n.equalsIgnoreCase(name)))).thenReturn(ref);
    }

    private void stubPincode(String pin, UUID district, String name) {
        when(pincodeLookup.findByPincode(pin)).thenReturn(Optional.of(coverage(pin, district, name, true)));
    }

    private static PincodeCoverageLookupPort.CoverageRef coverage(String pin, UUID district, String name,
                                                                  boolean active) {
        return new PincodeCoverageLookupPort.CoverageRef(UUID.randomUUID(), pin, true, false, district, name, name,
                active, name, UUID.randomUUID());
    }

    /** First array is the header. Numbers become numeric cells, nulls are left empty. */
    private static MultipartFile sheet(Object[]... rows) {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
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
            return file(workbook);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MultipartFile styled(MultipartFile source, String format) {
        try (Workbook workbook = WorkbookFactory.create(source.getInputStream())) {
            var style = workbook.createCellStyle();
            style.setDataFormat(workbook.createDataFormat().getFormat(format));
            workbook.getSheetAt(0).forEach(row -> row.forEach(cell -> cell.setCellStyle(style)));
            return file(workbook);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MultipartFile file(Workbook workbook) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        workbook.write(out);
        return new MockMultipartFile("file", "rates.xlsx", null, out.toByteArray());
    }

    // ------------------------------------------------------------------ From district

    @Test
    void importSavesUnderChosenFromDistrict() {
        ImportResult result = importService.importRates(CUSTOMER, MUMBAI,
                sheet(new Object[] {"Pin Code", "Rate Per Box"}, new Object[] {403601, 250}));

        assertThat(result.rows()).extracting(RowResult::status).containsExactly("CREATED");
        assertThat(table).singleElement().satisfies(r -> {
            assertThat(r.getFromDistrictId()).isEqualTo(MUMBAI);
            assertThat(r.getDistrictId()).isEqualTo(SOUTH_GOA);
        });
    }

    @Test
    void previewRejectsUnknownFromDistrict() {
        UUID unknown = UUID.randomUUID();
        MultipartFile unreadable = new MockMultipartFile("file", "x.xlsx", null, "not excel".getBytes());

        // Checked before the file is read.
        assertThatThrownBy(() -> importService.preview(CUSTOMER, unknown, unreadable))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("From district is not on file.");
        assertThatThrownBy(() -> importService.importRates(CUSTOMER, unknown, unreadable))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("From district is not on file.");
        assertThatThrownBy(() -> importService.preview(CUSTOMER, null, unreadable))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A From district is required.");
        UUID closed = UUID.randomUUID();
        when(districtLookup.findDistrict(closed))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(closed, "OLD", "Old", false)));
        assertThatThrownBy(() -> importService.preview(CUSTOMER, closed, unreadable))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("District OLD is inactive and cannot be used as a From district.");
        assertThat(table).isEmpty();
    }

    @Test
    void reuploadForOtherFromDistrictDoesNotTouchFirst() {
        CustomerBoxRate fromKolhapur = existing(KOLHAPUR, SOUTH_GOA, "250");

        ImportResult preview = importService.preview(CUSTOMER, MUMBAI,
                sheet(new Object[] {"District", "Rate Per Box"}, new Object[] {"South Goa", 280}));
        ImportResult result = importService.importRates(CUSTOMER, MUMBAI,
                sheet(new Object[] {"District", "Rate Per Box"}, new Object[] {"South Goa", 280}));

        assertThat(preview.rows()).extracting(RowResult::status).containsExactly("OK");
        assertThat(result.rows()).extracting(RowResult::status).containsExactly("CREATED");
        assertThat(table).hasSize(2);
        assertThat(fromKolhapur.getRatePerBox()).isEqualByComparingTo("250");
        assertThat(table.get(1).getFromDistrictId()).isEqualTo(MUMBAI);
        assertThat(table.get(1).getRatePerBox()).isEqualByComparingTo("280");
    }

    @Test
    void legacyRowWithoutFromIsNotUpdatedByAnUpload() {
        CustomerBoxRate legacy = existing(null, SOUTH_GOA, "250");

        ImportResult result = importService.importRates(CUSTOMER, KOLHAPUR,
                sheet(new Object[] {"District", "Rate Per Box"}, new Object[] {"South Goa", 280}));

        assertThat(result.rows()).extracting(RowResult::status).containsExactly("CREATED");
        assertThat(legacy.getRatePerBox()).isEqualByComparingTo("250");
        assertThat(table).hasSize(2);
    }
}
