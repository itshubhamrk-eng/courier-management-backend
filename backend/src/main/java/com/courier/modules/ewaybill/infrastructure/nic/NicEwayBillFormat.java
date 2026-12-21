package com.courier.modules.ewaybill.infrastructure.nic;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider.CancelRequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.ExtendRequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.Line;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.PartARequest;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.PartBRequest;
import com.courier.shared.gst.Gstin;
import com.fasterxml.jackson.databind.util.RawValue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bodies of the government E-Way Bill API's calls, as its documentation (v1.03) states them.
 * Pure mapping: no login, no address, no encryption. Bill numbers are written as the digits
 * they are, so 12 and 14 digits both work.
 */
public class NicEwayBillFormat {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    /** Replies write 10:30:00 AM, 23:59:00 PM and 12.00:00 PM. */
    private static final Pattern TIME = Pattern.compile(
            "^(\\d{2})/(\\d{2})/(\\d{4})\\s+(\\d{1,2})[:.](\\d{2})(?:[:.](\\d{2}))?\\s*(AM|PM)?$",
            Pattern.CASE_INSENSITIVE);

    private static final int NAME = 100;
    private static final int ADDRESS_LINE = 120;
    private static final int PLACE = 50;
    private static final int REMARKS = 50;

    public Map<String, Object> partA(PartARequest r) {
        Map<String, Object> body = new LinkedHashMap<>();
        String subSupply = NicCodes.subSupply(r.subSupplyType());
        body.put("supplyType", NicCodes.supply(r.supplyType()));
        body.put("subSupplyType", subSupply);
        body.put("subSupplyDesc", "8".equals(subSupply) ? "Others" : "");
        body.put("docType", NicCodes.document(r.documentType()));
        body.put("docNo", isBlank(r.documentNumber()) ? r.invoiceNumber() : r.documentNumber());
        LocalDate documentDate = r.documentDate() != null ? r.documentDate() : r.invoiceDate();
        body.put("docDate", DATE.format(documentDate));
        party(body, "from", "From", r.consignorGstin(), r.consignorTradeName(), r.consignorName(),
                r.consignorAddress(), r.consignorPlace(), r.consignorPincode(), r.consignorStateCode());
        party(body, "to", "To", r.consigneeGstin(), r.consigneeTradeName(), r.consigneeName(),
                r.consigneeAddress(), r.consigneePlace(), r.consigneePincode(), r.consigneeStateCode());
        body.put("transactionType", NicCodes.transaction(r.transactionType()));
        body.put("otherValue", 0);
        body.put("totalValue", money(r.taxableValue()));
        body.put("cgstValue", money(r.cgstAmount()));
        body.put("sgstValue", money(r.sgstAmount()));
        body.put("igstValue", money(r.igstAmount()));
        body.put("cessValue", money(r.cessAmount()));
        body.put("cessNonAdvolValue", 0);
        body.put("totInvValue", money(r.invoiceValue()));
        // Transporter named, vehicle left blank: Part-A only. The vehicle follows at dispatch.
        body.put("transporterId", nullToEmpty(r.transporterId()));
        body.put("transporterName", "");
        body.put("transDocNo", "");
        body.put("transMode", "");
        // 0 asks the government system to use its own distance between the two pincodes.
        body.put("transDistance", String.valueOf(r.distanceKm() == null ? 0 : r.distanceKm()));
        body.put("transDocDate", "");
        body.put("vehicleNo", "");
        body.put("vehicleType", "");
        body.put("itemList", r.lines().stream().map(NicEwayBillFormat::item).toList());
        return body;
    }

    private static void party(Map<String, Object> body, String prefix, String actual, String gstin, String tradeName,
                              String name, String address, String place, String pincode, String stateCode) {
        String text = nullToEmpty(address).trim();
        body.put(prefix + "Gstin", isBlank(gstin) ? Gstin.URP : gstin);
        body.put(prefix + "TrdName", cut(isBlank(tradeName) ? name : tradeName, NAME));
        body.put(prefix + "Addr1", cut(text, ADDRESS_LINE));
        body.put(prefix + "Addr2", text.length() <= ADDRESS_LINE ? "" : cut(text.substring(ADDRESS_LINE), ADDRESS_LINE));
        body.put(prefix + "Place", cut(place, PLACE));
        body.put(prefix + "Pincode", Integer.valueOf(pincode.trim()));
        body.put("act" + actual + "StateCode", Integer.valueOf(stateCode));
        body.put(prefix + "StateCode", Integer.valueOf(stateCode));
    }

