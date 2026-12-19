package com.courier.modules.shipment.domain;

import java.util.Optional;

/**
 * Two-digit GST state code for a pincode, from the platform's pincode / state masters
 * ({@code master_states.gst_state_code}). Empty when the pincode is not on file, its
 * area / city / district chain is incomplete, or its state has no GST code set.
 * Implemented in the master module.
 */
public interface GstStateLookupPort {

    Optional<String> gstStateCodeForPincode(String pincode);
}
