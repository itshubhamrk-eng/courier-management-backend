package com.courier.modules.districtfreight.domain;

/** Where a booking's rate came from. STATION_* is the booking branch's own District Level
 *  Freight; DISTRICT_* is its home district's District to District rate; CUSTOMER_BOX is a per-box
 *  TBB customer's own box rate to the destination district; CP_BOX is a per-box CP's box rate to
 *  the destination district. */
public enum FreightRateSource {
    STATION_DISTRICT, STATION_STATE, DISTRICT_DISTRICT, DISTRICT_STATE, CUSTOMER_ZONE, MANUAL, CUSTOMER_BOX, CP_BOX;

    /** Freight is boxes x a box rate: it has no Rate/KG, and a typed one never applies. */
    public boolean isPerBox() {
        return this == CUSTOMER_BOX || this == CP_BOX;
    }
}
