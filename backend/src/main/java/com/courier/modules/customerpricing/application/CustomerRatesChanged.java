package com.courier.modules.customerpricing.application;

import java.util.UUID;

/**
 * Some TBB customer rate of {@code companyId} was added or changed — a zone, a zone's places,
 * a zone rate, a customer box rate (by hand, Excel import or copy). Published at most once per
 * transaction per company by {@link CustomerRateChangeNotifier}; listeners act after commit
 * (Shipment Booking re-prices its "Rate Not Setup" shipments).
 */
public record CustomerRatesChanged(UUID companyId) {
}
