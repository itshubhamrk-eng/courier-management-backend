package com.courier.modules.ewaybill.infrastructure;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * A generic REST/JSON adapter for a government/GSP E-Way Bill API, enabled only via
 * {@code app.ewaybill.gsp.enabled=true} with real credentials configured (see
 * {@code EwayBillProviderConfig} — this bean does not even exist otherwise).
 *
 * <p><b>This is a generic shape, not a specific vendor's contract.</b> No two GSPs
 * expose identical request/response fields; the exact field names below
 * ({@code ewayBillNo}, {@code validUpto}, ...) are the common denominator across most
 * NIC-compatible GSP APIs, but must be reconciled against whichever vendor's real API
 * documentation is in hand before this is switched on in production. Nothing here
 * fabricates a successful response — every branch that cannot positively confirm
 * success returns a failure outcome instead.
 *
 * <p>Every public method catches its own exceptions (timeout, connection refused, 4xx/
 * 5xx, malformed response) and converts them to a failure outcome — this class must
 * never throw, because {@code EwayBillServiceImpl}'s callers (shipment booking,
 * manifest dispatch) must never have their own transaction affected by a government API
 * being unreachable. The client secret/password are sent only as request headers/body
 * to the configured {@code baseUrl}, never logged, never included in any outcome
 * returned to the caller.
 */
@Slf4j
public class EwayBillGspProvider implements EwayBillProvider {

    private static final String NAME = "GSP";
    /** Header for the per-attempt request id. Generic; confirm against the chosen GSP. */
    private static final String REQUEST_ID_HEADER = "X-Request-Id";

    /**
     * Where and as whom to call. Built from {@code app.ewaybill.gsp.*} for the deployment's own
     * account, or from a company's {@code company_ewaybill_config} row plus the deployment's
     * endpoint for that GSP. {@link #toString()} leaves the secrets out.
     */
    public record Settings(String providerName, String baseUrl, String clientId, String clientSecret,
                           String username, String password, String gstin,
                           String partAPath, String partBPath, String statusPath, String cancelPath,
                           Duration connectTimeout, Duration readTimeout) {
        @Override
        public String toString() {
            return "Settings[providerName=" + providerName + ", baseUrl=" + baseUrl + ", gstin=" + gstin + "]";
        }

        static Settings of(EwayBillGspProperties p) {
            return new Settings(NAME, p.getBaseUrl(), p.getClientId(), p.getClientSecret(), p.getUsername(),
                    p.getPassword(), p.getGstin(), p.getPartAPath(), p.getPartBPath(), p.getStatusPath(),
                    p.getCancelPath(), p.getConnectTimeout(), p.getReadTimeout());
        }
    }

    private final Settings properties;
    private final String name;
    private final RestClient restClient;

    public EwayBillGspProvider(EwayBillGspProperties properties, RestClient.Builder builder) {
        this(Settings.of(properties), builder);
    }

