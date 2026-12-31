package com.courier.shared.exception;

/**
 * A TBB customer's own rate card cannot price this booking: none of its pricing zones covers
 * the destination, the zone has no active rate, no weight slab covers the weight, or (per-box
 * customer) there is no box rate for the lane. Still a 422 like any {@link BusinessRuleException},
 * with its own {@link ErrorCode#CUSTOMER_RATE_NOT_SET} so Shipment Booking can book a TBB
 * shipment as "Rate Not Setup" instead, and a screen can tell this case from any other refusal.
 *
 * <p>Thrown inside read-only transactional services that are called from the booking's own
 * transaction: every such method must list it (or {@link BusinessRuleException}) in
 * {@code noRollbackFor}, or catching it would still roll the booking back.
 */
public class CustomerRateNotSetException extends BusinessRuleException {

    public CustomerRateNotSetException(String message) {
        super(ErrorCode.CUSTOMER_RATE_NOT_SET, message);
    }
}
