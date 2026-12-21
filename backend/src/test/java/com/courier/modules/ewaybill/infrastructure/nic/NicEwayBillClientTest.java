package com.courier.modules.ewaybill.infrastructure.nic;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider.CancelRequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.ExtendRequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.FailureKind;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.LookupRequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.PartAResult;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.PartARequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.PartBRequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.PartBResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NicEwayBillClientTest {

    private static final String SENDER = "27AAPFU0939F1ZV";
    private static final String RECEIVER = "29AAGCB7383J1Z4";

    private final FakeGsp gsp = new FakeGsp();
    private final NicEwayBillClient client = new NicEwayBillClient("FAKE", gsp.transport(), new NicEwayBillFormat());

    @AfterEach
    void stop() {
        gsp.close();
    }

    private static PartARequest bill() {
        return NicEwayBillFormatTest.request("Sender", "1 Market Yard", RECEIVER, 350, "INVOICE");
    }

    private static PartBRequest vehicle(String number) {
        return new PartBRequest(number, "MH12AB1234", null, "ROAD", "Pune", "27", 1, "r");
    }

    private static LookupRequest lookup(String sender) {
        return new LookupRequest("INVOICE", "INV-1", LocalDate.of(2026, 12, 21), "27AAGCB7383J1Z8", sender,
                RECEIVER, "r");
    }

    @Test
    void generatesAndReadsNumber() {
        PartAResult r = client.generatePartA(bill());

        assertThat(r.success()).isTrue();
        assertThat(r.ewayBillNumber()).isEqualTo("331000000001");
        assertThat(r.validUntil()).as("no validity before the first vehicle").isNull();
        assertThat(r.providerName()).isEqualTo("FAKE");
    }

    @Test
    void refusalCarriesCode() {
        PartAResult r = refused("720");

        assertThat(r.failureKind()).isEqualTo(FailureKind.REJECTED);
        assertThat(r.errorCode()).isEqualTo("720");
        assertThat(r.failureReason()).isEqualTo("Refused with 720 (720)");
    }

    private PartAResult refused(String code) {
        gsp.refuse(code);
        return client.generatePartA(bill());
    }

    @Test
    void timeoutAfterSavingIsUnknown() {
        gsp.mode(FakeGsp.Mode.TIMEOUT_AFTER_SAVING);

        assertThat(client.generatePartA(bill()).failureKind()).isEqualTo(FailureKind.UNKNOWN);
        assertThat(gsp.billsByDocument()).containsKey("INV-1");
    }

    @Test
    void downIsUnavailable() {
        gsp.mode(FakeGsp.Mode.DOWN);

        assertThat(client.generatePartA(bill()).failureKind()).isEqualTo(FailureKind.UNAVAILABLE);
        assertThat(client.updatePartB(vehicle("331000000001")).failureKind()).isEqualTo(FailureKind.UNAVAILABLE);
    }

    @Test
    void badLoginIsAccount() {
        gsp.mode(FakeGsp.Mode.BAD_LOGIN);

        assertThat(client.generatePartA(bill()).failureKind()).isEqualTo(FailureKind.ACCOUNT);
        assertThat(client.testConnection().ok()).isFalse();
        assertThat(client.testConnection().message()).contains("Invalid Password");
    }

    @Test
    void goodLoginPassesTheConnectionTest() {
        assertThat(client.testConnection().supported()).isTrue();
        assertThat(client.testConnection().ok()).isTrue();
    }

    @Test
    void duplicateDocumentIsLookedUp() {
        gsp.addBill("331000000777", "INV-1", SENDER, RECEIVER, "21/12/2026");

        PartAResult ours = refused("604");
        assertThat(ours.success()).isTrue();
        assertThat(ours.ewayBillNumber()).isEqualTo("331000000777");

        gsp.billsByDocument().clear();
        PartAResult someoneElses = refused("604");
        assertThat(someoneElses.failureKind()).isEqualTo(FailureKind.REJECTED);
        assertThat(someoneElses.failureReason()).contains("already has an E-Way Bill");
    }

    @Test
    void lookupFindsOnlyTheSameCustomersBill() {
        assertThat(client.findByDocument(lookup(SENDER)).found()).isFalse();
        assertThat(client.findByDocument(lookup(SENDER)).failureReason()).as("a clear no").isNull();

        gsp.addBill("331000000777", "INV-1", SENDER, RECEIVER, "21/12/2026");
        assertThat(client.findByDocument(lookup(SENDER)).ewayBillNumber()).isEqualTo("331000000777");

        var other = client.findByDocument(lookup("29AAGCB7383J1Z4"));
        assertThat(other.found()).as("another customer's bill with the same invoice number").isFalse();
        assertThat(other.failureReason()).contains("331000000777");
    }

    @Test
    void lookupWithoutAnAnswerIsNotANo() {
        gsp.mode(FakeGsp.Mode.DOWN);

        assertThat(client.findByDocument(lookup(SENDER)).failureReason()).isNotBlank();
        assertThat(client.findVehicle("331000000001", "MH12AB1234").failureReason()).isNotBlank();
        assertThat(client.findByDocument(lookup(SENDER)).failureKind()).isNotNull().isNotEqualTo(FailureKind.UNKNOWN);
        assertThat(client.findVehicle("331000000001", "MH12AB1234").failureKind()).isNotEqualTo(FailureKind.UNKNOWN);
        assertThat(client.getStatus("331000000001").failureKind()).isNotNull();
    }

    @Test
    void vehicleSentReturnsValidity() {
        client.generatePartA(bill());

        PartBResult r = client.updatePartB(vehicle("331000000001"));

        assertThat(r.success()).isTrue();
        assertThat(r.validUntil()).isEqualTo(Instant.parse("2027-01-05T18:29:00Z"));
    }

    @Test
    void vehicleFoundInDetails() {
        client.generatePartA(bill());
        assertThat(client.findVehicle("331000000001", "MH12AB1234").found()).isFalse();

        client.updatePartB(vehicle("331000000001"));
        gsp.details("331000000001").put("validUpto", "05/01/2027 11:59:00 PM");

        var found = client.findVehicle("331000000001", "mh 12 ab 1234");
        assertThat(found.found()).isTrue();
        assertThat(found.validUntil()).isEqualTo(Instant.parse("2027-01-05T18:29:00Z"));
    }

    @Test
    void discardedStatus() {
        client.generatePartA(bill());
        gsp.details("331000000001").put("status", "DIS");

        assertThat(client.getStatus("331000000001").found()).isTrue();
        assertThat(client.getStatus("331000000001").remoteStatus()).isEqualTo("DIS");
    }

    @Test
    void replyWithoutNumberIsUnknown() {
        gsp.reply(Map.of("alert", ""));

        assertThat(client.generatePartA(bill()).failureKind()).isEqualTo(FailureKind.UNKNOWN);
    }

    @Test
    void cancelsAndExtends() {
        assertThat(client.cancel(new CancelRequest("331000000001", "DUPLICATE", null, "r")).success()).isTrue();
        assertThat(client.extend(new ExtendRequest("331000000001", "MH12AB1234", "Pune", "27", "411001", 100,
                "ACCIDENT", "breakdown", "r")).validUntil()).isEqualTo(Instant.parse("2027-01-06T18:29:00Z"));

        gsp.refuse("316");
        assertThat(client.cancel(new CancelRequest("331000000001", "DUPLICATE", null, "r")).errorCode())
                .isEqualTo("316");
    }
}
