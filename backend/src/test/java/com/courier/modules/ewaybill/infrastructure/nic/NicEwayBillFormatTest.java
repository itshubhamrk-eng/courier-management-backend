package com.courier.modules.ewaybill.infrastructure.nic;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider.CancelRequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.ExtendRequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.Line;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.PartARequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.PartBRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NicEwayBillFormatTest {

    private final NicEwayBillFormat format = new NicEwayBillFormat();

    static PartARequest request(String consignorName, String address, String toGstin, Integer km, String docType) {
        return new PartARequest("INV-1", LocalDate.of(2026, 12, 21), new BigDecimal("118000"), docType, null, null,
                "27AAPFU0939F1ZV", consignorName, address, "411001",
                toGstin, "Receiver", "2 Main Road", "560001", "Laptop",
                "OUTWARD", "SUPPLY", "REGULAR",
                null, "Pune", "27", null, "B".repeat(60), "29",
                new BigDecimal("100000"), null, null, new BigDecimal("18000.005"), null, km,
                List.of(new Line("Laptop", "84713010", new BigDecimal("2.000"), "NOS", new BigDecimal("100000"),
                        null, null, new BigDecimal("18"), null)), "27AAGCB7383J1Z8", "req-1");
    }

    private Map<String, Object> partA() {
        return format.partA(request("Sender", "1 Market Yard", "29AAGCB7383J1Z4", 350, "INVOICE"));
    }

    @Test
    void partAForTransporter() {
        assertThat(partA()).containsEntry("supplyType", "O").containsEntry("subSupplyType", "1")
                .containsEntry("docType", "INV").containsEntry("docNo", "INV-1")
                .containsEntry("docDate", "21/12/2026").containsEntry("transactionType", 1)
                .containsEntry("fromPincode", 411001).containsEntry("fromStateCode", 27)
                .containsEntry("actFromStateCode", 27).containsEntry("toStateCode", 29)
                .containsEntry("transporterId", "27AAGCB7383J1Z8")
                .containsEntry("vehicleNo", "").containsEntry("transMode", "").containsEntry("transDocNo", "");
    }

    @Test
    void goodsLine() {
        assertThat(partA().get("itemList")).asList().singleElement().satisfies(item ->
                assertThat((Map<?, ?>) item).isEqualTo(Map.ofEntries(
                        Map.entry("productName", "Laptop"), Map.entry("productDesc", "Laptop"),
                        Map.entry("hsnCode", 84713010), Map.entry("quantity", new BigDecimal("2.000")),
                        Map.entry("qtyUnit", "NOS"), Map.entry("cgstRate", BigDecimal.ZERO),
                        Map.entry("sgstRate", BigDecimal.ZERO), Map.entry("igstRate", new BigDecimal("18")),
                        Map.entry("cessRate", BigDecimal.ZERO), Map.entry("cessNonadvol", 0),
                        Map.entry("taxableAmount", new BigDecimal("100000.00")))));
    }

    @Test
    void unregisteredPartyIsUrp() {
        assertThat(format.partA(request("Sender", "1 Market Yard", null, 350, "INVOICE")))
                .containsEntry("toGstin", "URP");
    }

    @Test
    void blankDistanceIsZero() {
        assertThat(format.partA(request("Sender", "1 Market Yard", null, null, "INVOICE")))
                .containsEntry("transDistance", "0");
        assertThat(partA()).containsEntry("transDistance", "350");
    }

    @Test
    void longAddressSplits() {
        Map<String, Object> two = format.partA(request("N".repeat(130), "A".repeat(120) + "C".repeat(80), null, 1, "INVOICE"));
        assertThat(two).containsEntry("fromAddr1", "A".repeat(120)).containsEntry("fromAddr2", "C".repeat(80))
                .containsEntry("fromTrdName", "N".repeat(100)).containsEntry("toPlace", "B".repeat(50));

        Map<String, Object> cut = format.partA(request("S", "A".repeat(300), null, 1, "INVOICE"));
        assertThat((String) cut.get("fromAddr2")).hasSize(120);
    }

    @Test
    void totals() {
        assertThat(partA()).containsEntry("totalValue", new BigDecimal("100000.00"))
                .containsEntry("cgstValue", new BigDecimal("0.00")).containsEntry("sgstValue", new BigDecimal("0.00"))
                .containsEntry("igstValue", new BigDecimal("18000.01")).containsEntry("cessValue", new BigDecimal("0.00"))
                .containsEntry("totInvValue", new BigDecimal("118000.00"))
                .containsEntry("otherValue", 0).containsEntry("cessNonAdvolValue", 0);
    }

    @Test
    void creditNoteHasNoCode() {
        assertThatThrownBy(() -> format.partA(request("S", "A", null, 1, "CREDIT_NOTE")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static PartBRequest vehicle(int leg) {
        return new PartBRequest("123456789012", "MH12AB1234", "27AAGCB7383J1Z8", "ROAD", "Pune", "27", leg, "r");
    }

    @Test
    void partBFields() {
        Map<String, Object> first = format.partB(vehicle(1));
        assertThat(first).containsEntry("reasonCode", "4").containsEntry("transMode", "1")
                .containsEntry("vehicleType", "R").containsEntry("fromState", 27).containsEntry("fromPlace", "Pune")
                .containsEntry("vehicleNo", "MH12AB1234");
        assertThat((String) first.get("reasonRem")).isNotBlank().hasSizeLessThanOrEqualTo(50);
        assertThat(format.partB(vehicle(2))).containsEntry("reasonCode", "2");
    }

    @Test
    void fourteenDigitNumber() throws Exception {
        Map<String, Object> body = format.cancel(new CancelRequest("12345678901234", "ORDER_CANCELLED", null, "r"));

        assertThat(new ObjectMapper().writeValueAsString(body)).contains("\"ewbNo\":12345678901234")
                .contains("\"cancelRsnCode\":2").contains("\"cancelRmrk\":\"\"");
    }

    @Test
    void onlyDigitsBecomeABillNumber() {
        assertThatThrownBy(() -> format.cancel(new CancelRequest("12},\"x\":1", "OTHERS", null, "r")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void extendOnRoad() {
        assertThat(format.extend(new ExtendRequest("123456789012", "MH12AB1234", "Pune", "27", "411001", 120,
                "OTHERS", "breakdown", "r")))
                .containsEntry("transMode", "1").containsEntry("consignmentStatus", "M")
                .containsEntry("transitType", "").containsEntry("extnRsnCode", 99)
                .containsEntry("remainingDistance", 120).containsEntry("fromPincode", 411001);
    }

    @Test
    void parseTime() {
        assertThat(NicEwayBillFormat.parseTime("25/09/2018 10:30:00 AM")).isEqualTo(Instant.parse("2018-09-25T05:00:00Z"));
        assertThat(NicEwayBillFormat.parseTime("21/05/2018 23:59:00 PM")).isEqualTo(Instant.parse("2018-05-21T18:29:00Z"));
        assertThat(NicEwayBillFormat.parseTime("26/09/2018 12.00:00 PM")).isEqualTo(Instant.parse("2018-09-26T06:30:00Z"));
        assertThat(NicEwayBillFormat.parseTime("26/09/2018 12:10:00 AM")).isEqualTo(Instant.parse("2018-09-25T18:40:00Z"));
        assertThat(NicEwayBillFormat.parseTime("26/09/2018 05:02:00 PM")).isEqualTo(Instant.parse("2018-09-26T11:32:00Z"));
        assertThat(NicEwayBillFormat.parseTime(null)).isNull();
        assertThat(NicEwayBillFormat.parseTime(" ")).isNull();
        assertThat(NicEwayBillFormat.parseTime("99/99/2018 10:00:00 AM")).isNull();
        assertThat(NicEwayBillFormat.parseTime("soon")).isNull();
    }
}
