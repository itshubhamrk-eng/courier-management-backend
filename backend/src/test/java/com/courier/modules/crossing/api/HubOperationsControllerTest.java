package com.courier.modules.crossing.api;

import com.courier.modules.crossing.application.HubOperationsService;
import com.courier.modules.crossing.domain.ShipmentException;
import com.courier.modules.shipment.application.ShipmentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HubOperationsControllerTest {

    @Test
    @DisplayName("the exception list carries each shipment's number, looked up once per page")
    void listCarriesShipmentNumbers() {
        HubOperationsService service = mock(HubOperationsService.class);
        ShipmentService shipments = mock(ShipmentService.class);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        var rows = List.of(exception(a), exception(b), exception(a));
        when(service.searchExceptions(any(), any())).thenReturn(new PageImpl<>(rows));
        when(shipments.shipmentNumbersFor(Set.of(a, b))).thenReturn(Map.of(a, "PUN-1", b, "PUN-2"));

        var response = new HubOperationsController(service, new HubOperationsMapper(), shipments)
                .listExceptions(null, PageRequest.of(0, 20));

        assertThat(response.data().content()).extracting("shipmentNumber")
                .containsExactly("PUN-1", "PUN-2", "PUN-1");
        verify(shipments, times(1)).shipmentNumbersFor(any());
    }

    private static ShipmentException exception(UUID shipmentId) {
        return ShipmentException.builder().shipmentId(shipmentId).build();
    }
}
