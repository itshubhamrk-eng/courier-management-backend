package com.courier.modules.shipment.api;

import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.master.application.TbbChargeVisibility;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.api.dto.ShipmentResponse;
import com.courier.modules.shipment.application.ShipmentActivityService;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.UserLookupPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The shipment fetched for editing carries its business customer and the minimum chargeable
 *  weight it is priced at, so the Edit page's item grid floors the same way the server does. */
class ShipmentMinChargeableResponseTest {

    private final ShipmentService service = mock(ShipmentService.class);
    private final TbbChargeVisibility visibility = new TbbChargeVisibility(mock(PaymentModeRepository.class));
    private final ShipmentController controller = new ShipmentController(service,
            mock(ShipmentActivityService.class), new ShipmentMapper(mock(UserLookupPort.class), visibility),
            mock(PincodeCoverageLookupPort.class), visibility);

    @Test
    @DisplayName("GET /shipments/{id} returns the business customer and its minimum chargeable weight")
    void getCarriesCustomerMinimum() {
        UUID customer = UUID.randomUUID();
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setBusinessCustomerId(customer);
        when(service.getById(s.getId())).thenReturn(s);
        when(service.getItems(s.getId())).thenReturn(List.of());
        when(service.getAssets(s.getId())).thenReturn(List.of());
        when(service.getEwayBill(s.getId())).thenReturn(Optional.empty());
        when(service.minimumChargeableWeight(s)).thenReturn(new BigDecimal("5.000"));
        when(service.cft(s)).thenReturn(new BigDecimal("7"));

        ShipmentResponse r = controller.get(s.getId()).data();

        assertThat(r.businessCustomerId()).isEqualTo(customer);
        assertThat(r.minChargeableWeightKg()).isEqualByComparingTo("5.000");
        assertThat(r.cft()).isEqualByComparingTo("7");
    }
}
