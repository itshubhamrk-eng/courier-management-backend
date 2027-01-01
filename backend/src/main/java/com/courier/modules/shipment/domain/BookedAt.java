package com.courier.modules.shipment.domain;

/** Where a shipment was booked: at the branch itself, or (hub bookings only) at the customer's premises. */
public enum BookedAt {
    HUB,
    CUSTOMER
}
