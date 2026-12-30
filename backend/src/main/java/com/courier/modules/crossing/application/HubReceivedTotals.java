package com.courier.modules.crossing.application;

import java.math.BigDecimal;

/** Totals over every receive scan the Hub Reports filter matches, not just one page. */
public record HubReceivedTotals(long count, long boxes, BigDecimal weight) {
}
