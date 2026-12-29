package com.courier.modules.charge.application;

import com.courier.modules.charge.domain.BranchLookupPort;
import com.courier.modules.charge.domain.Charge;
import com.courier.modules.charge.domain.ChargeRepository;
import com.courier.modules.charge.domain.ChargeWaiver;
import com.courier.modules.charge.domain.ChargeWaiverRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Per-branch charge waivers, behind the real {@code @PreAuthorize} rules. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChargeWaiverServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID DOCKET = UUID.randomUUID();
    private static final UUID HAMALI = UUID.randomUUID();
    private static final UUID FUEL = UUID.randomUUID();

    @Mock private ChargeWaiverRepository repository;
    @Mock private ChargeRepository chargeRepository;
    @Mock private BranchLookupPort branchLookup;
    @Mock private AuditService auditService;

    private final List<ChargeWaiver> rows = new ArrayList<>();
    private ChargeWaiverService service;

    @BeforeEach
    void setUp() {
        ProxyFactory proxy = new ProxyFactory(
                new ChargeWaiverServiceImpl(repository, chargeRepository, branchLookup, auditService));
        proxy.addAdvisor(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        service = (ChargeWaiverService) proxy.getProxy();

        CompanyContext.setCompanyId(COMPANY);
        signedIn(Roles.COMPANY_ADMIN);
        when(branchLookup.exists(BRANCH, COMPANY)).thenReturn(true);
        charge(DOCKET, "Docket Charge");
        charge(HAMALI, "Hamali");
        charge(FUEL, "Fuel");
        when(repository.findByBranch(COMPANY, BRANCH))
                .thenAnswer(i -> rows.stream().filter(r -> !r.isDeleted()).toList());
        when(repository.save(any(ChargeWaiver.class))).thenAnswer(i -> {
            ChargeWaiver row = i.getArgument(0);
            if (!rows.contains(row)) {
                rows.add(row);
            }
            return row;
        });
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("replacing the set adds new waivers, soft-deletes dropped ones and keeps the rest")
    void replaceAddsRemovesAndKeeps() {
        ChargeWaiver docket = existing(DOCKET);
        ChargeWaiver hamali = existing(HAMALI);

        List<ChargeWaiverService.View> result = service.replace(BRANCH, List.of(HAMALI, FUEL, FUEL));

        assertThat(docket.isDeleted()).isTrue();
        assertThat(hamali.isDeleted()).isFalse();
        assertThat(rows).filteredOn(r -> !r.isDeleted())
                .extracting(ChargeWaiver::getChargeId).containsExactlyInAnyOrder(HAMALI, FUEL);
        assertThat(rows).hasSize(3);
        assertThat(result).containsExactly(
                new ChargeWaiverService.View(FUEL, "Fuel"),
                new ChargeWaiverService.View(HAMALI, "Hamali"));
    }

    @Test
    @DisplayName("an empty list removes every waiver")
    void emptyListClears() {
        ChargeWaiver docket = existing(DOCKET);

        assertThat(service.replace(BRANCH, List.of())).isEmpty();
        assertThat(docket.isDeleted()).isTrue();
    }

    @Test
    @DisplayName("a charge id that is not this company's is refused and nothing changes")
    void rejectsUnknownCharge() {
        ChargeWaiver docket = existing(DOCKET);

        assertThatThrownBy(() -> service.replace(BRANCH, List.of(UUID.randomUUID())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("No such charge");
        assertThat(docket.isDeleted()).isFalse();
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("a branch that is not this company's is refused")
    void rejectsUnknownBranch() {
        UUID foreign = UUID.randomUUID();

        assertThatThrownBy(() -> service.replace(foreign, List.of(DOCKET)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("No such branch");
        assertThatThrownBy(() -> service.list(foreign)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("only a company admin may change waivers, even with CHARGE_UPDATE")
    void replaceIsAdminOnly() {
        signedIn(Roles.BRANCH_MANAGER, "CHARGE_READ", "CHARGE_UPDATE");

        assertThatThrownBy(() -> service.replace(BRANCH, List.of(DOCKET)))
                .isInstanceOf(AccessDeniedException.class);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("listing needs the same rights as reading charges")
    void listFollowsChargeRead() {
        existing(DOCKET);

        signedIn(Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.list(BRANCH)).isInstanceOf(AccessDeniedException.class);

        signedIn(Roles.BRANCH_MANAGER, "CHARGE_READ");
        assertThat(service.list(BRANCH))
                .containsExactly(new ChargeWaiverService.View(DOCKET, "Docket Charge"));
    }

    // ---------------------------------------------------------------- fixtures

    private void charge(UUID id, String name) {
        Charge charge = Charge.builder().chargeName(name).serviceTypeId(UUID.randomUUID()).build();
        charge.setId(id);
        when(chargeRepository.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(charge));
    }

    private ChargeWaiver existing(UUID chargeId) {
        ChargeWaiver row = ChargeWaiver.builder().branchId(BRANCH).chargeId(chargeId).build();
        row.setId(UUID.randomUUID());
        rows.add(row);
        return row;
    }

    private static void signedIn(String role, String... permissions) {
        AuthenticatedUser principal = new AuthenticatedUser(
                UUID.randomUUID(), COMPANY, "admin@legacy.test", Set.of(role), Set.of(permissions), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }
}
