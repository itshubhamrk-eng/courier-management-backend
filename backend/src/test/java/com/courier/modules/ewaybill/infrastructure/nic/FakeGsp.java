package com.courier.modules.ewaybill.infrastructure.nic;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider.FailureKind;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A pretend GSP for tests: a real HTTP server keeping bills by document, plus the transport
 * that talks to it. It proves our own logic only; real acceptance is shown in a GSP sandbox.
 */
public final class FakeGsp implements AutoCloseable {

    public enum Mode { OK, REFUSE, TIMEOUT_AFTER_SAVING, DOWN, BAD_LOGIN }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final HttpServer server;
    private final AtomicInteger generateCalls = new AtomicInteger();
    private final AtomicInteger calls = new AtomicInteger();
    private final Map<String, String> billsByDocument = new ConcurrentHashMap<>();
    /** Bill number to what GET_DETAILS answers. */
    private final Map<String, Map<String, Object>> details = new ConcurrentHashMap<>();
    private volatile Mode mode = Mode.OK;
    private volatile String refusal;
    private volatile Map<String, Object> cannedReply;

    public FakeGsp() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    public FakeGsp mode(Mode mode) {
        this.mode = mode;
        return this;
    }

    public FakeGsp refuse(String code) {
        this.refusal = code;
        return mode(Mode.REFUSE);
    }

    /** The next successful replies are exactly this. */
    public FakeGsp reply(Map<String, Object> body) {
        this.cannedReply = body;
        return this;
    }

    public int generateCalls() {
        return generateCalls.get();
    }

    public int calls() {
        return calls.get();
    }

    public Map<String, String> billsByDocument() {
        return billsByDocument;
    }

    public Map<String, Object> details(String number) {
        return details.get(number);
    }

    /** A bill already in the government system. */
    public void addBill(String number, String docNo, String fromGstin, String toGstin, String docDate) {
        Map<String, Object> bill = new LinkedHashMap<>();
        bill.put("ewbNo", Long.valueOf(number));
        bill.put("docNo", docNo);
        bill.put("docDate", docDate);
        bill.put("fromGstin", fromGstin);
        bill.put("toGstin", toGstin);
        bill.put("status", "ACT");
        bill.put("VehiclListDetails", new ArrayList<>());
        details.put(number, bill);
        billsByDocument.put(docNo, number);
    }

    @SuppressWarnings("unchecked")
    private void handle(HttpExchange exchange) throws IOException {
        calls.incrementAndGet();
        String action = exchange.getRequestURI().getPath().substring(1);
        Map<String, Object> body = JSON.readValue(exchange.getRequestBody().readAllBytes(), MAP);
        if (mode == Mode.BAD_LOGIN) {
            answer(exchange, 401, Map.of("code", "102", "message", "Invalid Password"));
            return;
        }
        if (mode == Mode.DOWN) {
            answer(exchange, 503, Map.of());
            return;
        }
        if ("LOGIN".equals(action)) {
            answer(exchange, 200, Map.of());
            return;
        }
        if (mode == Mode.REFUSE && !action.startsWith("GET_")) {
            answer(exchange, 400, Map.of("code", refusal, "message", "Refused with " + refusal));
            return;
        }
        Map<String, Object> reply;
        switch (action) {
            case "GENERATE" -> {
                generateCalls.incrementAndGet();
                String number = String.valueOf(331000000000L + generateCalls.get());
                addBill(number, (String) body.get("docNo"), (String) body.get("fromGstin"),
                        (String) body.get("toGstin"), (String) body.get("docDate"));
                reply = Map.of("ewayBillNo", Long.valueOf(number), "ewayBillDate", "21/12/2026 10:30:00 AM");
            }
            case "UPDATE_VEHICLE" -> {
                String number = String.valueOf(body.get("ewbNo"));
                if (details.containsKey(number)) {
                    ((List<Object>) details.get(number).get("VehiclListDetails"))
                            .add(Map.of("vehicleNo", body.get("vehicleNo")));
                }
                reply = Map.of("vehUpdDate", "21/12/2026 10:56:00 AM", "validUpto", "05/01/2027 11:59:00 PM");
            }
            case "EXTEND" -> reply = Map.of("ewayBillNo", body.get("ewbNo"), "validUpto", "06/01/2027 11:59:00 PM");
            case "GET_BY_DOCUMENT" -> {
                String number = billsByDocument.get((String) body.get("docNo"));
                if (number == null) {
                    answer(exchange, 400, Map.of("code", "418", "message", "No record found"));
                    return;
                }
                reply = Map.of("ewayBillNo", Long.valueOf(number));
            }
            case "GET_DETAILS" -> reply = details.get(String.valueOf(body.get("ewbNo")));
            default -> reply = Map.of("ewayBillNo", body.get("ewbNo"));
        }
        if (mode == Mode.TIMEOUT_AFTER_SAVING && !action.startsWith("GET_")) {
            sleep(1500);
        }
        answer(exchange, 200, cannedReply != null ? cannedReply : reply);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void answer(HttpExchange exchange, int status, Map<String, Object> body) {
        try (exchange) {
            byte[] bytes = JSON.writeValueAsBytes(body);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        } catch (IOException ignored) {
            // The caller gave up waiting: that is what TIMEOUT_AFTER_SAVING is for.
        }
    }

    /** What a real GSP's transport will be: address, login and envelope. */
    public NicTransport transport() {
        return new NicTransport() {
            private final HttpClient http = HttpClient.newHttpClient();

            @Override
            public Map<String, Object> send(NicAction action, Map<String, Object> body, String requestId) {
                return call(action.name(), body);
            }

            @Override
            public void login() {
                call("LOGIN", Map.of());
            }

            private Map<String, Object> call(String path, Map<String, Object> body) {
                try {
                    HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(
                                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/" + path))
                            .timeout(Duration.ofMillis(500))
                            .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build(),
                            HttpResponse.BodyHandlers.ofByteArray());
                    Map<String, Object> reply = JSON.readValue(response.body(), MAP);
                    if (response.statusCode() == 200) return reply;
                    FailureKind kind = response.statusCode() == 401 ? FailureKind.ACCOUNT
                            : response.statusCode() >= 500 ? FailureKind.UNAVAILABLE : FailureKind.REJECTED;
                    throw new NicTransportException(kind, (String) reply.get("code"), (String) reply.get("message"));
                } catch (HttpTimeoutException e) {
                    throw new NicTransportException(FailureKind.UNKNOWN, null, "No answer in time");
                } catch (ConnectException e) {
                    throw new NicTransportException(FailureKind.UNAVAILABLE, null, "Could not connect");
                } catch (IOException e) {
                    throw new NicTransportException(FailureKind.UNKNOWN, null, "Connection dropped");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new NicTransportException(FailureKind.UNKNOWN, null, "Interrupted");
                }
            }
        };
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
