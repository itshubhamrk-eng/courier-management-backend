package com.courier.modules.ewaybill.infrastructure;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider.FailureKind;
import com.courier.modules.ewaybill.application.provider.GspAccount;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EwayBillGspProviderTest {

    @Test
    @DisplayName("a read timeout may have gone through; a failed connect never sent anything")
    void timeoutClassification() {
        assertThat(EwayBillGspProvider.mayHaveGoneThrough(
                new ResourceAccessException("x", new SocketTimeoutException("Read timed out")))).isTrue();
        assertThat(EwayBillGspProvider.mayHaveGoneThrough(
                new ResourceAccessException("x", new HttpTimeoutException("request timed out")))).isTrue();
        assertThat(EwayBillGspProvider.mayHaveGoneThrough(
                new ResourceAccessException("x", new HttpConnectTimeoutException("connect timed out")))).isFalse();
        assertThat(EwayBillGspProvider.mayHaveGoneThrough(
                new ResourceAccessException("x", new ConnectException("refused")))).isFalse();
        assertThat(EwayBillGspProvider.mayHaveGoneThrough(new IOException("other"))).isFalse();
    }

    @Test
    @DisplayName("an unreachable host is a plain failure, not an unknown outcome")
    void unreachableIsPlainFailure() {
        EwayBillGspProvider provider = new EwayBillGspProvider(new EwayBillGspProvider.Settings("GENERIC",
                "http://127.0.0.1:9", "cid", "secret", null, null, "27AAPFU0939F1ZV", "/a", "/b", "/s", "/c",
                java.time.Duration.ofMillis(500), java.time.Duration.ofMillis(500)), RestClient.builder());

        var result = provider.updatePartB(new com.courier.modules.ewaybill.application.provider.EwayBillProvider
                .PartBRequest("123456789012", "MH12AB1234", null, "ROAD"));

        assertThat(result.success()).isFalse();
        assertThat(result.outcomeUnknown()).isFalse();
    }

    @Test
    @DisplayName("each kind of HTTP failure gets its own failure kind")
    void failureKinds() {
        assertThat(EwayBillGspProvider.kindOf(new ResourceAccessException("x", new ConnectException("refused"))))
                .isEqualTo(FailureKind.UNAVAILABLE);
        assertThat(EwayBillGspProvider.kindOf(status(503))).isEqualTo(FailureKind.UNAVAILABLE);
        assertThat(EwayBillGspProvider.kindOf(status(504))).as("the gateway gave up waiting; the bill may exist")
                .isEqualTo(FailureKind.UNKNOWN);
        assertThat(EwayBillGspProvider.kindOf(status(401))).isEqualTo(FailureKind.ACCOUNT);
        assertThat(EwayBillGspProvider.kindOf(status(403))).isEqualTo(FailureKind.ACCOUNT);
        assertThat(EwayBillGspProvider.kindOf(status(422))).isEqualTo(FailureKind.REJECTED);
        assertThat(EwayBillGspProvider.kindOf(new ResourceAccessException("x",
                new SocketTimeoutException("Read timed out")))).isEqualTo(FailureKind.UNKNOWN);
        assertThat(EwayBillGspProvider.kindOf(new ResourceAccessException("x",
                new java.net.SocketException("Connection reset")))).isEqualTo(FailureKind.UNKNOWN);
    }

    private static Exception status(int code) {
        return new org.springframework.web.client.RestClientResponseException("x", code, "x", null, null, null);
    }

    @Test
    @DisplayName("the generic factory needs the deployment's address for the account's mode, and client credentials")
    void factoryNeedsEndpointAndCredentials() {
        EwayBillGspProperties properties = new EwayBillGspProperties();
        GenericGspProviderFactory factory = new GenericGspProviderFactory(properties, RestClient.builder());
        GspAccount sandbox = new GspAccount(UUID.randomUUID(), 0L, UUID.randomUUID(), "27AAPFU0939F1ZV", false,
                "GENERIC", null, "u", "p", "cid", "secret");

        assertThatThrownBy(() -> factory.create(sandbox)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sandbox-base-url");

        EwayBillGspProperties.Endpoint endpoint = new EwayBillGspProperties.Endpoint();
        endpoint.setSandboxBaseUrl("https://sandbox.example.test");
        properties.getEndpoints().put("generic", endpoint);
        assertThat(factory.create(sandbox)).isInstanceOf(EwayBillGspProvider.class);

        GspAccount production = new GspAccount(UUID.randomUUID(), 0L, UUID.randomUUID(), "27AAPFU0939F1ZV", true,
                "GENERIC", null, "u", "p", "cid", "secret");
        assertThatThrownBy(() -> factory.create(production)).hasMessageContaining("production-base-url");

        GspAccount noClient = new GspAccount(UUID.randomUUID(), 0L, UUID.randomUUID(), "27AAPFU0939F1ZV", false,
                "GENERIC", null, "u", "p", null, null);
        assertThatThrownBy(() -> factory.create(noClient)).hasMessageContaining("client ID");
    }
}
