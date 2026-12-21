package com.courier.modules.shipment.application;

import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentShortage;
import com.courier.modules.shipment.domain.ShipmentShortageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipmentShortageRecorderTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();

    @Mock ShipmentRepository shipments;
    @Mock ShipmentShortageRepository shortages;

    private ShipmentShortageRecorder recorder;
    private Shipment shipment;

    @BeforeEach
    void setUp() {
        recorder = new ShipmentShortageRecorder(shipments, shortages);
        shipment = mock(Shipment.class);
        when(shipment.getId()).thenReturn(UUID.randomUUID());
        when(shipment.getShipmentNumber()).thenReturn("SHP-1");
        when(shipment.getManifestId()).thenReturn(UUID.randomUUID());
        when(shipment.getNumberOfPackages()).thenReturn(4);
        when(shipments.findByCompanyIdAndTrackingNumber(COMPANY, "AWB1")).thenReturn(Optional.of(shipment));
        when(shortages.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private ShipmentEvent.ShortageReported reported(ShipmentEvent.ShortEntry... entries) {
        return new ShipmentEvent.ShortageReported(COMPANY, BRANCH, "MFT-9", "TKT-1", List.of(entries), Instant.now());
    }

    @Test
    @DisplayName("records one open shortage per short shipment, with its counts, manifest and ticket")
    void recordsShortage() {
        recorder.on(reported(new ShipmentEvent.ShortEntry("AWB1", 1, 4), new ShipmentEvent.ShortEntry("NOPE", null, null)));

        ArgumentCaptor<ShipmentShortage> saved = ArgumentCaptor.forClass(ShipmentShortage.class);
        verify(shortages).save(saved.capture());
        ShipmentShortage s = saved.getValue();
        assertThat(s.getShipmentId()).isEqualTo(shipment.getId());
        assertThat(s.getTrackingNumber()).isEqualTo("AWB1");
        assertThat(s.getManifestId()).isEqualTo(shipment.getManifestId());
        assertThat(s.getManifestNumber()).isEqualTo("MFT-9");
        assertThat(s.getReceivingBranchId()).isEqualTo(BRANCH);
        assertThat(s.getPackagesScanned()).isEqualTo(1);
        assertThat(s.getPackagesTotal()).isEqualTo(4);
        assertThat(s.getTicketNumber()).isEqualTo("TKT-1");
        assertThat(s.getReceivedAt()).isNull();
    }

    @Test
    @DisplayName("a whole shipment reported missing counts as 0 of its packages")
    void wholeShipmentMissing() {
        recorder.on(reported(new ShipmentEvent.ShortEntry("AWB1", null, null)));

        ArgumentCaptor<ShipmentShortage> saved = ArgumentCaptor.forClass(ShipmentShortage.class);
        verify(shortages).save(saved.capture());
        assertThat(saved.getValue().getPackagesScanned()).isZero();
        assertThat(saved.getValue().getPackagesTotal()).isEqualTo(4);
    }

    @Test
    @DisplayName("reporting the same shipment short again updates its open row instead of adding one")
    void updatesOpenRow() {
        ShipmentShortage open = ShipmentShortage.builder().shipmentId(shipment.getId()).trackingNumber("AWB1")
                .packagesScanned(1).packagesTotal(4).reportedAt(Instant.now()).build();
        when(shortages.findOpenByShipment(COMPANY, shipment.getId())).thenReturn(List.of(open));

        recorder.on(reported(new ShipmentEvent.ShortEntry("AWB1", 3, 4)));

        assertThat(open.getPackagesScanned()).isEqualTo(3);
        assertThat(open.getTicketNumber()).isEqualTo("TKT-1");
        verify(shortages).save(open);
    }

    @Test
    @DisplayName("an In Scan of the shipment later marks its open shortage received")
    void inScanResolves() {
        ShipmentShortage open = ShipmentShortage.builder().shipmentId(shipment.getId()).trackingNumber("AWB1")
                .reportedAt(Instant.now()).build();
        when(shortages.findOpenByShipment(COMPANY, shipment.getId())).thenReturn(List.of(open));
        Instant at = Instant.now();

        recorder.on(new ShipmentEvent.InScanned(shipment.getId(), COMPANY, BRANCH, null, at));

        assertThat(open.getReceivedAt()).isEqualTo(at);
        assertThat(open.getReceivedBranchId()).isEqualTo(BRANCH);
        verify(shortages).save(open);
    }

    @Test
    @DisplayName("an In Scan of a shipment never reported short writes nothing")
    void inScanWithoutShortage() {
        when(shortages.findOpenByShipment(COMPANY, shipment.getId())).thenReturn(List.of());
        recorder.on(new ShipmentEvent.InScanned(shipment.getId(), COMPANY, BRANCH, null, Instant.now()));
        verify(shortages, never()).save(any());
    }
}
