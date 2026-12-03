package com.courier.modules.customerpricing.application;

import com.courier.modules.customerpricing.application.PricingZoneCopyFanOut.TargetOutcome;
import com.courier.modules.customerpricing.application.PricingZoneCopyService.CopyResult;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PricingZoneCopyFanOutTest {

    private static final UUID SOURCE = UUID.randomUUID();
    private static final UUID T1 = UUID.randomUUID();
    private static final UUID T2 = UUID.randomUUID();
    private static final UUID T3 = UUID.randomUUID();

    @Mock PricingZoneCopyService copyService;

    @Test
    @DisplayName("copies to every target and reports each result")
    void copiesToEveryTarget() {
        when(copyService.copy(SOURCE, T1)).thenReturn(new CopyResult(1, 2, 1));
        when(copyService.copy(SOURCE, T2)).thenReturn(new CopyResult(3, 4, 2));

        List<TargetOutcome> out = new PricingZoneCopyFanOut(copyService).copyToEach(SOURCE, List.of(T1, T2));

        assertThat(out).extracting(TargetOutcome::targetCustomerId).containsExactly(T1, T2);
        assertThat(out).allMatch(TargetOutcome::copied);
        assertThat(out.get(1).result()).isEqualTo(new CopyResult(3, 4, 2));
    }

    @Test
    @DisplayName("a refused target is reported with its message and does not stop the others")
    void oneRefusalDoesNotBlockTheRest() {
        when(copyService.copy(SOURCE, T1)).thenThrow(new BusinessRuleException("Nothing was copied. zone 'West' already exists."));
        when(copyService.copy(SOURCE, T2)).thenReturn(new CopyResult(1, 1, 1));

        List<TargetOutcome> out = new PricingZoneCopyFanOut(copyService).copyToEach(SOURCE, List.of(T1, T2));

        assertThat(out.get(0).copied()).isFalse();
        assertThat(out.get(0).error()).contains("zone 'West' already exists");
        assertThat(out.get(1).copied()).isTrue();
    }

    @Test
    @DisplayName("a repeated target is copied once")
    void repeatedTargetCopiedOnce() {
        when(copyService.copy(SOURCE, T1)).thenReturn(new CopyResult(1, 1, 1));

        List<TargetOutcome> out = new PricingZoneCopyFanOut(copyService).copyToEach(SOURCE, List.of(T1, T1, T1));

        assertThat(out).hasSize(1);
        verify(copyService).copy(SOURCE, T1);
    }

    @Test
    @DisplayName("an authorization failure is not swallowed per target")
    void accessDeniedPropagates() {
        when(copyService.copy(SOURCE, T1)).thenThrow(new AccessDeniedException("no"));

        assertThatThrownBy(() -> new PricingZoneCopyFanOut(copyService).copyToEach(SOURCE, List.of(T1, T2, T3)))
                .isInstanceOf(AccessDeniedException.class);
        verify(copyService, never()).copy(SOURCE, T2);
    }
}
