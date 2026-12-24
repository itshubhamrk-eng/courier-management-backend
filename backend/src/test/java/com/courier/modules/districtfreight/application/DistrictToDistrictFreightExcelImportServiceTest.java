package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.api.dto.ImportSummaryResponse;
import com.courier.modules.districtfreight.api.dto.SaveDistrictToDistrictFreightRequest;
import com.courier.modules.districtfreight.domain.DistrictFreightStatus;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreight;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreightRepository;
import com.courier.modules.master.domain.District;
import com.courier.modules.master.domain.DistrictRepository;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.StateRepository;
import com.courier.modules.master.infrastructure.MasterDistrictFreightDistrictDirectory;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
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
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DistrictToDistrictFreightExcelImportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID SATARA = UUID.randomUUID();
    private static final UUID GOA = UUID.randomUUID();

    @Mock private DistrictToDistrictFreightRepository repository;
    @Mock private DistrictToDistrictFreightService service;
    @Mock private DistrictLookupPort districtLookup;

    private DistrictToDistrictFreightExcelImportService importService;

    @BeforeEach
    void setUp() {
        importService = new DistrictToDistrictFreightExcelImportService(repository, service, districtLookup);
        CompanyContext.setCompanyId(COMPANY);
        when(districtLookup.findDistrictByName("PUNE"))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(PUNE, "PUNE", "Pune", true)));
        when(districtLookup.findDistrictByName("SATARA"))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(SATARA, "SATARA", "Satara", true)));
        when(districtLookup.findStateByName("GOA"))
                .thenReturn(Optional.of(new DistrictLookupPort.StateRef(GOA, "GA", "Goa", true)));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static Object[] row(String from, String to) {
        return new Object[]{from, to, 10, 8, 7.5, 6, 5.5, 5};
    }

    private MockMultipartFile sheet(Object[]... rows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet();
            Row header = sheet.createRow(0);
            List<String> headers = List.of("From District", "To District", "1KG TO 15 KG", "16 KG TO 50KG",
                    "51 KG TO  KG 100", "101 KG TO 1000 KG", "1001 KG TO 1500 KG", "1501 KG TO 2000KG");
            for (int i = 0; i < headers.size(); i++) {
                header.createCell(i).setCellValue(headers.get(i));
            }
            int r = 1;
            for (Object[] cells : rows) {
                Row row = sheet.createRow(r++);
                for (int c = 0; c < cells.length; c++) {
                    if (cells[c] instanceof Number n) {
                        row.createCell(c).setCellValue(n.doubleValue());
                    } else if (cells[c] != null) {
                        row.createCell(c).setCellValue((String) cells[c]);
                    }
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            return new MockMultipartFile("file", "d2d.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        }
    }

    private ArgumentCaptor<SaveDistrictToDistrictFreightRequest> requestCaptor() {
        return ArgumentCaptor.forClass(SaveDistrictToDistrictFreightRequest.class);
    }

    @Test
    void upsertsExistingPair() throws IOException {
        DistrictToDistrictFreight existing = new DistrictToDistrictFreight();
        existing.setId(UUID.randomUUID());
        existing.setOdaApplicable(false);
        existing.setOdaCharge(new java.math.BigDecimal("100"));
        existing.setStatus(DistrictFreightStatus.INACTIVE);
        existing.setVersion(4L);
        when(repository.findByCompanyIdAndFromDistrictIdAndToDistrictId(COMPANY, PUNE, SATARA))
                .thenReturn(Optional.of(existing));

        ImportSummaryResponse result = importService.commit(sheet(row("PUNE", "SATARA")));

        assertThat(result.rows()).extracting("outcome").containsExactly("UPDATED");
        var captor = requestCaptor();
        verify(service).update(eq(existing.getId()), captor.capture());
        assertThat(captor.getValue().rate1To15()).isEqualByComparingTo("10");
        assertThat(captor.getValue().odaApplicable()).isFalse();
        assertThat(captor.getValue().odaCharge()).isEqualByComparingTo("100");
        assertThat(captor.getValue().status()).isEqualTo(DistrictFreightStatus.INACTIVE);
        assertThat(captor.getValue().version()).isEqualTo(4L);
        verify(service, never()).create(any());
    }

    @Test
    void toColumnFallsBackToStateName() throws IOException {
        ImportSummaryResponse result = importService.commit(sheet(row("PUNE", "GOA")));

        assertThat(result.rows()).extracting("outcome").containsExactly("CREATED");
        assertThat(result.rows()).extracting("state").containsExactly("GOA");
        var captor = requestCaptor();
        verify(service).create(captor.capture());
        assertThat(captor.getValue().toStateId()).isEqualTo(GOA);
        assertThat(captor.getValue().toDistrictId()).isNull();
    }

    @Test
    void pairRepeatedInFileIsErrorAndNotApplied() throws IOException {
        ImportSummaryResponse result = importService.commit(sheet(row("PUNE", "SATARA"), row("PUNE", "SATARA")));

        assertThat(result.rows()).extracting("outcome").containsExactly("CREATED", "ERROR");
        assertThat(result.rows().get(1).message()).contains("Duplicate").contains("Pune").contains("Satara");
        verify(service, times(1)).create(any());
    }

    @Test
    void unknownFromDistrictIsRowError() throws IOException {
        ImportSummaryResponse result = importService.preview(sheet(row("ATLANTIS", "SATARA"), row("PUNE", "SATARA")));

        assertThat(result.rows()).extracting("outcome").containsExactly("ERROR", "WOULD_CREATE");
        assertThat(result.rows().get(0).message()).contains("No district matches \"ATLANTIS\"");
    }

    @Test
    void unknownDestinationAndBlankDestinationAreRowErrors() throws IOException {
        ImportSummaryResponse result = importService.preview(sheet(row("PUNE", "ATLANTIS"), row("PUNE", null)));

        assertThat(result.failed()).isEqualTo(2);
        assertThat(result.rows().get(0).message()).contains("No district or state matches");
    }

    @Test
    void deletedPairIsRowErrorInPreviewAndCommit() throws IOException {
        when(repository.isDistrictPairTaken(COMPANY, PUNE, SATARA, null)).thenReturn(true);

        assertThat(importService.preview(sheet(row("PUNE", "SATARA"))).rows())
                .extracting("outcome").containsExactly("ERROR");
        assertThat(importService.commit(sheet(row("PUNE", "SATARA"))).rows())
                .extracting("outcome").containsExactly("ERROR");
        verify(service, never()).create(any());
    }

    @Test
    void badRateIsRowErrorNotSilentlySkipped() throws IOException {
        ImportSummaryResponse result = importService.commit(sheet(
                new Object[]{"PUNE", "SATARA", 10, null, 7.5, 6, 5.5, 5},
                new Object[]{"PUNE", "GOA", 10, 8, "abc", 6, 5.5, 5},
                new Object[]{"PUNE", "SATARA", 10, 8, 7.5, -6, 5.5, 5},
                new Object[]{"PUNE", "SATARA"},
                new Object[]{"From District", "To District", "1KG TO 15 KG", "16 KG TO 50KG"},
                row("SATARA", "PUNE")));

        assertThat(result.rows()).extracting("outcome")
                .containsExactly("ERROR", "ERROR", "ERROR", "ERROR", "CREATED");
        assertThat(result.rows()).extracting("message").containsExactly(
                "Rate for 16-50 KG is missing or not a valid number.",
                "Rate for 51-100 KG is missing or not a valid number.",
                "Rate for 101-1000 KG is missing or not a valid number.",
                "Rate for 1-15 KG is missing or not a valid number.",
                null);
        assertThat(result.totalDataRows()).isEqualTo(5);
        assertThat(result.failed()).isEqualTo(4);
        verify(service, times(1)).create(any());
    }

    @Test
    void ambiguousDistrictNameIsRowError() throws IOException {
        DistrictRepository districts = mock(DistrictRepository.class);
        when(districts.findByCompanyIdAndNameIgnoreCase(eq(GlobalMasters.PLATFORM_COMPANY_ID), any()))
                .thenAnswer(call -> {
                    String name = call.getArgument(1);
                    if ("AURANGABAD".equals(name)) {
                        throw new IncorrectResultSizeDataAccessException(1, 2);
                    }
                    District district = new District();
                    district.setId("PUNE".equals(name) ? PUNE : SATARA);
                    district.setName(name);
                    return Optional.of(district);
                });
        var withRealLookup = new DistrictToDistrictFreightExcelImportService(repository, service,
                new MasterDistrictFreightDistrictDirectory(districts, mock(StateRepository.class)));

        ImportSummaryResponse result = withRealLookup.commit(sheet(
                row("PUNE", "SATARA"), row("AURANGABAD", "PUNE"), row("PUNE", "AURANGABAD"),
                new Object[]{"AURANGABAD", "PUNE"}, row("SATARA", "PUNE")));

        assertThat(result.rows()).extracting("outcome")
                .containsExactly("CREATED", "ERROR", "ERROR", "ERROR", "CREATED");
        String ambiguous = "District name AURANGABAD matches more than one district "
                + "\u2014 rename or use a unique name";
        assertThat(result.rows().get(1).message()).isEqualTo(ambiguous);
        assertThat(result.rows().get(2).message()).isEqualTo(ambiguous);
    }

    /** Preview runs in one transaction; a refused lookup must not mark it rollback-only. */
    @Test
    void refusedLookupDoesNotPoisonPreviewTransaction() throws NoSuchMethodException {
        var attribute = new AnnotationTransactionAttributeSource().getTransactionAttribute(
                MasterDistrictFreightDistrictDirectory.class.getMethod("findDistrictByName", String.class),
                MasterDistrictFreightDistrictDirectory.class);

        assertThat(attribute.rollbackOn(new BusinessRuleException("ambiguous"))).isFalse();
    }

    @Test
    void duplicateResourceIsRowError() throws IOException {
        when(service.create(any()))
                .thenThrow(new DuplicateResourceException("A rate for this pair already exists."))
                .thenReturn(null);

        ImportSummaryResponse result = importService.commit(sheet(row("PUNE", "SATARA"), row("PUNE", "GOA")));

        assertThat(result.rows()).extracting("outcome").containsExactly("ERROR", "CREATED");
        assertThat(result.rows().get(0).message()).isEqualTo("A rate for this pair already exists.");
        assertThat(result.failed()).isEqualTo(1);
    }

    @Test
    void blankAndNoteRowsIgnored() throws IOException {
        ImportSummaryResponse result = importService.preview(sheet(
                row("PUNE", "SATARA"),
                new Object[]{},
                new Object[]{"ODA CHARGES", "RS.250/- EXTRA"},
                row(null, "SATARA")));

        assertThat(result.totalDataRows()).isEqualTo(1);
        assertThat(result.succeeded()).isEqualTo(1);
        assertThat(result.failed()).isZero();
    }
}
