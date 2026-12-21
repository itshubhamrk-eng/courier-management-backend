package com.courier.modules.finance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.courier.modules.finance.domain.BranchDirectoryPort;
import com.courier.modules.finance.domain.WalletTopupRequest;
import com.courier.modules.finance.domain.WalletTopupRequestRepository;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.company.CompanyContext;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Whose top-up requests a caller reaches: own branch, or every branch when they have none. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WalletTopupRequestServiceImplTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID OTHER_BRANCH = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    @Mock private WalletTopupRequestRepository repository;
    @Mock private WalletService walletService;
    @Mock private BranchDirectoryPort branchDirectory;
    @Mock private AuditService auditService;
    @Mock private FileStoragePort fileStoragePort;

    private WalletTopupRequestServiceImpl service;
    private WalletTopupRequest request;

    @BeforeEach
    void setUp() {
        service = new WalletTopupRequestServiceImpl(repository, walletService, branchDirectory,
                auditService, fileStoragePort);
        CompanyContext.setCompanyId(TENANT);
        request = WalletTopupRequest.builder().branchId(OTHER_BRANCH).build();
        request.setId(UUID.randomUUID());
        request.setCompanyId(TENANT);
        when(repository.findByIdWithinCompany(request.getId(), TENANT)).thenReturn(Optional.of(request));
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn((Page<WalletTopupRequest>) new PageImpl<WalletTopupRequest>(java.util.List.of()));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void signedInWith(Optional<UUID> placement) {
        AuthenticatedUser user = new AuthenticatedUser(USER, TENANT, "ops@acme.test", Set.of("OPS_MNGR"), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        when(branchDirectory.branchOfUser(USER, TENANT)).thenReturn(placement);
        when(branchDirectory.branchManagedBy(USER, TENANT)).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("a user with no branch views any branch's request")
    void unplacedUserViewsAnyBranchRequest() {
        signedInWith(Optional.empty());

        assertThat(service.getById(request.getId())).isSameAs(request);
    }

    @Test
    @DisplayName("a user with no branch lists requests instead of being told they have no branch")
    void unplacedUserSearchesAllBranches() {
        signedInWith(Optional.empty());

        assertThat(service.search(null, Pageable.unpaged())).isEmpty();
    }

    @Test
    @DisplayName("a user placed at a branch cannot see another branch's request")
    void placedUserCannotViewOtherBranchRequest() {
        signedInWith(Optional.of(BRANCH));

        assertThatThrownBy(() -> service.getById(request.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("an admin still sees every branch")
    void adminSeesEveryBranch() {
        AuthenticatedUser admin = new AuthenticatedUser(USER, TENANT, "a@acme.test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.authorities()));
        when(branchDirectory.branchOfUser(USER, TENANT)).thenReturn(Optional.of(BRANCH));

        assertThat(service.getById(request.getId())).isSameAs(request);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("a branch user cannot reject another branch's request")
    void placedUserCannotRejectOtherBranchRequest() {
        signedInWith(Optional.of(BRANCH));
        request.setStatus(com.courier.modules.finance.domain.TopupRequestStatus.PENDING);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.reject(request.getId(), "no"))
                .isInstanceOf(ResourceNotFoundException.class);
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("a branch user cannot approve another branch's request")
    void placedUserCannotApproveOtherBranchRequest() {
        signedInWith(Optional.of(BRANCH));
        request.setStatus(com.courier.modules.finance.domain.TopupRequestStatus.PENDING);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.approve(request.getId(), "ok"))
                .isInstanceOf(ResourceNotFoundException.class);
        org.mockito.Mockito.verifyNoInteractions(walletService);
    }
}
