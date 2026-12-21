package com.courier.modules.ewaybill.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class EwayBillTest {

    private static EwayBill raised() {
        EwayBill bill = EwayBill.builder().status(EwayBillStatus.GENERATED).ewayBillNumber("123456789012").build();
        bill.setPartAGeneratedAt(Instant.now());
        return bill;
    }

    @Test
    void raisedByAmboxOnlyWhenProviderIssued() {
        EwayBill bill = raised();
        assertThat(bill.raisedByAmbox()).isTrue();

        bill.acceptTypedNumber();
        assertThat(bill.raisedByAmbox()).isFalse();

        EwayBill noNumber = raised();
        noNumber.setEwayBillNumber(null);
        assertThat(noNumber.raisedByAmbox()).isFalse();
    }

    @Test
    void typedNumberClearsRetry() {
        EwayBill bill = raised();
        bill.setNextRetryAt(Instant.now());
        bill.setFirstFailedAt(Instant.now());
        bill.setAutoRetries(3);
        bill.setTestBill(true);
        bill.setPartBWanted(true);

        bill.acceptTypedNumber();

        assertThat(bill.getNextRetryAt()).isNull();
        assertThat(bill.getFirstFailedAt()).isNull();
        assertThat(bill.getAutoRetries()).isZero();
        assertThat(bill.isTestBill()).isFalse();
    }
}
