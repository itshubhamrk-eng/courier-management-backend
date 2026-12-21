package com.courier.modules.ewaybill.infrastructure.nic;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider;
import com.courier.modules.ewaybill.domain.VehicleNumber;
import com.courier.modules.ewaybill.infrastructure.nic.NicTransport.NicAction;
import com.courier.shared.gst.Gstin;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The government E-Way Bill API over whichever GSP {@link NicTransport} speaks to. Not used
 * until a GSP is chosen: its factory will build this with the GSP's own transport.
 */
public class NicEwayBillClient implements EwayBillProvider {

    private final String name;
    private final NicTransport transport;
    private final NicEwayBillFormat format;

    public NicEwayBillClient(String name, NicTransport transport, NicEwayBillFormat format) {
        this.name = name;
        this.transport = transport;
        this.format = format;
    }

    @Override
    public PartAResult generatePartA(PartARequest request) {
        Map<String, Object> body = format.partA(request);
        try {
            Map<String, Object> reply = transport.send(NicAction.GENERATE, body, request.requestId());
            String number = digits(reply.get("ewayBillNo"));
            if (number == null) {
                // Marked successful, so the bill may well exist.
                return PartAResult.unknown(name, "The E-Way Bill system answered without a bill number.");
            }
            return PartAResult.success(number, time(reply, "ewayBillDate"), time(reply, "validUpto"), name, null);
        } catch (NicTransportException e) {
            return NicCodes.DUPLICATE_DOCUMENT.equals(e.errorCode()) ? existing(request, e)
                    : PartAResult.of(e.kind(), name, e.reason(), e.errorCode());
        }
    }

    /** The document already has a bill: ours from an earlier attempt, or one made elsewhere. */
    private PartAResult existing(PartARequest request, NicTransportException refusal) {
        LookupResult found = findByDocument(new LookupRequest(request.documentType(),
                isBlank(request.documentNumber()) ? request.invoiceNumber() : request.documentNumber(),
                request.documentDate() != null ? request.documentDate() : request.invoiceDate(),
                null, request.consignorGstin(), request.consigneeGstin(), request.requestId()));
        if (found.found()) {
            return PartAResult.success(found.ewayBillNumber(), found.validFrom(), found.validUntil(), name, null);
        }
        return PartAResult.rejected(name, "This document already has an E-Way Bill, which we did not make or could "
                + "not read. Find it on the portal and enter its number (" + refusal.errorCode() + ").",
                refusal.errorCode());
    }

    @Override
    public PartBResult updatePartB(PartBRequest request) {
        Map<String, Object> body = format.partB(request);
        try {
            Map<String, Object> reply = transport.send(NicAction.UPDATE_VEHICLE, body, request.requestId());
            return PartBResult.success(null, null, time(reply, "validUpto"));
        } catch (NicTransportException e) {
            return PartBResult.of(e.kind(), e.reason(), e.errorCode());
        }
    }

    @Override
    public StatusResult getStatus(String ewayBillNumber) {
        try {
            Map<String, Object> bill = details(ewayBillNumber, null);
            Object status = bill.get("status");
            return status == null ? StatusResult.notFound() : new StatusResult(true, status.toString().trim(), null);
        } catch (NicTransportException e) {
            return StatusResult.failure(e.kind(), e.reason());
        }
    }

    @Override
    public CancelResult cancel(CancelRequest request) {
        Map<String, Object> body = format.cancel(request);
        try {
            transport.send(NicAction.CANCEL, body, request.requestId());
            return CancelResult.ok();
        } catch (NicTransportException e) {
            return CancelResult.of(e.kind(), e.reason(), e.errorCode());
        }
    }

    /**
     * We file as transporter for many customers, and the lookup knows only our GSTIN and the
     * document number. Two customers may both have an invoice "1", so the bill found is read and
     * must be for the same parties and date before it is taken as this one.
     */
    @Override
    public LookupResult findByDocument(LookupRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("docType", NicCodes.document(request.documentType()));
        body.put("docNo", request.documentNumber());
        try {
            Map<String, Object> reply = transport.send(NicAction.GET_BY_DOCUMENT, body, request.requestId());
            String number = digits(reply.get("ewayBillNo"));
            if (number == null) {
                return LookupResult.failure("The E-Way Bill system answered without a bill number.");
            }
            Map<String, Object> bill = details(number, request.requestId());
            if (!sameParty(request.consignorGstin(), bill.get("fromGstin"))
                    || !sameParty(request.consigneeGstin(), bill.get("toGstin"))
                    || !sameDate(request.documentDate(), bill.get("docDate"))) {
                return LookupResult.failure("Bill " + number + " has this document number but different parties or "
                        + "date");
            }
            return LookupResult.found(number, time(reply, "ewayBillDate"), time(reply, "validUpto"));
        } catch (NicTransportException e) {
            return e.kind() == FailureKind.REJECTED && NicCodes.NOT_FOUND.contains(e.errorCode())
                    ? LookupResult.notFound() : LookupResult.failure(e.kind(), e.reason());
        }
    }

    @Override
    public VehicleLookupResult findVehicle(String ewayBillNumber, String vehicleNumber) {
        try {
            Map<String, Object> bill = details(ewayBillNumber, null);
            // Spelt this way in the API.
            Object list = bill.get("VehiclListDetails");
            boolean found = list instanceof List<?> vehicles && vehicles.stream().anyMatch(v ->
                    v instanceof Map<?, ?> row && row.get("vehicleNo") != null
                            && VehicleNumber.normalize(row.get("vehicleNo").toString())
                                    .equals(VehicleNumber.normalize(vehicleNumber)));
            return found ? VehicleLookupResult.found(time(bill, "validUpto")) : VehicleLookupResult.notFound();
        } catch (NicTransportException e) {
            return VehicleLookupResult.failure(e.kind(), e.reason());
        }
    }

    @Override
    public ExtendResult extend(ExtendRequest request) {
        Map<String, Object> body = format.extend(request);
        try {
            return ExtendResult.ok(time(transport.send(NicAction.EXTEND, body, request.requestId()), "validUpto"));
        } catch (NicTransportException e) {
            return ExtendResult.failure(e.kind(), e.reason());
        }
    }

    @Override
    public ConnectionResult testConnection() {
        try {
            transport.login();
            return new ConnectionResult(true, true, "Login accepted.");
        } catch (NicTransportException e) {
            return new ConnectionResult(true, false, e.reason());
        }
    }

    private Map<String, Object> details(String ewayBillNumber, String requestId) {
        return transport.send(NicAction.GET_DETAILS, Map.of("ewbNo", NicEwayBillFormat.number(ewayBillNumber)),
                requestId);
    }

    private static boolean sameParty(String ours, Object theirs) {
        String expected = isBlank(ours) ? Gstin.URP : Gstin.normalize(ours);
        return theirs != null && expected.equals(Gstin.normalize(theirs.toString()));
    }

    private static boolean sameDate(LocalDate ours, Object theirs) {
        return ours != null && theirs != null && NicEwayBillFormat.DATE.format(ours).equals(theirs.toString().trim());
    }

    /** A bill number as text, whether the reply had it as text or as a number. */
    private static String digits(Object value) {
        if (value == null) return null;
        String text = value instanceof Double d ? new BigDecimal(d).toPlainString() : value.toString().trim();
        return text.matches("\\d{12}|\\d{14}") ? text : null;
    }

    private static Instant time(Map<String, Object> reply, String key) {
        Object value = reply.get(key);
        return value == null ? null : NicEwayBillFormat.parseTime(value.toString());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
