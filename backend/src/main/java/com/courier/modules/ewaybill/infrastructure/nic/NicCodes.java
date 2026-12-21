package com.courier.modules.ewaybill.infrastructure.nic;

import java.util.Map;
import java.util.Set;

/** The government E-Way Bill API's codes for this system's names (API documentation v1.03). */
final class NicCodes {

    static final String ROAD = "1";
    static final String REGULAR_VEHICLE = "R";
    /** Part-B reasons: the first vehicle, and a change of vehicle on the way. */
    static final String FIRST_TIME = "4";
    static final String TRANSSHIPMENT = "2";

    /** A bill already exists for this document. */
    static final String DUPLICATE_DOCUMENT = "604";
    /** "No record found". Other lookup refusals do not prove that no bill exists. */
    static final Set<String> NOT_FOUND = Set.of("418");

    private static final Map<String, String> SUPPLY = Map.of("OUTWARD", "O", "INWARD", "I");
    private static final Map<String, String> SUB_SUPPLY = Map.ofEntries(
            Map.entry("SUPPLY", "1"), Map.entry("IMPORT", "2"), Map.entry("EXPORT", "3"),
            Map.entry("JOB_WORK", "4"), Map.entry("FOR_OWN_USE", "5"), Map.entry("JOB_WORK_RETURNS", "6"),
            Map.entry("SALES_RETURN", "7"), Map.entry("OTHERS", "8"), Map.entry("SKD_CKD_LOTS", "9"),
            Map.entry("LINE_SALES", "10"), Map.entry("RECIPIENT_NOT_KNOWN", "11"),
            Map.entry("EXHIBITION_OR_FAIRS", "12"));
    private static final Map<String, String> DOCUMENT = Map.of("INVOICE", "INV", "BILL_OF_SUPPLY", "BIL",
            "BILL_OF_ENTRY", "BOE", "DELIVERY_CHALLAN", "CHL", "OTHERS", "OTH");
    private static final Map<String, Integer> TRANSACTION = Map.of("REGULAR", 1, "BILL_TO_SHIP_TO", 2,
            "BILL_FROM_DISPATCH_FROM", 3, "COMBINATION", 4);
    private static final Map<String, Integer> CANCEL = Map.of("DUPLICATE", 1, "ORDER_CANCELLED", 2,
            "DATA_ENTRY_MISTAKE", 3, "OTHERS", 4);
    private static final Map<String, Integer> EXTEND = Map.of("NATURAL_CALAMITY", 1, "LAW_AND_ORDER", 2,
            "TRANSSHIPMENT", 4, "ACCIDENT", 5, "OTHERS", 99);

    private NicCodes() {
    }

    static String supply(String name) {
        return code(SUPPLY, name, "OUTWARD", "supply type");
    }

    static String subSupply(String name) {
        return code(SUB_SUPPLY, name, "SUPPLY", "sub-supply type");
    }

    static String document(String name) {
        return code(DOCUMENT, name, "INVOICE", "document type");
    }

    static int transaction(String name) {
        return code(TRANSACTION, name, "REGULAR", "transaction type");
    }

    static int cancelReason(String name) {
        return code(CANCEL, name, "OTHERS", "cancel reason");
    }

    static int extendReason(String name) {
        return code(EXTEND, name, "OTHERS", "extension reason");
    }

    private static <C> C code(Map<String, C> codes, String name, String fallback, String what) {
        C code = codes.get(name == null || name.isBlank() ? fallback : name);
        if (code == null) {
            throw new IllegalArgumentException("The E-Way Bill system has no code for " + what + " " + name);
        }
        return code;
    }
}