    public EwayBillGspProvider(Settings settings, RestClient.Builder builder) {
        this.properties = settings;
        this.name = settings.providerName() == null ? NAME : settings.providerName();
        // Timeouts are applied here: without them a hung GSP would hold a worker thread forever.
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(settings.connectTimeout() == null ? Duration.ofSeconds(5) : settings.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(settings.readTimeout() == null ? Duration.ofSeconds(15) : settings.readTimeout());
        RestClient.Builder b = builder.clone()
                .requestFactory(requestFactory)
                .baseUrl(settings.baseUrl())
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader("client-id", settings.clientId())
                .defaultHeader("client-secret", settings.clientSecret())
                .defaultHeader("gstin", settings.gstin());
        if (settings.username() != null && !settings.username().isBlank()) {
            b.defaultHeader("username", settings.username());
        }
        if (settings.password() != null && !settings.password().isBlank()) {
            b.defaultHeader("password", settings.password());
        }
        this.restClient = b.build();
    }

    /**
     * True when the request may have reached the provider and been acted on: the read timed
     * out, or the connection dropped after sending. A refused or timed-out connect never
     * sent anything, so it is a plain failure.
     */
    static boolean mayHaveGoneThrough(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.net.http.HttpConnectTimeoutException || t instanceof java.net.ConnectException
                    || t instanceof java.net.UnknownHostException) {
                return false;
            }
            if (t instanceof java.net.SocketTimeoutException || t instanceof java.net.http.HttpTimeoutException
                    || t instanceof java.io.EOFException) {
                return true;
            }
        }
        return false;
    }

    /** What kind of failure an exception from the HTTP call was. */
    static FailureKind kindOf(Throwable e) {
        if (e instanceof RestClientResponseException answered) {
            int status = answered.getStatusCode().value();
            if (status == 401 || status == 403) return FailureKind.ACCOUNT;
            // 504: a gateway in between gave up waiting, so the call may have gone through.
            if (status == 504) return FailureKind.UNKNOWN;
            return status >= 500 ? FailureKind.UNAVAILABLE : FailureKind.REJECTED;
        }
        if (mayHaveGoneThrough(e)) {
            return FailureKind.UNKNOWN;
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.net.http.HttpConnectTimeoutException || t instanceof java.net.ConnectException
                    || t instanceof java.net.UnknownHostException) {
                return FailureKind.UNAVAILABLE;
            }
            // Dropped in the middle: it may have been acted on.
            if (t instanceof java.net.SocketException) return FailureKind.UNKNOWN;
        }
        return FailureKind.REJECTED;
    }

    private static String reasonFor(FailureKind kind, String unknown) {
        return switch (kind) {
            case UNKNOWN -> unknown;
            case UNAVAILABLE -> "The E-Way Bill provider could not be reached.";
            case ACCOUNT -> "The E-Way Bill provider refused the account's login.";
            case REJECTED -> "The E-Way Bill provider rejected the request.";
        };
    }

    @Override
    public PartAResult generatePartA(PartARequest request) {
        Map<String, Object> body = new HashMap<>();
        body.put("invoiceNo", request.invoiceNumber());
        body.put("invoiceDate", request.invoiceDate());
        body.put("invoiceValue", request.invoiceValue());
        body.put("docType", request.documentType());
        body.put("fromGstin", request.consignorGstin());
        body.put("fromTrdName", request.consignorName());
        body.put("fromAddr", request.consignorAddress());
        body.put("fromPincode", request.consignorPincode());
        body.put("toGstin", request.consigneeGstin());
        body.put("toTrdName", request.consigneeName());
        body.put("toAddr", request.consigneeAddress());
        body.put("toPincode", request.consigneePincode());
        body.put("productDesc", request.productDescription());

        try {
            Map<?, ?> response = restClient.post().uri(properties.partAPath())
                    .header(REQUEST_ID_HEADER, nullToEmpty(request.requestId()))
                    .body(body).retrieve().body(Map.class);
            if (response == null || response.get("ewayBillNo") == null) {
                return PartAResult.failure(name, "The E-Way Bill provider returned no E-Way Bill number.");
            }
            return PartAResult.success(
                    String.valueOf(response.get("ewayBillNo")),
                    parseInstant(response.get("validFrom")),
                    parseInstant(response.get("validUpto")),
                    name,
                    response.get("referenceId") == null ? null : String.valueOf(response.get("referenceId")));
        } catch (Exception e) {
            log.error("E-Way Bill GSP Part-A call failed for invoice {}: {}",
                    request.invoiceNumber(), e.getClass().getSimpleName());
            FailureKind kind = kindOf(e);
            return PartAResult.of(kind, name, reasonFor(kind, "The E-Way Bill provider did not answer in time; "
                    + "the bill may have been raised. It is looked up before any retry."), null);
        }
    }

    @Override
    public PartBResult updatePartB(PartBRequest request) {
        Map<String, Object> body = new HashMap<>();
        body.put("ewayBillNo", request.ewayBillNumber());
        body.put("vehicleNo", request.vehicleNumber());
        body.put("transporterId", request.transporterId());
        body.put("transMode", request.transportMode());

        try {
            Map<?, ?> response = restClient.post().uri(properties.partBPath())
                    .header(REQUEST_ID_HEADER, nullToEmpty(request.requestId()))
                    .body(body).retrieve().body(Map.class);
            if (response == null || !Boolean.TRUE.equals(response.get("success"))) {
                return PartBResult.failure("The E-Way Bill provider refused the transport update.");
            }
            return PartBResult.success(
                    response.get("referenceId") == null ? null : String.valueOf(response.get("referenceId")),
                    parseInstant(response.get("validFrom")), parseInstant(response.get("validUpto")));
        } catch (Exception e) {
            log.error("E-Way Bill GSP Part-B call failed for {}: {}", request.ewayBillNumber(),
                    e.getClass().getSimpleName());
            FailureKind kind = kindOf(e);
            return PartBResult.of(kind, reasonFor(kind, "The E-Way Bill provider did not answer in time; "
                    + "the vehicle may have been updated."), null);
        }
    }

    @Override
    public StatusResult getStatus(String ewayBillNumber) {
        try {
            Map<?, ?> response = restClient.get()
                    .uri(properties.statusPath() + "/{no}", ewayBillNumber)
                    .retrieve().body(Map.class);
            if (response == null || response.get("status") == null) {
                return StatusResult.notFound();
            }
            return new StatusResult(true, String.valueOf(response.get("status")),
                    response.get("detail") == null ? null : String.valueOf(response.get("detail")));
        } catch (Exception e) {
            log.warn("E-Way Bill GSP status check failed for {}: {}", ewayBillNumber, e.getClass().getSimpleName());
            FailureKind kind = kindOf(e);
            return StatusResult.failure(kind, reasonFor(kind, "The E-Way Bill provider did not answer in time."));
        }
    }

    @Override
    public CancelResult cancel(CancelRequest request) {
        String ewayBillNumber = request.ewayBillNumber();
        Map<String, Object> body = Map.of("ewayBillNo", ewayBillNumber,
                "cancelReason", nullToEmpty(request.reasonCode()),
                "cancelRemarks", nullToEmpty(request.remarks()));
        try {
            Map<?, ?> response = restClient.post().uri(properties.cancelPath())
                    .header(REQUEST_ID_HEADER, nullToEmpty(request.requestId()))
                    .body(body).retrieve().body(Map.class);
            if (response == null || !Boolean.TRUE.equals(response.get("success"))) {
                return CancelResult.failure("The E-Way Bill provider refused the cancellation.");
            }
            return CancelResult.ok();
        } catch (Exception e) {
            log.error("E-Way Bill GSP cancel call failed for {}: {}", ewayBillNumber, e.getClass().getSimpleName());
            FailureKind kind = kindOf(e);
            return CancelResult.of(kind, reasonFor(kind, "The E-Way Bill provider did not answer in time; "
                    + "the bill may have been cancelled."), null);
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static Instant parseInstant(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(String.valueOf(value));
        } catch (Exception e) {
            return null;
        }
    }
}
