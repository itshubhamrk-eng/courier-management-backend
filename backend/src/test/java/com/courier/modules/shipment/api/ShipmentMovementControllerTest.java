package com.courier.modules.shipment.api;

import com.courier.modules.manifest.application.ManifestService;
import com.courier.modules.manifest.application.VehicleService;
import com.courier.modules.shipment.api.dto.OutForDeliveryRequest;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ShipmentMovementControllerTest {

    @Test
    @DisplayName("a DRS for an invalid vendor is refused before any shipment is assigned")
    void invalidVendorAssignsNothing() {
        ShipmentService shipments = mock(ShipmentService.class);
        var controller = new ShipmentMovementController(shipments, mock(ManifestService.class),
                mock(VehicleService.class), mock(ShipmentMapper.class));
        UUID vendorId = UUID.randomUUID();
        OutForDeliveryRequest request = mock(OutForDeliveryRequest.class);
        when(request.vendorId()).thenReturn(vendorId);
        doThrow(new BusinessRuleException("Pune Main is not a vendor.")).when(shipments).requireVendor(vendorId);

        assertThatThrownBy(() -> controller.outForDelivery(request)).hasMessageContaining("not a vendor");

        verify(shipments).requireVendor(vendorId);
        verifyNoMoreInteractions(shipments);
    }
}
