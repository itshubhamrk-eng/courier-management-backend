package com.courier.modules.manifest.application;

import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ManifestReceivedListenerTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID MANIFEST = UUID.randomUUID();
    private static final Instant AT = Instant.parse("2026-12-21T05:00:00Z");

    private final ManifestService manifestService = mock(ManifestService.class);
    private final ManifestReceivedListener listener = new ManifestReceivedListener(manifestService);

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static ShipmentEvent.InScanned inScanned(UUID manifestId) {
        return new ShipmentEvent.InScanned(UUID.randomUUID(), COMPANY, UUID.randomUUID(), manifestId, AT);
    }

    @Test
    @DisplayName("an in-scan checks the shipment's manifest, within the shipment's company")
    void checksTheManifest() {
        AtomicReference<UUID> company = new AtomicReference<>();
        doAnswer(inv -> {
            company.set(CompanyContext.getCompanyId().orElse(null));
            return null;
        }).when(manifestService).completeIfReceived(MANIFEST, AT);

        listener.on(inScanned(MANIFEST));

        assertThat(company.get()).isEqualTo(COMPANY);
    }

    @Test
    @DisplayName("a shipment that was on no manifest is ignored")
    void ignoresShipmentWithoutManifest() {
        listener.on(inScanned(null));

        verifyNoInteractions(manifestService);
    }

    @Test
    @DisplayName("a failure never reaches the in-scan, which has already committed")
    void swallowsFailures() {
        doThrow(new IllegalStateException("boom")).when(manifestService).completeIfReceived(any(), any());

        assertThatCode(() -> listener.on(inScanned(MANIFEST))).doesNotThrowAnyException();
    }
}
