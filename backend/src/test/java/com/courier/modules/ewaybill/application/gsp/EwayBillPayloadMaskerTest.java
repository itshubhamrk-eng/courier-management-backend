package com.courier.modules.ewaybill.application.gsp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EwayBillPayloadMaskerTest {

    private final EwayBillPayloadMasker masker = new EwayBillPayloadMasker(new ObjectMapper().findAndRegisterModules());

    @Test
    @DisplayName("credential-like values are masked at any depth; other values stay")
    void masksCredentials() {
        String json = masker.toMaskedJson(Map.of(
                "invoiceNo", "INV-1",
                "password", "hunter2",
                "auth", Map.of("access_token", "abc", "appKey", "k", "sek", "s"),
                "list", List.of(Map.of("clientSecret", "x", "hsn", "8471"))));

        assertThat(json).contains("INV-1").contains("8471")
                .doesNotContain("hunter2").doesNotContain("\"abc\"").doesNotContain("\"k\"")
                .doesNotContain("\"x\"");
        assertThat(json.split("\\*\\*\\*", -1)).hasSize(6);
    }

    @Test
    @DisplayName("null stays null and long payloads are cut")
    void nullAndLong() {
        assertThat(masker.toMaskedJson(null)).isNull();
        String json = masker.toMaskedJson(Map.of("x", "y".repeat(EwayBillPayloadMasker.MAX_LENGTH + 10)));
        assertThat(json).endsWith("(truncated)");
        assertThat(json.length()).isLessThan(EwayBillPayloadMasker.MAX_LENGTH + 20);
    }

    @Test
    @DisplayName("which keys count as sensitive")
    void sensitiveKeys() {
        assertThat(EwayBillPayloadMasker.isSensitive("Authorization")).isTrue();
        assertThat(EwayBillPayloadMasker.isSensitive("otp")).isTrue();
        assertThat(EwayBillPayloadMasker.isSensitive("api_key")).isTrue();
        assertThat(EwayBillPayloadMasker.isSensitive("ewayBillNumber")).isFalse();
        assertThat(EwayBillPayloadMasker.isSensitive("consignorGstin")).isFalse();
    }
}
