package com.courier.modules.manifest.api;

import com.courier.modules.manifest.application.ManifestService;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.shipment.api.ShipmentMapper;
import com.courier.modules.shipment.application.ShipmentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import com.courier.modules.manifest.domain.ManifestCriteria;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ManifestControllerTest {

    @Test
    @DisplayName("create reports how many out-scans the server recorded")
    void createReturnsOutScannedCount() throws Exception {
        UUID manifestId = UUID.randomUUID();
        Manifest created = new Manifest();
        created.setId(manifestId);
        ManifestService manifests = mock(ManifestService.class);
        ShipmentService shipments = mock(ShipmentService.class);
        when(manifests.create(any())).thenReturn(created);
        when(manifests.outScannedCount(manifestId)).thenReturn(2);
        when(shipments.findCarriedByManifestIds(any())).thenReturn(java.util.Map.of());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new ManifestController(manifests, new ManifestMapper(), shipments, mock(ShipmentMapper.class)))
                .build();

        UUID shipmentId = UUID.randomUUID();
        String body = """
                {"bookingBranchId":"%s","deliveryBranchId":"%s","shipmentIds":["%s"],
                 "outScannedShipmentIds":["%s"]}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), shipmentId, shipmentId);

        mvc.perform(post("/api/v1/manifests").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.outScannedCount").value(2));
    }

    @Test
    @DisplayName("the list passes createdFrom/createdTo through to the search criteria")
    void listBindsCreatedDates() throws Exception {
        ManifestService manifests = mock(ManifestService.class);
        ShipmentService shipments = mock(ShipmentService.class);
        when(manifests.search(any(), any())).thenReturn(Page.empty());
        when(shipments.findCarriedByManifestIds(any())).thenReturn(java.util.Map.of());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new ManifestController(manifests, new ManifestMapper(), shipments, mock(ShipmentMapper.class)))
                .setCustomArgumentResolvers(new org.springframework.data.web.PageableHandlerMethodArgumentResolver())
                .build();
        UUID hub = UUID.randomUUID();

        mvc.perform(get("/api/v1/manifests").param("bookingBranchId", hub.toString())
                        .param("createdFrom", "2026-12-01").param("createdTo", "2026-12-30"))
                .andExpect(status().isOk());

        ArgumentCaptor<ManifestCriteria> criteria = ArgumentCaptor.forClass(ManifestCriteria.class);
        verify(manifests).search(criteria.capture(), any());
        org.assertj.core.api.Assertions.assertThat(criteria.getValue().bookingBranchId()).isEqualTo(hub);
        org.assertj.core.api.Assertions.assertThat(criteria.getValue().createdFrom()).isEqualTo(LocalDate.of(2026, 12, 1));
        org.assertj.core.api.Assertions.assertThat(criteria.getValue().createdTo()).isEqualTo(LocalDate.of(2026, 12, 30));
    }
}
