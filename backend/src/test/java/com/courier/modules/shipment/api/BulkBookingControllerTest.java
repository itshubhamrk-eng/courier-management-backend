package com.courier.modules.shipment.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.courier.modules.shipment.api.dto.BulkBookingDtos.BulkBookingRequest;
import com.courier.modules.shipment.api.dto.BulkBookingDtos.BulkRowDto;
import com.courier.modules.shipment.application.bulk.BulkBookingExcel;
import com.courier.modules.shipment.application.bulk.BulkBookingService;
import com.courier.modules.shipment.application.bulk.BulkMode;
import com.courier.modules.shipment.application.bulk.BulkRow;
import com.courier.modules.shipment.domain.BookedAt;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;

class BulkBookingControllerTest {

    private final BulkBookingExcel excel = mock(BulkBookingExcel.class);
    private final BulkBookingService service = mock(BulkBookingService.class);
    private final BulkBookingController controller = new BulkBookingController(excel, service);

    @Test
    void templateNamesFileByMode() {
        when(excel.template(BulkMode.CASH)).thenReturn(new byte[]{1, 2});

        var response = controller.template(BulkMode.CASH);

        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .isEqualTo("attachment; filename=\"bulk-booking-cash.xlsx\"");
        assertThat(response.getBody()).containsExactly(1, 2);
    }

    @Test
    void parseRefusesLargeFile() {
        MockMultipartFile big = new MockMultipartFile("file", "big.xlsx", null, new byte[5 * 1024 * 1024 + 1]);

        assertThatThrownBy(() -> controller.parse(big, BulkMode.CASH)).hasMessage("The file is larger than 5 MB.");
        verifyNoInteractions(excel);
    }

    @Test
    @SuppressWarnings("unchecked")
    void validateAndBookPassRowsThrough() {
        UUID branch = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        BulkBookingRequest request = new BulkBookingRequest(BulkMode.TBB, branch, customer,
                List.of(new BulkRowDto(7, Map.of("receiverName", "Asha"))), BookedAt.CUSTOMER);

        controller.validate(request);
        controller.book(request);

        ArgumentCaptor<List<BulkRow>> rows = ArgumentCaptor.forClass(List.class);
        verify(service).validate(eq(BulkMode.TBB), eq(branch), eq(customer), eq(BookedAt.CUSTOMER), eq(null), rows.capture());
        assertThat(rows.getValue()).containsExactly(new BulkRow(7, Map.of("receiverName", "Asha")));
        verify(service).book(eq(BulkMode.TBB), eq(branch), eq(customer), eq(BookedAt.CUSTOMER), eq(null), anyList());
    }

    @Test
    void onBehalfOfBranchIsPassedThrough() {
        UUID hub = UUID.randomUUID();
        UUID cp = UUID.randomUUID();
        BulkBookingRequest request = new BulkBookingRequest(BulkMode.CASH, hub, null,
                List.of(new BulkRowDto(2, Map.of("receiverName", "Asha"))), null, cp);

        controller.validate(request);
        controller.book(request);

        verify(service).validate(eq(BulkMode.CASH), eq(hub), eq(null), eq(null), eq(cp), anyList());
        verify(service).book(eq(BulkMode.CASH), eq(hub), eq(null), eq(null), eq(cp), anyList());
    }
}
