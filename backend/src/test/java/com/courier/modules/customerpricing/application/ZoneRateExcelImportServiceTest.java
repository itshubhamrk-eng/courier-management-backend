package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customerpricing.api.ZoneRateImportDtos.Summary;
import com.courier.modules.customerpricing.domain.FallbackScope;
import com.courier.modules.customerpricing.domain.PricingZone;
import com.courier.modules.master.application.CityService;
import com.courier.modules.master.application.DistrictService;
import com.courier.modules.master.application.StateService;
import com.courier.modules.master.domain.City;
import com.courier.modules.master.domain.District;
import com.courier.modules.master.domain.State;
import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ZoneRateExcelImportServiceTest {

    @Mock private CustomerService customerService;
    @Mock private PricingZoneService zoneService;
    @Mock private ZoneRateService rateService;
    @Mock private DistrictService districtService;
    @Mock private CityService cityService;
    @Mock private StateService stateService;

    private ZoneRateExcelImportService service;
    private final UUID customerId = UUID.randomUUID();
    private final UUID mh = UUID.randomUUID();
    private final UUID satara = UUID.randomUUID();
    private final UUID sangli = UUID.randomUUID();
    private final UUID pune = UUID.randomUUID();
    private final UUID puneWest = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ZoneRateExcelImportService(customerService, zoneService, rateService, districtService, cityService, stateService);
        Customer c = mock(Customer.class);
        when(c.getId()).thenReturn(customerId);
        when(c.getCustomerCode()).thenReturn("SHREE-PUNE");
        when(customerService.search(any(), any())).thenReturn(new PageImpl<>(List.of(c)));
        State state = mock(State.class);
        when(state.getId()).thenReturn(mh);
        when(state.getName()).thenReturn("Maharashtra");
        when(stateService.search(any(), any())).thenReturn(new PageImpl<>(List.of(state)));
        List<District> districts = List.of(district(satara, "Satara"), district(sangli, "Sangli"), district(pune, "Pune"));
        when(districtService.search(any(), any())).thenReturn(new PageImpl<>(districts));
        City west = mock(City.class);
        when(west.getId()).thenReturn(puneWest);
        when(west.getName()).thenReturn("Pune City West");
        when(west.getDistrictId()).thenReturn(pune);
        when(cityService.search(any(), any())).thenReturn(new PageImpl<>(List.of(west)));
        PricingZoneView rest = fallback(FallbackScope.REST_OF_STATE);
        when(zoneService.search(eq(customerId), any(), any())).thenReturn(List.of(rest));
        PricingZoneView created = new PricingZoneView(PricingZone.builder().customerId(customerId).zoneName("x").build(), "", List.of(), false);
        when(zoneService.create(any(), any(), any(), any(), anyList())).thenReturn(created);
    }

    private District district(UUID id, String name) {
        District d = mock(District.class);
        when(d.getId()).thenReturn(id);
        when(d.getName()).thenReturn(name);
        when(d.getStateId()).thenReturn(mh);
        return d;
    }

    private PricingZoneView fallback(FallbackScope scope) {
        PricingZone z = PricingZone.builder().customerId(customerId).zoneName("Rest of Maharashtra").fallbackScope(scope).build();
        return new PricingZoneView(z, "", List.of(), false);
    }

    /** Fills the real template, by column key, so the template and reader stay in step. */
    @SafeVarargs
    private MockMultipartFile sheet(Map<String, String>... rows) throws IOException {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(service.template()));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.getSheet("Zones");
            for (int r = 0; r < rows.length; r++) {
                Row row = s.createRow(r + 1);
                for (int c = 0; c < ZoneRateExcelImportService.COLUMNS.size(); c++) {
                    String v = rows[r].get(ZoneRateExcelImportService.COLUMNS.get(c).key());
                    if (v != null) {
                        row.createCell(c).setCellValue(v);
                    }
                }
            }
            wb.write(out);
            return new MockMultipartFile("file", "z.xlsx", null, out.toByteArray());
        }
    }

    private static Map<String, String> row(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    @DisplayName("a new zone is created with its districts / cities and its slab rate card")
    void createsZoneAndRate() throws IOException {
        Summary s = service.commit(sheet(row("customer", "shree-pune", "zone", "Western MH",
                "districts", "Satara, Sangli", "cities", "Pune City West (Pune)",
                "docket", "50", "fuel", "10", "from", "01-01-2027",
                "upto1", "100", "rate1", "12", "upto2", "500", "rate2", "10", "rate3", "8")));

        assertThat(s.failed()).as(s.rows().toString()).isZero();
        assertThat(s.rows().get(0).outcome()).isEqualTo("CREATED");
        ArgumentCaptor<List<PricingZoneService.LocationInput>> locs = ArgumentCaptor.forClass(List.class);
        verify(zoneService).create(eq(customerId), eq("Western MH"), isNull(), isNull(), locs.capture());
        assertThat(locs.getValue()).containsExactly(
                new PricingZoneService.LocationInput(satara, null),
                new PricingZoneService.LocationInput(sangli, null),
                new PricingZoneService.LocationInput(pune, puneWest));
        ArgumentCaptor<ZoneRateService.SaveCommand> rate = ArgumentCaptor.forClass(ZoneRateService.SaveCommand.class);
        verify(rateService).save(any(), rate.capture());
        ZoneRateService.SaveCommand r = rate.getValue();
        assertThat(r.docketCharge()).isEqualByComparingTo("50");
        assertThat(r.effectiveFrom()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(r.slabs()).containsExactly(
                new ZoneRateService.SlabInput(BigDecimal.ZERO, new BigDecimal("100"), new BigDecimal("12")),
                new ZoneRateService.SlabInput(new BigDecimal("100"), new BigDecimal("500"), new BigDecimal("10")),
                new ZoneRateService.SlabInput(new BigDecimal("500"), null, new BigDecimal("8")));
    }

    @Test
    @DisplayName("a REST_OF_STATE row sets the rate of the customer's existing catch-all zone")
    void catchAllUpdatesExisting() throws IOException {
        Summary s = service.commit(sheet(row("customer", "SHREE-PUNE", "zone", "Rest of MH", "type", "REST_OF_STATE", "rate1", "15")));

        assertThat(s.rows().get(0).outcome()).as(s.rows().toString()).isEqualTo("UPDATED");
        verify(zoneService, never()).create(any(), any(), any(), any(), anyList());
        verify(rateService).save(any(), any());
    }

    @Test
    @DisplayName("preview writes nothing and explains each bad row")
    void previewErrors() throws IOException {
        Summary s = service.preview(sheet(
                row("customer", "NOPE", "zone", "A", "districts", "Satara", "rate1", "10"),
                row("customer", "SHREE-PUNE", "zone", "B", "districts", "Atlantis", "rate1", "10"),
                row("customer", "SHREE-PUNE", "zone", "C", "districts", "Satara", "rate1", "10", "rate2", "8"),
                row("customer", "SHREE-PUNE", "zone", "D", "districts", "Sangli", "upto1", "50", "rate1", "9")));

        assertThat(s.rows()).extracting(r -> r.outcome()).containsExactly("ERROR", "ERROR", "ERROR", "WOULD_CREATE");
        assertThat(s.rows().get(0).message()).contains("No TBB customer");
        assertThat(s.rows().get(1).message()).contains("No district named 'Atlantis'");
        assertThat(s.rows().get(2).message()).contains("Only the last slab");
        verify(zoneService, never()).create(any(), any(), any(), any(), anyList());
        verify(rateService, never()).save(any(), any());
    }

    @Test
    @DisplayName("slab and date rules")
    void rules() {
        assertThat(ZoneRateExcelImportService.scope("")).isNull();
        assertThat(ZoneRateExcelImportService.scope("out of state")).isEqualTo(FallbackScope.OUT_OF_STATE);
        assertThat(ZoneRateExcelImportService.date("5/1/2027", "x")).isEqualTo(LocalDate.of(2027, 1, 5));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ZoneRateExcelImportService.rate(
                        new ZoneRateExcelImportService.Line("s", Map.of("upto1", "100", "rate1", "10", "upto2", "50", "rate2", "8"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("must be more than 100");
    }
}
