package com.courier.modules.shipment.api;

import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.master.application.TbbChargeVisibility;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.api.dto.CreateShipmentRequest;
import com.courier.modules.shipment.api.dto.ShipmentInvoiceResponse;
import com.courier.modules.shipment.api.dto.UpdateShipmentRequest;
import com.courier.modules.shipment.application.ShipmentActivityService;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.UpdateShipmentCommand;
import com.courier.modules.shipment.domain.ShipmentInvoice;
import com.courier.modules.shipment.domain.UserLookupPort;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** E-Way Bill No per invoice (owner, 2027-01-02): {@code gst.invoices[].ewayBillNumber} in, and
 *  back out on {@code GET /shipments/{id}/invoices}. The Ambox app relies on the field name. */
class ShipmentInvoiceEwayNumberMappingTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final TbbChargeVisibility visibility = new TbbChargeVisibility(mock(PaymentModeRepository.class));
    private final ShipmentMapper mapper = new ShipmentMapper(mock(UserLookupPort.class), visibility);
    private final ShipmentService service = mock(ShipmentService.class);
    private final ShipmentController controller = new ShipmentController(service,
            mock(ShipmentActivityService.class), mapper, mock(PincodeCoverageLookupPort.class), visibility);

    private static final String GST = """
            {"gst": {"invoices": [
              {"invoiceNumber": "INV-001", "invoiceDate": "2027-01-02", "invoiceValue": 62000, "ewayBillNumber": "331000123456"},
              {"invoiceNumber": "INV-002", "invoiceValue": 1000}
            ]}}""";

    @Test
    @DisplayName("create request: each invoice's ewayBillNumber reaches the command")
    void createCarriesNumber() throws Exception {
        CreateShipmentCommand c = mapper.toCommand(json.readValue(GST, CreateShipmentRequest.class));

        assertThat(c.gst().invoices()).extracting(i -> i.ewayBillNumber()).containsExactly("331000123456", null);
        assertThat(c.gst().invoices().get(0).invoiceValue()).isEqualByComparingTo("62000");
    }

    @Test
    @DisplayName("update request: each invoice's ewayBillNumber reaches the command")
    void updateCarriesNumber() throws Exception {
        UpdateShipmentCommand c = mapper.toCommand(json.readValue(GST, UpdateShipmentRequest.class));

        assertThat(c.gst().invoices()).extracting(i -> i.ewayBillNumber()).containsExactly("331000123456", null);
    }

    @Test
    @DisplayName("GET /shipments/{id}/invoices returns each invoice's ewayBillNumber")
    void responseCarriesNumber() throws Exception {
        UUID id = UUID.randomUUID();
        ShipmentInvoice invoice = ShipmentInvoice.builder().invoiceNumber("INV-001")
                .invoiceDate(LocalDate.of(2027, 1, 2)).invoiceValue(new BigDecimal("62000"))
                .ewayBillNumber("331000123456").build();
        when(service.getInvoices(id)).thenReturn(List.of(invoice));

        ShipmentInvoiceResponse r = controller.invoices(id).data().get(0);

        assertThat(r.ewayBillNumber()).isEqualTo("331000123456");
        assertThat(json.writeValueAsString(r)).contains("\"ewayBillNumber\":\"331000123456\"");
    }
}