    private static Map<String, Object> item(Line line) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("productName", cut(line.productName(), NAME));
        item.put("productDesc", cut(line.productName(), NAME));
        item.put("hsnCode", Integer.valueOf(line.hsnCode()));
        item.put("quantity", zeroIfNull(line.quantity()));
        item.put("qtyUnit", nullToEmpty(line.quantityUnit()));
        item.put("cgstRate", zeroIfNull(line.cgstRate()));
        item.put("sgstRate", zeroIfNull(line.sgstRate()));
        item.put("igstRate", zeroIfNull(line.igstRate()));
        item.put("cessRate", zeroIfNull(line.cessRate()));
        item.put("cessNonadvol", 0);
        item.put("taxableAmount", money(line.taxableValue()));
        return item;
    }

    public Map<String, Object> partB(PartBRequest r) {
        boolean first = r.leg() <= 1;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ewbNo", number(r.ewayBillNumber()));
        body.put("vehicleNo", r.vehicleNumber());
        body.put("fromPlace", cut(r.fromPlace(), PLACE));
        body.put("fromState", Integer.valueOf(r.fromStateCode()));
        body.put("reasonCode", first ? NicCodes.FIRST_TIME : NicCodes.TRANSSHIPMENT);
        body.put("reasonRem", first ? "First vehicle" : "Vehicle changed for the next leg");
        body.put("transDocNo", "");
        body.put("transDocDate", "");
        body.put("transMode", NicCodes.ROAD);
        body.put("vehicleType", NicCodes.REGULAR_VEHICLE);
        return body;
    }

    public Map<String, Object> cancel(CancelRequest r) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ewbNo", number(r.ewayBillNumber()));
        body.put("cancelRsnCode", NicCodes.cancelReason(r.reasonCode()));
        body.put("cancelRmrk", cut(r.remarks(), REMARKS));
        return body;
    }

    public Map<String, Object> extend(ExtendRequest r) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ewbNo", number(r.ewayBillNumber()));
        body.put("vehicleNo", r.vehicleNumber());
        body.put("fromPlace", cut(r.fromPlace(), PLACE));
        body.put("fromState", Integer.valueOf(r.fromStateCode()));
        body.put("fromPincode", Integer.valueOf(r.fromPincode()));
        body.put("remainingDistance", r.remainingKm());
        body.put("transDocNo", "");
        body.put("transDocDate", "");
        body.put("transMode", NicCodes.ROAD);
        body.put("extnRsnCode", NicCodes.extendReason(r.reasonCode()));
        body.put("extnRemarks", cut(r.remarks(), REMARKS));
        // M: on the move by road. Goods lying in a warehouse need another mode, which is not used here.
        body.put("consignmentStatus", "M");
        body.put("transitType", "");
        body.put("addressLine1", "");
        body.put("addressLine2", "");
        body.put("addressLine3", "");
        return body;
    }

    /** A reply's time, which is India time. Null when absent or not readable. */
    public static Instant parseTime(String text) {
        Matcher m = text == null ? null : TIME.matcher(text.trim());
        if (m == null || !m.matches()) {
            return null;
        }
        int hour = Integer.parseInt(m.group(4));
        // The system also writes 23:59:00 PM: AM and PM only mean something up to 12.
        if ("PM".equalsIgnoreCase(m.group(7)) && hour < 12) hour += 12;
        if ("AM".equalsIgnoreCase(m.group(7)) && hour == 12) hour = 0;
        try {
            return LocalDateTime.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(1)), hour, Integer.parseInt(m.group(5)),
                    m.group(6) == null ? 0 : Integer.parseInt(m.group(6))).atZone(INDIA).toInstant();
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** The API wants a JSON number; the digits are written as they are, never parsed. */
    static RawValue number(String ewayBillNumber) {
        if (ewayBillNumber == null || !ewayBillNumber.matches("\\d{12}|\\d{14}")) {
            throw new IllegalArgumentException("Not an E-Way Bill number");
        }
        return new RawValue(ewayBillNumber);
    }

    private static BigDecimal money(BigDecimal value) {
        return zeroIfNull(value).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String cut(String value, int max) {
        String text = nullToEmpty(value).trim();
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
