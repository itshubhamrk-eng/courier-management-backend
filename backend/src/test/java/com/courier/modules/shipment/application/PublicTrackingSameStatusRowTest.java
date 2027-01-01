package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.shipment.api.dto.PublicTrackEventResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** A row that changes no status (e.g. "Booked at changed to Customer") is not a public tracking step. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PublicTrackingSameStatusRowTest {

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ShipmentStatusHistoryRepository historyRepository;

    @InjectMocks private PublicTrackingServiceImpl service;

    @Test
    void track_skipsRowsWhoseStatusDidNotChange() {
        Shipment shipment = Shipment.builder().shipmentNumber("HUB1-000001").trackingNumber("12345678901")
                .status(ShipmentStatus.MANIFEST_CREATED).build();
        shipment.setId(UUID.randomUUID());
        shipment.setCompanyId(UUID.randomUUID());
        when(shipmentRepository.findAllByTrackingNumberOrShipmentNumberForPublicTracking("12345678901"))
                .thenReturn(List.of(shipment));
        when(historyRepository.findAllByShipmentIdOrderByChangedAtAsc(shipment.getId())).thenReturn(List.of(
                row(null, ShipmentStatus.BOOKED),
                row(ShipmentStatus.BOOKED, ShipmentStatus.BOOKED),
                row(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED)));

        assertThat(service.track("12345678901").timeline()).extracting(PublicTrackEventResponse::status)
                .containsExactly(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED);
    }

    private static ShipmentStatusHistory row(ShipmentStatus previous, ShipmentStatus status) {
        return ShipmentStatusHistory.builder().previousStatus(previous).status(status).changedAt(Instant.now()).build();
    }
}
