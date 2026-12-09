package com.courier.modules.pod.api;

import com.courier.modules.pod.api.dto.DeliveredShipmentPodResponse;
import com.courier.modules.pod.application.PodVerificationService;
import com.courier.modules.shipment.api.ShipmentMapper;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PodUploadedListTest {

    @Test
    @DisplayName("UPLOADED lists every shipment with a POD photo, also without a verification or a delivery")
    void uploadedListsShipmentsWithAPhoto() {
        ShipmentService shipments = mock(ShipmentService.class);
        PodVerificationService pods = mock(PodVerificationService.class);
        ShipmentMapper shipmentMapper = mock(ShipmentMapper.class);
        when(shipmentMapper.toCriteria(any())).thenReturn(new ShipmentCriteria(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null));
        Shipment withPhoto = shipment("WITH-PHOTO");
        Shipment signatureOnly = shipment("SIGNATURE-ONLY");
        Shipment none = shipment("NONE");
        when(shipments.search(any(), any()))
                .thenReturn(new PageImpl<>(List.of(withPhoto, signatureOnly, none)));
        Map<UUID, List<ShipmentAsset>> assets = Map.of(
                withPhoto.getId(), List.of(asset("PHOTO")), signatureOnly.getId(), List.of(asset("SIGNATURE")));
        when(shipments.podAssetsFor(any())).thenReturn(assets);
        when(pods.latestByShipmentIds(any())).thenReturn(Map.of());

        var page = new PodVerificationController(pods, shipments, new PodVerificationMapper(), shipmentMapper)
                .delivered(null, PageRequest.of(0, 20), "uploaded").data();

        assertThat(page.content()).extracting(DeliveredShipmentPodResponse::shipmentNumber)
                .containsExactly("WITH-PHOTO");
        assertThat(page.content().get(0).photoUrl()).isEqualTo("url-PHOTO");
        ArgumentCaptor<ShipmentCriteria> criteria = ArgumentCaptor.forClass(ShipmentCriteria.class);
        verify(shipments).search(criteria.capture(), any());
        assertThat(criteria.getValue().statuses())
                .contains(ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED, ShipmentStatus.RETURNED);
    }

    private static Shipment shipment(String number) {
        Shipment s = new Shipment();
        s.setShipmentNumber(number);
        return s;
    }

    private static ShipmentAsset asset(String kind) {
        ShipmentAsset a = mock(ShipmentAsset.class);
        when(a.getKind()).thenReturn(kind);
        when(a.getAssetUrl()).thenReturn("url-" + kind);
        return a;
    }
}
