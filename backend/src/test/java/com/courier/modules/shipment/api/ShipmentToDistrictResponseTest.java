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

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The full shipment carries its destination district, so the package label can print
 *  "CITY - DISTRICT - PINCODE" (owner request 2027-01-01). Same source as the list row's. */
class ShipmentToDistrictResponseTest {

    private final ShipmentService service = mock(ShipmentService.class);
    private final PincodeCoverageLookupPort coverage = mock(PincodeCoverageLookupPort.class);
    private final TbbChargeVisibility visibility = new TbbChargeVisibility(mock(PaymentModeRepository.class));
    private final ShipmentController controller = new ShipmentController(service,
            mock(ShipmentActivityService.class), new ShipmentMapper(mock(UserLookupPort.class), visibility),
            coverage, visibility);

    private Shipment stub(String pincode) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setTrackingNumber("AWB1");
        s.setDeliveryPincode(pincode);
        when(service.getById(s.getId())).thenReturn(s);
        when(service.getByTrackingNumber("AWB1")).thenReturn(s);
        when(service.getItems(s.getId())).thenReturn(List.of());
        when(service.getAssets(s.getId())).thenReturn(List.of());
        when(service.getEwayBill(s.getId())).thenReturn(Optional.empty());
        return s;
    }

    @Test
    @DisplayName("GET /shipments/{id} and /track/{awb} return the destination district")
    void carriesDistrict() {
        Shipment s = stub("411001");
        when(coverage.districtNames(any())).thenReturn(Map.of(
                PincodeCoverageLookupPort.districtKey("411001", null), "PUNE"));

        assertThat(controller.get(s.getId()).data().toDistrict()).isEqualTo("PUNE");
        assertThat(controller.getByTrackingNumber("AWB1").data().toDistrict()).isEqualTo("PUNE");
    }

    @Test
    @DisplayName("No pincode or no district on file: toDistrict is null")
    void nullWhenUnresolved() {
        Shipment s = stub(null);
        ShipmentResponse r = controller.get(s.getId()).data();
        assertThat(r.toDistrict()).isNull();

        Shipment t = stub("999999");
        when(coverage.districtNames(any())).thenReturn(Map.of());
        assertThat(controller.get(t.getId()).data().toDistrict()).isNull();
    }
}
