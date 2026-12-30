package com.courier.modules.crossing.api;

import com.courier.modules.crossing.application.HubReceivedRow;
import com.courier.modules.crossing.application.HubReceivedTotals;
import com.courier.modules.crossing.application.HubReportService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HubReportsControllerTest {

    private final HubReportService service = mock(HubReportService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new HubReportsController(service))
            .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
            .build();

    @Test
    @DisplayName("received passes hub, dates, search and page to the service and returns a page")
    void receivedPage() throws Exception {
        UUID hub = UUID.randomUUID();
        HubReceivedRow row = new HubReceivedRow(Instant.parse("2026-12-30T06:00:00Z"), UUID.randomUUID(), "SHP-1",
                "AWB1", null, "MFT-1", null, "Pune", null, 2, new BigDecimal("4.500"), null, "Ravi");
        when(service.received(any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 20), 1));

        mvc.perform(get("/api/v1/hub-operations/reports/received")
                        .param("hubBranchId", hub.toString()).param("from", "2026-12-01").param("to", "2026-12-30")
                        .param("search", "SHP").param("page", "0").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].shipmentNumber").value("SHP-1"))
                .andExpect(jsonPath("$.data.content[0].manifestNumber").value("MFT-1"))
                .andExpect(jsonPath("$.data.totalElements").value(1));

        verify(service).received(eq(hub), eq(LocalDate.of(2026, 12, 1)), eq(LocalDate.of(2026, 12, 30)),
                eq("SHP"), any());
    }

    @Test
    @DisplayName("received/summary returns the database totals")
    void receivedSummary() throws Exception {
        when(service.receivedTotals(any(), any(), any(), any()))
                .thenReturn(new HubReceivedTotals(7, 12, new BigDecimal("30.250")));

        mvc.perform(get("/api/v1/hub-operations/reports/received/summary").param("from", "2026-12-30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(7))
                .andExpect(jsonPath("$.data.boxes").value(12))
                .andExpect(jsonPath("$.data.weight").value(30.25));

        verify(service).receivedTotals(eq(null), eq(LocalDate.of(2026, 12, 30)), eq(null), eq(null));
    }
}
