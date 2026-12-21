package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver;
import com.courier.modules.ewaybill.domain.EwayBillItemRepository;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.shared.audit.application.AuditService;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The worker has a second constructor (taking a Clock) for tests, so Spring must be told which
 * one to use. Without that the whole application fails to start.
 */
class EwayBillGspWorkerWiringTest {

    @Test
    void springCanCreateTheWorker() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(EwayBillRepository.class, () -> mock(EwayBillRepository.class));
            context.registerBean(EwayBillItemRepository.class, () -> mock(EwayBillItemRepository.class));
            context.registerBean(EwayBillProviderResolver.class, () -> mock(EwayBillProviderResolver.class));
            context.registerBean(EwayBillEventRecorder.class, () -> mock(EwayBillEventRecorder.class));
            context.registerBean(AuditService.class, () -> mock(AuditService.class));
            context.registerBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));
            context.registerBean(com.courier.modules.ewaybill.domain.EwayBillBranchPort.class,
                    () -> mock(com.courier.modules.ewaybill.domain.EwayBillBranchPort.class));
            context.registerBean(com.courier.modules.shipment.domain.GstStateLookupPort.class,
                    () -> mock(com.courier.modules.shipment.domain.GstStateLookupPort.class));
            context.registerBean(com.courier.modules.ewaybill.application.EwayBillAutomationGate.class,
                    () -> mock(com.courier.modules.ewaybill.application.EwayBillAutomationGate.class));
            context.registerBean(com.courier.modules.ewaybill.application.EwayBillConsignorService.class,
                    () -> mock(com.courier.modules.ewaybill.application.EwayBillConsignorService.class));
            context.register(EwayBillGspWorker.class);

            context.refresh();

            assertThat(context.getBean(EwayBillGspWorker.class)).isNotNull();
        }
    }
}
