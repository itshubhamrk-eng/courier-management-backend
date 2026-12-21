package com.courier.modules.ewaybill.application;

import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.company.domain.CompanySettings;
import com.courier.modules.ewaybill.application.EwayBillService.ShipmentEwayBillContext;
import com.courier.modules.ewaybill.application.command.CreateEwayBillCommand;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillStatus;
import com.courier.modules.shipment.application.storage.FileStoragePort;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EwayBillServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();

    @Mock private EwayBillRepository repository;
    @Mock private com.courier.modules.ewaybill.domain.EwayBillItemRepository itemRepository;
    @Mock private EwayBillProvider provider;
    @Mock private CompanySettingsService companySettingsService;
    @Mock private FileStoragePort fileStoragePort;
    @Mock private AuditService auditService;
    @Mock private com.courier.modules.ewaybill.domain.EwayBillEventRepository eventRepository;
    @Mock private com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver resolver;
    @Mock private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Mock private com.courier.modules.ewaybill.domain.EwayBillBranchPort branches;
    @Mock private com.courier.modules.shipment.domain.GstStateLookupPort gstStates;

    @Mock private EwayBillConsignorService consignorService;
    @Mock private EwayBillAutomationGate gate;

    private EwayBillServiceImpl service;
    private com.courier.modules.ewaybill.application.gsp.EwayBillGspWorker worker;
    /** What the repository mock holds: save stores, findByIdWithinCompany reads. */
    private final java.util.Map<UUID, EwayBill> stored = new java.util.HashMap<>();
    private final List<com.courier.modules.ewaybill.domain.EwayBillEvent> events = new java.util.ArrayList<>();

    @BeforeEach
    void setUp() {
        buildService(resolver);
        when(resolver.resolve(any(), any(), any()))
                .thenReturn(new com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver.Resolved(
                        provider, null));
        when(eventRepository.save(any())).thenAnswer(inv -> {
            events.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(itemRepository.findAllByEwayBillIdWithinCompany(any(), any()))
                .thenReturn(List.of(EwayBillPreflightTest.validLine()));
        when(branches.findPlace(BRANCH, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.ewaybill.domain.EwayBillBranchPort.BranchPlace("Pune", "411001")));
        when(gstStates.gstStateCodeForPincode("411001")).thenReturn(java.util.Optional.of("27"));
        when(gate.refusal(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(java.util.Optional.empty());
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "ops@test.com", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));

        CompanySettings settings = CompanySettings.builder().build();
        settings.setCompanyId(COMPANY);
        when(companySettingsService.get()).thenReturn(settings); // default threshold 49000.0000

        org.mockito.Mockito.lenient().when(resolver.block(any(), any())).thenReturn(true);

        org.mockito.stubbing.Answer<EwayBill> store = inv -> {
            EwayBill b = inv.getArgument(0);
            if (b.getId() == null) {
                b.setId(UUID.randomUUID());
            }
            stored.put(b.getId(), b);
            return b;
        };
        when(repository.save(any(EwayBill.class))).thenAnswer(store);
        when(repository.saveAndFlush(any(EwayBill.class))).thenAnswer(store);
        when(repository.findByIdWithinCompany(any(), any()))
                .thenAnswer(inv -> java.util.Optional.ofNullable(stored.get((UUID) inv.getArgument(0))));
    }

    private void buildService(com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver resolver) {
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper()
                .findAndRegisterModules();
        var recorder = new com.courier.modules.ewaybill.application.gsp.EwayBillEventRecorder(eventRepository,
                new com.courier.modules.ewaybill.application.gsp.EwayBillPayloadMasker(json));
        worker = new com.courier.modules.ewaybill.application.gsp.EwayBillGspWorker(repository, itemRepository,
                resolver, recorder, auditService, transactionManager, branches, gstStates,
                gate, consignorService);
        var dispatchRecorder = new com.courier.modules.ewaybill.application.gsp.EwayBillDispatchRecorder(repository,
                org.mockito.Mockito.mock(com.courier.modules.ewaybill.domain.EwayBillDispatchRepository.class),
                resolver, transactionManager);
        // Runs a scheduled call at once (no transaction is open in these tests).
        var scheduler = new com.courier.modules.ewaybill.application.gsp.EwayBillCallScheduler(worker,
                dispatchRecorder, Runnable::run);
        service = new EwayBillServiceImpl(repository, itemRepository, eventRepository, scheduler, worker,
                resolver, companySettingsService, fileStoragePort, auditService, gate,
                new EwayBillPreflight());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------- isRequired / gate

    @Test
    @DisplayName("E-Way Bill not required: invoice value at or under the threshold")
    void notRequiredAtOrUnderThreshold() {
        assertThat(service.isRequired(new BigDecimal("49000.00"))).isFalse();
        assertThat(service.isRequired(new BigDecimal("100.00"))).isFalse();
        assertThat(service.isRequired(null)).isFalse();

        service.requireBookingData(new BigDecimal("100.00"), null);
        // no exception — optional, booking proceeds with no E-Way Bill at all
    }

    @Test
    @DisplayName("E-Way Bill required: invoice value over the threshold")
    void requiredOverThreshold() {
        assertThat(service.isRequired(new BigDecimal("49000.01"))).isTrue();
    }

    @Test
    @DisplayName("mandatory but the minimum Part-A data is missing entirely — booking is refused")
    void mandatoryMissingDataRefused() {
        assertThatThrownBy(() -> service.requireBookingData(new BigDecimal("60000"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("E-Way Bill is mandatory because invoice value exceeds ₹49,000.");
    }

    @Test
    @DisplayName("mandatory but invoice number is blank — booking is refused")
    void mandatoryMissingInvoiceNumberRefused() {
        EwayBillDataCommand incomplete = new EwayBillDataCommand(null, "  ", LocalDate.now(),
                new BigDecimal("60000"), null, null, null, null, null, null, null, null, null, null, null, null);

        assertThatThrownBy(() -> service.requireBookingData(new BigDecimal("60000"), incomplete))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("mandatory with the minimum data present — booking proceeds, no provider call")
    void mandatoryWithDataPasses() {
        service.requireBookingData(new BigDecimal("60000"), sampleData());

        verify(provider, never()).generatePartA(any());
    }

    // ------------------------------------------------------------- Part-A generation

    @Test
    @DisplayName("Part-A generation success moves the row to PART_A_GENERATED with the provider's number")
    void partAGenerationSuccess() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success(
                "123456789012", Instant.now(), Instant.now().plusSeconds(86400), "GSP", "ref-1"));

        EwayBill saved = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());

        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
        assertThat(saved.getEwayBillNumber()).isEqualTo("123456789012");
        assertThat(saved.getShipmentId()).isEqualTo(SHIPMENT);
    }

    @Test
    @DisplayName("Part-A snapshots goods lines, value break-up, supply defaults and party state codes")
    void partASnapshotsGstData() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.failure("GSP", "not live"));
        java.util.UUID invoiceId = java.util.UUID.randomUUID();
        ShipmentEwayBillContext ctx = new ShipmentEwayBillContext("Sender Co", "123 Sender St", "411001",
                "Receiver Co", "456 Receiver St", "560001", "Laptop",
                new EwayBillService.PartyGst("27AAPFU0939F1ZV", "Sender Traders", "Pune", "99"),
                new EwayBillService.PartyGst(null, null, "Bengaluru", "29"),
                invoiceId,
                List.of(new EwayBillService.GoodsLine("Laptop", "8471", new BigDecimal("2"), "NOS",
                                new BigDecimal("50000"), null, null, new BigDecimal("18"), null),
                        new EwayBillService.GoodsLine("Bag", "4202", new BigDecimal("1"), "PCS",
                                new BigDecimal("1000.50"), new BigDecimal("6"), new BigDecimal("6"), null, null)));
        EwayBillDataCommand data = new EwayBillDataCommand(null, "INV-001", LocalDate.now(), new BigDecimal("60000"),
                "INVOICE", null, null, null, null, null, null, null, null, null, null, null);

        EwayBill saved = service.generatePartAForShipment(SHIPMENT, data, ctx);

        assertThat(saved.getInvoiceId()).isEqualTo(invoiceId);
        assertThat(saved.getConsignorGstin()).isEqualTo("27AAPFU0939F1ZV");
        assertThat(saved.getConsignorStateCode()).as("a registered party's state is its GSTIN's").isEqualTo("27");
        assertThat(saved.getConsigneeStateCode()).isEqualTo("29");
        assertThat(saved.getConsignorTradeName()).isEqualTo("Sender Traders");
        assertThat(saved.getSupplyType()).isEqualTo(com.courier.shared.gst.SupplyType.OUTWARD);
        assertThat(saved.getSubSupplyType()).isEqualTo(com.courier.shared.gst.SubSupplyType.SUPPLY);
        assertThat(saved.getTransactionType()).isEqualTo(com.courier.shared.gst.TransactionType.REGULAR);
        assertThat(saved.getTaxableValue()).isEqualByComparingTo("51000.50");
        assertThat(saved.getIgstAmount()).isEqualByComparingTo("9000.00");
        assertThat(saved.getCgstAmount()).isEqualByComparingTo("60.03");
        assertThat(saved.getSgstAmount()).isEqualByComparingTo("60.03");

        org.mockito.ArgumentCaptor<com.courier.modules.ewaybill.domain.EwayBillItem> lines =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.ewaybill.domain.EwayBillItem.class);
        verify(itemRepository, org.mockito.Mockito.times(2)).save(lines.capture());
        assertThat(lines.getAllValues()).extracting(com.courier.modules.ewaybill.domain.EwayBillItem::getLineNumber)
                .containsExactly(1, 2);
        assertThat(lines.getAllValues().get(0).getHsnCode()).isEqualTo("8471");
        assertThat(lines.getAllValues().get(0).getEwayBillId()).isEqualTo(saved.getId());
        assertThat(lines.getAllValues().get(1).getQuantityUnit()).isEqualTo(com.courier.shared.gst.QuantityUnit.PCS);

        org.mockito.ArgumentCaptor<EwayBillProvider.PartARequest> request =
                org.mockito.ArgumentCaptor.forClass(EwayBillProvider.PartARequest.class);
        verify(provider).generatePartA(request.capture());
        assertThat(request.getValue().consignorStateCode()).isEqualTo("27");
        assertThat(request.getValue().supplyType()).isEqualTo("OUTWARD");
    }

    @Test
    @DisplayName("an unknown supply type is refused")
    void unknownSupplyTypeRefused() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        EwayBillDataCommand data = new EwayBillDataCommand(null, "INV-001", LocalDate.now(), new BigDecimal("60000"),
                "INVOICE", null, null, null, null, null, null, null, null, null, null, null, "SIDEWAYS", null, null);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> service.generatePartAForShipment(SHIPMENT, data, sampleContext()))
                .hasMessageContaining("supply type");
    }

    @Test
    @DisplayName("Part-A generation failure marks the row FAILED without throwing — booking must still commit")
    void partAGenerationFailureDoesNotThrow() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.failure("GSP", "GSTIN mismatch"));

        EwayBill saved = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());

        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(saved.getLastError()).contains("GSTIN mismatch");
        assertThat(saved.getRetryCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("a provider timeout/exception is caught and stored as FAILED, never rethrown")
    void providerTimeoutDoesNotThrow() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(provider.generatePartA(any())).thenThrow(new RuntimeException("connect timed out"));

        EwayBill saved = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());

        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(saved.getLastError()).contains("provider error");
    }

    @Test
    @DisplayName("duplicate generation for the same shipment+invoice is refused — no second provider call")
    void duplicateGenerationPrevented() {
        EwayBill existing = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.PART_A_GENERATED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000"))
                .ewayBillNumber("123456789012").build();
        existing.setId(UUID.randomUUID());
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(existing));

        EwayBill result = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());

        assertThat(result.getId()).isEqualTo(existing.getId());
        verify(provider, never()).generatePartA(any());
    }

    @Test
    @DisplayName("a null command is a no-op")
    void nullDataIsNoop() {
        assertThat(service.generatePartAForShipment(SHIPMENT, null, sampleContext())).isNull();
        verify(repository, never()).save(any());
    }

    // ------------------------------------------------------------- Part-B (dispatch)

    @Test
    @DisplayName("vehicle assignment triggers Part-B for a shipment sitting at PART_A_GENERATED")
    void vehicleAssignmentTriggersPartB() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.PART_A_GENERATED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000"))
                .ewayBillNumber("123456789012").build();
        bill.setId(UUID.randomUUID());
        stored.put(bill.getId(), bill);
        when(repository.findAllByShipmentIdInWithinCompany(List.of(SHIPMENT), COMPANY)).thenReturn(List.of(bill));
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref-2"));

        service.triggerPartBForShipments(List.of(SHIPMENT), new EwayBillService.DispatchDetails("MH12AB1234", "ROAD", BRANCH));

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getVehicleNumber()).isEqualTo("MH12AB1234");
    }

    @Test
    @DisplayName("Part-B failure marks FAILED without throwing — dispatch must still commit")
    void partBFailureDoesNotThrow() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.PART_A_GENERATED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000"))
                .ewayBillNumber("123456789012").build();
        bill.setId(UUID.randomUUID());
        stored.put(bill.getId(), bill);
        when(repository.findAllByShipmentIdInWithinCompany(List.of(SHIPMENT), COMPANY)).thenReturn(List.of(bill));
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.failure("vehicle not registered"));

        service.triggerPartBForShipments(List.of(SHIPMENT), new EwayBillService.DispatchDetails("MH12AB1234", "ROAD", BRANCH));

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastError()).contains("vehicle not registered");
    }

    @Test
    @DisplayName("a bill not past Part-A keeps the vehicle, and nothing is sent yet")
    void notPastPartAIsSkipped() {
        EwayBill bill = pending();

        dispatch(bill, "MH12AB1234");

        verify(provider, never()).updatePartB(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.PART_A_PENDING);
        assertThat(bill.getVehicleNumber()).isEqualTo("MH12AB1234");
        assertThat(bill.isPartBWanted()).isTrue();
    }

    /** A bill waiting for Part-A that would pass every check. */
    private EwayBill pending() {
        EwayBill bill = EwayBillPreflightTest.validBill();
        bill.setShipmentId(SHIPMENT);
        bill.setInvoiceNumber("INV-001");
        bill.setInvoiceDate(LocalDate.now());
        bill.setStatus(EwayBillStatus.PART_A_PENDING);
        bill.setId(UUID.randomUUID());
        bill.setCreatedAt(Instant.now());
        stored.put(bill.getId(), bill);
        return bill;
    }

    private void dispatch(EwayBill bill, String vehicle) {
        when(repository.findAllByShipmentIdInWithinCompany(List.of(SHIPMENT), COMPANY)).thenReturn(List.of(bill));
        service.triggerPartBForShipments(List.of(SHIPMENT),
                new EwayBillService.DispatchDetails(vehicle, "ROAD", BRANCH));
    }

    private void useAccount() {
        when(resolver.resolve(any(), any(), any())).thenReturn(
                new com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver.Resolved(
                        provider, account("29AAGCB7383J1Z4")));
        when(gate.refusal(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenAnswer(inv -> {
            var checked = new EwayBillPreflight().check(inv.getArgument(1), inv.getArgument(2), LocalDate.now());
            return checked.ok() ? java.util.Optional.empty() : java.util.Optional.of(checked.summary());
        });
    }

    @Test
    @DisplayName("dispatch while Part-A is still running: the vehicle is kept and Part-B follows")
    void vehicleKeptWhilePartARuns() {
        useAccount();
        EwayBill bill = pending();
        when(provider.generatePartA(any())).thenAnswer(inv -> {
            dispatch(bill, "mh 12 ab 1234");
            return EwayBillProvider.PartAResult.success("123456789012", null, null, "GSP", "ref");
        });
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref-2"));

        worker.partA(COMPANY, bill.getId());

        org.mockito.ArgumentCaptor<EwayBillProvider.PartBRequest> request =
                org.mockito.ArgumentCaptor.forClass(EwayBillProvider.PartBRequest.class);
        verify(provider, times(1)).updatePartB(request.capture());
        assertThat(request.getValue().vehicleNumber()).isEqualTo("MH12AB1234");
        assertThat(request.getValue().fromPlace()).isEqualTo("Pune");
        assertThat(request.getValue().fromStateCode()).isEqualTo("27");
        assertThat(request.getValue().leg()).isEqualTo(1);
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.isPartBWanted()).isFalse();
    }

    @Test
    @DisplayName("a bill whose first vehicle failed is picked up by the next dispatch")
    void failedFirstLegIsPickedUpByNextDispatch() {
        EwayBill bill = issued("MH12AB1234", 0);
        bill.setStatus(EwayBillStatus.FAILED);
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref-2"));

        dispatch(bill, "KA01CD5678");

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getVehicleNumber()).isEqualTo("KA01CD5678");
    }

    @Test
    void sameVehicleSendsNothing() {
        EwayBill bill = issued("MH12AB1234", 1);

        dispatch(bill, "MH 12 AB 1234");

        verify(provider, never()).updatePartB(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.isPartBWanted()).isFalse();
    }

    @Test
    void noStateForBranchPincodeFails() {
        useAccount();
        when(gstStates.gstStateCodeForPincode("411001")).thenReturn(java.util.Optional.empty());
        EwayBill bill = issued("MH12AB1234", 1);

        dispatch(bill, "KA01CD5678");

        verify(provider, never()).updatePartB(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastError()).contains("check the branch's pincode");

        when(gstStates.gstStateCodeForPincode("411001")).thenReturn(java.util.Optional.of("27"));
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref-2"));
        assertThat(service.retry(bill.getId()).getStatus()).as("fixed pincode, retried")
                .isEqualTo(EwayBillStatus.GENERATED);
    }

    @Test
    void badVehicleFormatFails() {
        useAccount();
        EwayBill bill = issued("MH12AB1234", 1);

        dispatch(bill, "TRUCK 9");

        verify(provider, never()).updatePartB(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastError()).contains("vehicle number");
    }

    @Test
    @DisplayName("a vehicle changed while Part-B is running is sent as well, not just recorded")
    void vehicleChangedDuringPartBIsSentToo() {
        EwayBill bill = issued("MH12AB1234", 1);
        java.util.List<String> sent = new java.util.ArrayList<>();
        when(provider.updatePartB(any())).thenAnswer(inv -> {
            sent.add(((EwayBillProvider.PartBRequest) inv.getArgument(0)).vehicleNumber());
            if (sent.size() == 1) dispatch(bill, "GJ01EF9999");
            return EwayBillProvider.PartBResult.success("ref");
        });

        dispatch(bill, "KA01CD5678");

        assertThat(sent).containsExactly("KA01CD5678", "GJ01EF9999");
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getPartBCount()).isEqualTo(3);
        assertThat(bill.isPartBWanted()).isFalse();
    }

    @Test
    @DisplayName("an issued number survives a version conflict while it is being saved")
    void issuedNumberSurvivesLockConflict() {
        EwayBill bill = pending();
        when(provider.generatePartA(any())).thenAnswer(inv -> {
            java.util.concurrent.atomic.AtomicBoolean conflicted = new java.util.concurrent.atomic.AtomicBoolean();
            org.mockito.Mockito.doAnswer(i -> {
                if (!conflicted.getAndSet(true)) {
                    reset(bill); // what the rolled-back row reads as
                    throw new org.springframework.orm.ObjectOptimisticLockingFailureException(EwayBill.class, "x");
                }
                return i.getArgument(0);
            }).when(repository).save(any(EwayBill.class));
            return EwayBillProvider.PartAResult.success("123456789012", null, null, "GSP", "ref");
        });

        EwayBill saved = worker.partA(COMPANY, bill.getId());

        assertThat(saved.getEwayBillNumber()).isEqualTo("123456789012");
        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
    }

    private static EwayBill reset(EwayBill bill) {
        bill.setStatus(EwayBillStatus.PART_A_PENDING);
        bill.setEwayBillNumber(null);
        return bill;
    }

    @Test
    @DisplayName("no GSP at all: dispatch leaves a bill with a hand-typed number GENERATED")
    void typedBillStaysGeneratedAtDispatchWithoutGsp() {
        useNoGsp();
        EwayBill bill = typedBill();
        when(repository.findAllByShipmentIdInWithinCompany(List.of(SHIPMENT), COMPANY)).thenReturn(List.of(bill));

        service.triggerPartBForShipments(List.of(SHIPMENT), new EwayBillService.DispatchDetails("MH12AB1234", "ROAD", BRANCH));

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getLastError()).isNull();
        assertThat(bill.getRetryCount()).isZero();
        // Nothing was declared to the portal, so the bill must not claim the new vehicle.
        assertThat(bill.getVehicleNumber()).isNull();
        assertThat(events).isEmpty();
    }

    @Test
    @DisplayName("with a GSP, dispatch still sends the vehicle for a bill with a hand-typed number")
    void typedBillSendsPartBWithGsp() {
        EwayBill bill = typedBill();
        when(repository.findAllByShipmentIdInWithinCompany(List.of(SHIPMENT), COMPANY)).thenReturn(List.of(bill));
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref-1"));

        service.triggerPartBForShipments(List.of(SHIPMENT), new EwayBillService.DispatchDetails("MH12AB1234", "ROAD", BRANCH));

        verify(provider).updatePartB(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getVehicleNumber()).isEqualTo("MH12AB1234");
    }

    // ------------------------------------------------------------- number typed by hand

    @Test
    @DisplayName("booking above the limit with a typed number: GENERATED with that number, the GSP is not asked")
    void typedNumberAboveLimitIsKept() {
        ShipmentEwayBillContext context = new ShipmentEwayBillContext("Sender Co", "123 Sender St", "411001",
                "Receiver Co", "456 Receiver St", "560001", "Electronics", null, null, null,
                List.of(new EwayBillService.GoodsLine("Electronics", "85171300", BigDecimal.ONE, "NOS",
                        new BigDecimal("60000"), null, null, null, null)));
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());

        EwayBill bill = service.generatePartAForShipment(SHIPMENT, typedData("123456789012"), context);

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getEwayBillNumber()).isEqualTo("123456789012");
        verify(provider, never()).generatePartA(any());
        verify(itemRepository, org.mockito.Mockito.times(1)).save(any());
    }

    @Test
    @DisplayName("typing the number afterwards settles a bill whose generation failed")
    void typedNumberSettlesFailedBill() {
        EwayBill failed = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.FAILED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000"))
                .lastError("No E-Way Bill provider is configured").build();
        failed.setId(UUID.randomUUID());
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(failed));

        EwayBill bill = service.generatePartAForShipment(SHIPMENT, typedData("123456789012"), sampleContext());

        assertThat(bill).isSameAs(failed);
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getLastError()).isNull();
        verify(provider, never()).generatePartA(any());
    }

    @Test
    @DisplayName("a typed number is accepted below the limit and when attached on its own")
    void typedNumberAcceptedOnManualPaths() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());

        assertThat(service.upsertForShipment(SHIPMENT, typedData("123456789012")).getStatus())
                .isEqualTo(EwayBillStatus.GENERATED);
        assertThat(service.create(new CreateEwayBillCommand(SHIPMENT, typedData("123456789013"))).getStatus())
                .isEqualTo(EwayBillStatus.GENERATED);
    }

    @Test
    @DisplayName("sending back a GSP-issued number does not hide its failed Part-B")
    void gspNumberSentBackKeepsPartBFailure() {
        EwayBill failed = typedBill();
        failed.setStatus(EwayBillStatus.FAILED);
        failed.setPartAGeneratedAt(Instant.now());
        failed.setLastError("vehicle not registered");
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(failed));

        EwayBill bill = service.upsertForShipment(SHIPMENT, typedData("123456789012"));

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastError()).isEqualTo("vehicle not registered");
    }

    private EwayBillDataCommand typedData(String number) {
        return new EwayBillDataCommand(number, "INV-001", LocalDate.now(), new BigDecimal("60000"),
                "INVOICE", null, null, null, null, null, null, null, null, null, "27AAPFU0939F1ZV", "29AAGCB7383J1Z4");
    }

    /** No company GSP account and no deployment one, through the real resolver. */
    private void useNoGsp() {
        var configs = org.mockito.Mockito.mock(
                com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository.class);
        when(configs.findAllWithinCompany(COMPANY)).thenReturn(List.of());
        buildService(new com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver(configs,
                new com.courier.modules.ewaybill.application.provider.UnconfiguredEwayBillProvider(), List.of(),
                new com.courier.modules.ewaybill.application.provider.EwayBillSandboxPolicy(true)));
    }

    private EwayBill typedBill() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.GENERATED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000"))
                .ewayBillNumber("123456789012").build();
        bill.setId(UUID.randomUUID());
        stored.put(bill.getId(), bill);
        return bill;
    }

    // ------------------------------------------------------------- retry

    @Test
    @DisplayName("retry refuses a row that is not FAILED/EXPIRED")
    void retryRefusesNonFailedRow() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.PART_A_GENERATED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(BigDecimal.TEN)
                .ewayBillNumber("123456789012").build();
        UUID id = UUID.randomUUID();
        bill.setId(id);
        stored.put(id, bill);

        assertThatThrownBy(() -> service.retry(id)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("retry re-attempts Part-A when the row never got a number")
    void retryReattemptsPartA() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.FAILED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000")).build();
        UUID id = UUID.randomUUID();
        bill.setId(id);
        stored.put(id, bill);
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success(
                "123456789012", Instant.now(), Instant.now().plusSeconds(86400), "GSP", "ref-1"));

        EwayBill saved = service.retry(id);

        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
        verify(provider, times(1)).generatePartA(any());
        verify(provider, never()).updatePartB(any());
    }

    @Test
    @DisplayName("retry re-attempts Part-B when Part-A already succeeded")
    void retryReattemptsPartB() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.FAILED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000"))
                .ewayBillNumber("123456789012").vehicleNumber("MH12AB1234").build();
        UUID id = UUID.randomUUID();
        bill.setId(id);
        stored.put(id, bill);
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref-2"));

        EwayBill saved = service.retry(id);

        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        verify(provider, never()).generatePartA(any());
    }

    @Test
    @DisplayName("a failed retry throws — unlike the booking/dispatch flows, the user must see it")
    void retryThrowsOnRepeatedFailure() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.FAILED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000")).build();
        UUID id = UUID.randomUUID();
        bill.setId(id);
        stored.put(id, bill);
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.failure("GSP", "still invalid"));

        assertThatThrownBy(() -> service.retry(id)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("still invalid");
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
    }

    // ------------------------------------------------------------- standalone lifecycle

    @Test
    @DisplayName("create translates a DB constraint violation (e.g. no such shipment) into a 422")
    void createTranslatesConstraintViolation() {
        when(repository.save(any(EwayBill.class))).thenThrow(new DataIntegrityViolationException("fk violation"));

        assertThatThrownBy(() -> service.create(new CreateEwayBillCommand(SHIPMENT, sampleData())))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("cancel refuses an already-cancelled row")
    void cancelRefusesDoubleCancel() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.CANCELLED)
                .invoiceNumber("INV").invoiceDate(LocalDate.now()).invoiceValue(BigDecimal.TEN).build();
        UUID id = UUID.randomUUID();
        bill.setId(id);
        stored.put(id, bill);

        assertThatThrownBy(() -> service.cancel(id, "oops"))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("cancel calls the provider when a number was already issued")
    void cancelCallsProviderWhenNumberIssued() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.GENERATED)
                .invoiceNumber("INV").invoiceDate(LocalDate.now()).invoiceValue(BigDecimal.TEN)
                .ewayBillNumber("123456789012").partAGeneratedAt(Instant.now().minusSeconds(60)).build();
        UUID id = UUID.randomUUID();
        bill.setId(id);
        stored.put(id, bill);
        when(provider.cancel(any())).thenReturn(EwayBillProvider.CancelResult.ok());

        EwayBill saved = service.cancel(id, "DUPLICATE", "done");

        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.CANCELLED);
        assertThat(saved.getCancelReasonCode()).isEqualTo(com.courier.modules.ewaybill.domain.EwayBillCancelReason.DUPLICATE);
        org.mockito.ArgumentCaptor<EwayBillProvider.CancelRequest> request =
                org.mockito.ArgumentCaptor.forClass(EwayBillProvider.CancelRequest.class);
        verify(provider).cancel(request.capture());
        assertThat(request.getValue().reasonCode()).isEqualTo("DUPLICATE");
        assertThat(request.getValue().requestId()).isNotBlank();
        assertThat(events).singleElement().satisfies(e -> {
            assertThat(e.getOperation()).isEqualTo(com.courier.modules.ewaybill.domain.EwayBillOperation.CANCEL);
            assertThat(e.getOutcome()).isEqualTo(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.SUCCESS);
            assertThat(e.getRequestId().toString()).isEqualTo(request.getValue().requestId());
        });
    }


    // ------------------------------------------------------------- Phase 2: calls after commit, legs, lookups

    private static com.courier.modules.ewaybill.application.provider.GspAccount account(String transporterId) {
        return new com.courier.modules.ewaybill.application.provider.GspAccount(UUID.randomUUID(), 0L, COMPANY,
                "27AAPFU0939F1ZV", false, "GENERIC", transporterId, "user", "pw", "cid", "secret");
    }

    private EwayBill issued(String vehicle, int legs) {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.GENERATED)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000"))
                .ewayBillNumber("123456789012").vehicleNumber(vehicle).partBCount(legs).partAGeneratedAt(Instant.now().minusSeconds(60))
                .validUntil(Instant.now().plusSeconds(86400)).build();
        bill.setId(UUID.randomUUID());
        bill.setCreatedAt(Instant.now());
        stored.put(bill.getId(), bill);
        return bill;
    }

    @Test
    @DisplayName("Part-A is only called once the booking commits; a rolled-back booking never calls it")
    void partAWaitsForCommit() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success(
                "123456789012", Instant.now(), Instant.now().plusSeconds(86400), "GSP", "ref-1"));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            EwayBill saved = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());

            assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.PART_A_PENDING);
            verify(provider, never()).generatePartA(any());

            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                    .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
            verify(provider).generatePartA(any());
            assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("Part-A sends the account's transporter id and a request id, and is on the call log")
    void partACarriesTransporterAndRequestId() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(resolver.resolve(any(), any(), any())).thenReturn(
                new com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver.Resolved(
                        provider, account("29AAGCB7383J1Z4")));
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success(
                "123456789012", Instant.now(), Instant.now().plusSeconds(86400), "GSP", "ref-1"));

        EwayBill saved = service.generatePartAForShipment(SHIPMENT, sampleData(), validContext());

        org.mockito.ArgumentCaptor<EwayBillProvider.PartARequest> request =
                org.mockito.ArgumentCaptor.forClass(EwayBillProvider.PartARequest.class);
        verify(provider).generatePartA(request.capture());
        assertThat(request.getValue().transporterId()).isEqualTo("29AAGCB7383J1Z4");
        assertThat(request.getValue().requestId()).isEqualTo(saved.getLastRequestId().toString());
        assertThat(saved.getTransporterId()).isEqualTo("29AAGCB7383J1Z4");
        assertThat(saved.getLastAttemptOutcome())
                .isEqualTo(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.SUCCESS);
        assertThat(events).singleElement().satisfies(e -> {
            assertThat(e.getOperation()).isEqualTo(com.courier.modules.ewaybill.domain.EwayBillOperation.PART_A);
            assertThat(e.getGstin()).isEqualTo("27AAPFU0939F1ZV");
            assertThat(e.getRequestPayload()).contains("INV-001");
        });
    }

    @Test
    @DisplayName("a later dispatch leg with a new vehicle sends Part-B again, as leg 2")
    void secondLegSendsPartBAgain() {
        EwayBill bill = issued("MH12AB1234", 1);
        when(repository.findAllByShipmentIdInWithinCompany(List.of(SHIPMENT), COMPANY)).thenReturn(List.of(bill));
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref-3"));

        service.triggerPartBForShipments(List.of(SHIPMENT), new EwayBillService.DispatchDetails("KA01CD5678", "ROAD", BRANCH));

        org.mockito.ArgumentCaptor<EwayBillProvider.PartBRequest> request =
                org.mockito.ArgumentCaptor.forClass(EwayBillProvider.PartBRequest.class);
        verify(provider).updatePartB(request.capture());
        assertThat(request.getValue().vehicleNumber()).isEqualTo("KA01CD5678");
        assertThat(request.getValue().leg()).isEqualTo(2);
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getPartBCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("a dispatch with the same vehicle, or of an expired bill, sends nothing")
    void sameVehicleOrExpiredSkipped() {
        EwayBill same = issued("MH12AB1234", 1);
        EwayBill expired = issued("MH12AB1234", 1);
        expired.setShipmentId(UUID.randomUUID());
        expired.setValidUntil(Instant.now().minusSeconds(60));
        when(repository.findAllByShipmentIdInWithinCompany(any(), any()))
                .thenReturn(List.of(same, expired)).thenReturn(List.of(expired));

        service.triggerPartBForShipments(List.of(SHIPMENT, expired.getShipmentId()), new EwayBillService.DispatchDetails("MH12AB1234", "ROAD", BRANCH));
        service.triggerPartBForShipments(List.of(expired.getShipmentId()), new EwayBillService.DispatchDetails("KA01CD5678", "ROAD", BRANCH));

        verify(provider, never()).updatePartB(any());
    }

    @Test
    @DisplayName("an unanswered Part-A is looked up before retrying, and the bill found is adopted, not raised twice")
    void unknownPartALookedUpBeforeRetry() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.unknown("GSP", "read timed out"));
        EwayBill bill = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastAttemptOutcome())
                .isEqualTo(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.UNKNOWN);

        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.found(
                "331000123456", Instant.now(), Instant.now().plusSeconds(86400)));
        EwayBill retried = service.retry(bill.getId());

        assertThat(retried.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
        assertThat(retried.getEwayBillNumber()).isEqualTo("331000123456");
        verify(provider, times(1)).generatePartA(any());
        assertThat(events).extracting(com.courier.modules.ewaybill.domain.EwayBillEvent::getOperation)
                .containsExactly(com.courier.modules.ewaybill.domain.EwayBillOperation.PART_A,
                        com.courier.modules.ewaybill.domain.EwayBillOperation.LOOKUP);
    }

    @Test
    @DisplayName("an unanswered Part-A whose lookup finds nothing is raised again")
    void unknownPartANotFoundIsRaised() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(provider.generatePartA(any()))
                .thenReturn(EwayBillProvider.PartAResult.unknown("GSP", "read timed out"))
                .thenReturn(EwayBillProvider.PartAResult.success("123456789012", Instant.now(),
                        Instant.now().plusSeconds(86400), "GSP", "ref"));
        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.notFound());
        EwayBill bill = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());

        EwayBill retried = service.retry(bill.getId());

        assertThat(retried.getEwayBillNumber()).isEqualTo("123456789012");
        verify(provider, times(2)).generatePartA(any());
    }

    @Test
    @DisplayName("a lookup that cannot answer stops the retry rather than risk a second bill")
    void unanswerableLookupStopsRetry() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.unknown("GSP", "read timed out"));
        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.failure("portal down"));
        EwayBill bill = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());

        assertThatThrownBy(() -> service.retry(bill.getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Check the E-Way Bill portal");
        verify(provider, times(1)).generatePartA(any());
    }

    @Test
    @DisplayName("a bill another worker is calling right now is left alone")
    void liveClaimIsSkipped() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.PART_A_PENDING)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000"))
                .lastAttemptOutcome(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.IN_FLIGHT)
                .lastAttemptAt(Instant.now()).build();
        bill.setId(UUID.randomUUID());
        stored.put(bill.getId(), bill);

        worker.partA(COMPANY, bill.getId());

        verify(provider, never()).generatePartA(any());
        assertThatThrownBy(() -> service.retry(bill.getId())).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("a pending bill whose call died with the server can be retried, looking it up first")
    void stuckPendingCanBeRetried() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.PART_A_PENDING)
                .invoiceNumber("INV-001").invoiceDate(LocalDate.now()).invoiceValue(new BigDecimal("60000"))
                .lastAttemptOutcome(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.IN_FLIGHT)
                .lastAttemptAt(Instant.now().minusSeconds(600)).build();
        bill.setId(UUID.randomUUID());
        stored.put(bill.getId(), bill);
        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.notFound());
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success(
                "123456789012", Instant.now(), Instant.now().plusSeconds(86400), "GSP", "ref"));

        EwayBill retried = service.retry(bill.getId());

        assertThat(retried.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
        verify(provider).findByDocument(any());
    }

    @Test
    @DisplayName("cancelling an issued bill needs a reason; OTHERS needs remarks")
    void cancelNeedsReason() {
        EwayBill bill = issued("MH12AB1234", 1);

        assertThatThrownBy(() -> service.cancel(bill.getId(), null, "x"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Pick why");
        assertThatThrownBy(() -> service.cancel(bill.getId(), "OTHERS", " "))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("remarks");
        assertThatThrownBy(() -> service.cancel(bill.getId(), "BORED", null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("cancel reason");
        verify(provider, never()).cancel(any());
    }

    @Test
    @DisplayName("a refused cancel leaves the bill as it was and says why")
    void refusedCancelKeepsBill() {
        EwayBill bill = issued("MH12AB1234", 1);
        when(provider.cancel(any())).thenReturn(EwayBillProvider.CancelResult.failure("past 24 hours"));

        assertThatThrownBy(() -> service.cancel(bill.getId(), "ORDER_CANCELLED", null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("past 24 hours");
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getLastAttemptOutcome())
                .isEqualTo(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.REJECTED);
    }

    @Test
    void raisedByAmboxCancelsWithin24Hours() {
        EwayBill bill = issued("MH12AB1234", 1);
        bill.setPartAGeneratedAt(Instant.now().minus(java.time.Duration.ofMinutes(24 * 60 - 1)));
        when(provider.cancel(any())).thenReturn(EwayBillProvider.CancelResult.ok());

        assertThat(service.cancel(bill.getId(), "DUPLICATE", null).getStatus()).isEqualTo(EwayBillStatus.CANCELLED);
        verify(provider).cancel(any());
    }

    @Test
    void after24HoursRefused() {
        EwayBill bill = issued("MH12AB1234", 1);
        bill.setPartAGeneratedAt(Instant.now().minus(java.time.Duration.ofMinutes(24 * 60 + 1)));

        assertThatThrownBy(() -> service.cancel(bill.getId(), "DUPLICATE", null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("24 hours");
        verify(provider, never()).cancel(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
    }

    @Test
    void typedNumberIsOnlyDetached() {
        useAccount();
        EwayBill bill = typedBill();

        EwayBill saved = service.cancel(bill.getId(), "OTHERS", "wrong shipment " + "x".repeat(490));

        verify(provider, never()).cancel(any());
        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.CANCELLED);
        assertThat(saved.getRemarks()).startsWith("wrong shipment").hasSizeLessThanOrEqualTo(500)
                .endsWith("Number entered by hand: cancel it on the portal too if it is not used.");
    }

    @Test
    @DisplayName("a bill with no number yet is cancelled here only, without a reason")
    void unissuedCancelIsLocal() {
        EwayBill bill = EwayBill.builder().shipmentId(SHIPMENT).status(EwayBillStatus.FAILED)
                .invoiceNumber("INV").invoiceDate(LocalDate.now()).invoiceValue(BigDecimal.TEN).build();
        bill.setId(UUID.randomUUID());
        stored.put(bill.getId(), bill);

        assertThat(service.cancel(bill.getId(), "booked twice").getStatus()).isEqualTo(EwayBillStatus.CANCELLED);
        verify(provider, never()).cancel(any());
    }

    // ------------------------------------------------------------- checks before sending

    @Test
    void invalidBillIsNotSent() {
        useAccount();
        EwayBill bill = pending();
        bill.setConsigneePincode("5600");
        bill.setDocumentNumber("INV_1");

        worker.partA(COMPANY, bill.getId());

        verify(provider, never()).generatePartA(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastAttemptOutcome())
                .isEqualTo(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.REJECTED);
        assertThat(bill.getLastError()).isEqualTo(new EwayBillPreflight().check(bill,
                List.of(EwayBillPreflightTest.validLine()), LocalDate.now()).summary()).contains("pincode");
    }

    // ------------------------------------------------------------- who gets an automatic bill

    private void gateRefuses(String why) {
        org.mockito.Mockito.doReturn(java.util.Optional.of(why)).when(gate)
                .refusal(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void refusalStopsBooking() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        gateRefuses("not authorised");

        assertThatThrownBy(() -> service.generatePartAForShipment(SHIPMENT, sampleData(), validContext()))
                .isInstanceOf(BusinessRuleException.class).hasMessage("not authorised");
        verify(provider, never()).generatePartA(any());
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("editing a shipment whose unsent bill cannot go is saved; the bill says why")
    void refusalOnEditMarksTheBill() {
        EwayBill bill = pending();
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(bill));
        gateRefuses("not authorised");

        EwayBill saved = service.generatePartAForShipment(SHIPMENT, sampleData(), validContext());

        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(saved.getLastError()).isEqualTo("not authorised");
        verify(provider, never()).generatePartA(any());
    }

    @Test
    void typedNumberSkipsGate() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        gateRefuses("not authorised");

        assertThat(service.generatePartAForShipment(SHIPMENT, typedData("123456789012"), validContext()).getStatus())
                .isEqualTo(EwayBillStatus.GENERATED);
    }

    @Test
    void gateSeesTheInvoiceCountAndLines() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        ShipmentEwayBillContext c = validContext();
        service.generatePartAForShipment(SHIPMENT, sampleData(), new ShipmentEwayBillContext(c.consignorName(),
                c.consignorAddress(), c.consignorPincode(), c.consigneeName(), c.consigneeAddress(),
                c.consigneePincode(), c.productDescription(), c.consignorGst(), c.consigneeGst(), c.invoiceId(),
                c.lines(), 3));

        verify(gate).refusal(any(), any(), org.mockito.ArgumentMatchers.argThat(
                l -> l.size() == 1 && "84713010".equals(l.get(0).getHsnCode())), org.mockito.ArgumentMatchers.eq(3));
    }

    @Test
    void code720MarksEInvoice() {
        useAccount();
        EwayBill bill = pending();
        bill.setConsignorName("Sender Traders");
        when(provider.generatePartA(any())).thenReturn(
                EwayBillProvider.PartAResult.rejected("GSP", "supplier is enabled for e-invoice (720)", "720"));

        worker.partA(COMPANY, bill.getId());

        verify(consignorService).markEInvoice(COMPANY, bill.getConsignorGstin(), "Sender Traders");
        assertThat(bill.getLastError()).isEqualTo("Sender Traders uses e-invoicing, so the E-Way Bill must come from "
                + "their e-invoice. Enter the E-Way Bill number.");
    }

    // ------------------------------------------------------------- automatic retry

    private static final com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome UNKNOWN =
            com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.UNKNOWN;

    @Test
    @DisplayName("the GSP answers after our timeout: the bill is found, never raised again")
    void timedOutBillIsFoundNotRaisedAgain() {
        try (var gsp = new com.courier.modules.ewaybill.infrastructure.nic.FakeGsp()) {
            when(resolver.resolve(any(), any(), any())).thenReturn(
                    new com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver.Resolved(
                            new com.courier.modules.ewaybill.infrastructure.nic.NicEwayBillClient("FAKE",
                                    gsp.transport(),
                                    new com.courier.modules.ewaybill.infrastructure.nic.NicEwayBillFormat()),
                            account("29AAGCB7383J1Z4")));
            EwayBill bill = pending();
            gsp.mode(com.courier.modules.ewaybill.infrastructure.nic.FakeGsp.Mode.TIMEOUT_AFTER_SAVING);
            worker.partA(COMPANY, bill.getId());
            assertThat(bill.getLastAttemptOutcome()).isEqualTo(UNKNOWN);
            assertThat(bill.getNextRetryAt()).isAfter(Instant.now());

            gsp.mode(com.courier.modules.ewaybill.infrastructure.nic.FakeGsp.Mode.OK);
            worker.recover(COMPANY, bill.getId());

            assertThat(gsp.generateCalls()).isEqualTo(1);
            assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
            assertThat(bill.getEwayBillNumber()).isEqualTo(gsp.billsByDocument().get("INV-001"));
            assertThat(bill.getNextRetryAt()).isNull();
            assertThat(bill.getFirstFailedAt()).isNull();
        }
    }

    @Test
    void unavailableIsRetriedLaterAndLater() {
        EwayBill bill = pending();
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.unavailable("GSP", "down"));

        worker.partA(COMPANY, bill.getId());
        assertThat(bill.getNextRetryAt()).isBetween(Instant.now().plusSeconds(290), Instant.now().plusSeconds(301));
        Instant first = bill.getFirstFailedAt();

        worker.recover(COMPANY, bill.getId());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getFirstFailedAt()).isEqualTo(first);
        assertThat(bill.getNextRetryAt()).isBetween(Instant.now().plusSeconds(890), Instant.now().plusSeconds(901));
        verify(provider, times(2)).generatePartA(any());
        verify(provider, never()).findByDocument(any());
    }

    private EwayBill unanswered() {
        EwayBill bill = pending();
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.unknown("GSP", "timed out"));
        worker.partA(COMPANY, bill.getId());
        return bill;
    }

    @Test
    void unsupportedLookupWaitsForPerson() {
        EwayBill bill = unanswered();
        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.unsupported());

        worker.recover(COMPANY, bill.getId());

        verify(provider, times(1)).generatePartA(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastAttemptOutcome()).isEqualTo(UNKNOWN);
        assertThat(bill.getNextRetryAt()).isNull();
        assertThat(bill.getLastError()).contains("Check the E-Way Bill portal");
    }

    @Test
    void checkedOnPortalRaisesAgain() {
        EwayBill bill = unanswered();
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success(
                "123456789012", null, null, "GSP", null));

        service.retry(bill.getId(), true);

        verify(provider, never()).findByDocument(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
    }

    @Test
    void unknownPartBAlreadyOnBillIsSuccess() {
        Instant until = Instant.now().plusSeconds(5 * 86400);
        EwayBill bill = dispatchedWith(issued("MH12AB1234", 1), EwayBillProvider.PartBResult.unknown("timed out"));
        when(provider.findVehicle("123456789012", "KA01CD5678"))
                .thenReturn(EwayBillProvider.VehicleLookupResult.found(until));

        worker.recover(COMPANY, bill.getId());

        verify(provider, times(1)).updatePartB(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getValidUntil()).isEqualTo(until);
        assertThat(bill.isPartBWanted()).isFalse();
    }

    @Test
    void unknownPartBThatCannotBeCheckedWaitsForPerson() {
        EwayBill bill = dispatchedWith(issued("MH12AB1234", 1), EwayBillProvider.PartBResult.unknown("timed out"));

        worker.recover(COMPANY, bill.getId());

        verify(provider, times(1)).updatePartB(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getNextRetryAt()).isNull();
    }

    @Test
    void rejectedIsNeverRetried() {
        EwayBill bill = pending();
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.rejected("GSP", "bad", "1"));

        worker.partA(COMPANY, bill.getId());

        assertThat(bill.getNextRetryAt()).isNull();
    }

    @Test
    @DisplayName("a wrong password stops after one call; saving the account lets the waiting bills go")
    void badLoginStopsAccount() {
        var config = new com.courier.modules.ewaybill.domain.CompanyEwayBillConfig();
        config.setCompanyId(COMPANY);
        config.setVersion(0L);
        config.setGstin("27AAPFU0939F1ZV");
        config.setEnabled(true);
        config.setApiUsername("u");
        config.setApiPassword("p");
        var configs = org.mockito.Mockito.mock(
                com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository.class);
        when(configs.findAllWithinCompany(COMPANY)).thenReturn(List.of(config));
        when(configs.findByIdWithinCompany(config.getId(), COMPANY)).thenReturn(java.util.Optional.of(config));
        when(configs.save(any())).thenAnswer(inv -> inv.getArgument(0));
        var factory = org.mockito.Mockito.mock(
                com.courier.modules.ewaybill.application.provider.EwayBillProviderFactory.class);
        when(factory.gspProvider()).thenReturn("GENERIC");
        when(factory.create(any())).thenReturn(provider);
        var policy = new com.courier.modules.ewaybill.application.provider.EwayBillSandboxPolicy(true);
        var realResolver = new com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver(configs,
                new com.courier.modules.ewaybill.application.provider.UnconfiguredEwayBillProvider(),
                List.of(factory), policy);
        buildService(realResolver);
        when(provider.generatePartA(any())).thenReturn(
                EwayBillProvider.PartAResult.accountRefused("GSP", "Invalid Password (102)"));
        EwayBill one = pending();
        EwayBill two = pending();

        worker.partA(COMPANY, one.getId());
        worker.partA(COMPANY, two.getId());

        verify(provider, times(1)).generatePartA(any());
        assertThat(config.isBlocked()).isTrue();
        assertThat(config.getBlockedReason()).contains("Invalid Password");
        assertThat(List.of(one, two)).allSatisfy(b -> {
            assertThat(b.getLastAttemptOutcome())
                    .isEqualTo(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.ACCOUNT);
            assertThat(b.getNextRetryAt()).isNull();
        });

        new CompanyEwayBillConfigServiceImpl(configs, auditService, repository, realResolver, policy,
                transactionManager).update(config.getId(),
                new CompanyEwayBillConfigService.Command("27AAPFU0939F1ZV", true, config.getMode(), "GENERIC", null,
                        "u", "right", null, null, null));

        assertThat(config.isBlocked()).isFalse();
        verify(repository).resumeAfterAccountFix(org.mockito.ArgumentMatchers.eq(COMPANY), any());
    }

    @Test
    @DisplayName("an unanswered bill keeps its lookup while the account is blocked")
    void blockedAccountKeepsAnUnansweredBillUnknown() {
        EwayBill bill = unanswered();
        when(resolver.resolve(any(), any(), any())).thenReturn(
                new com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver.Resolved(
                        new com.courier.modules.ewaybill.application.provider.BlockedEwayBillProvider("wrong password"),
                        account(null)));

        worker.recover(COMPANY, bill.getId());

        assertThat(bill.getLastAttemptOutcome()).isEqualTo(UNKNOWN);
        assertThat(bill.getLastError()).contains("wrong password");
    }

    @Test
    @DisplayName("a bill prepared but never called (server stopped) is due in five minutes; a hand-noted one is not")
    void preparedBillsAreDueSoon() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(service.generatePartAForShipment(SHIPMENT, sampleData(), validContext()).getNextRetryAt())
                    .isBetween(Instant.now().plusSeconds(290), Instant.now().plusSeconds(301));
            assertThat(service.upsertForShipment(SHIPMENT, sampleData()).getNextRetryAt()).isNull();
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void recoverWithoutAnyGspMakesNoCall() {
        EwayBill bill = pending();
        bill.setNextRetryAt(Instant.now());
        when(resolver.hasNoProvider(COMPANY)).thenReturn(true);

        worker.recover(COMPANY, bill.getId());

        verify(provider, never()).generatePartA(any());
        assertThat(bill.getStatus()).as("seen under Needs correction").isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastError()).contains("No GSP account is switched on");
        assertThat(bill.getLastAttemptOutcome()).as("resumed when an account is switched on")
                .isEqualTo(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.ACCOUNT);
        assertThat(bill.getNextRetryAt()).isNull();

        EwayBill unknown = unanswered();
        worker.recover(COMPANY, unknown.getId());
        assertThat(unknown.getLastAttemptOutcome()).as("still looked up first").isEqualTo(UNKNOWN);
        assertThat(unknown.getNextRetryAt()).isNull();
    }

    @Test
    @DisplayName("a login refused after the account was saved again is tried again, not held")
    void lateLoginRefusalIsRetried() {
        useAccount();
        when(provider.generatePartA(any())).thenReturn(
                EwayBillProvider.PartAResult.accountRefused("GSP", "Invalid Password (102)"));
        when(resolver.block(any(), any())).thenReturn(false);
        EwayBill bill = pending();

        worker.partA(COMPANY, bill.getId());

        assertThat(bill.getNextRetryAt()).isNotNull();
        assertThat(bill.getLastAttemptOutcome())
                .isEqualTo(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.UNAVAILABLE);
    }

    @Test
    void snapshotSaysHowTheLastCallEnded() {
        current(unanswered());

        assertThat(service.findLatestForShipment(SHIPMENT).orElseThrow().lastAttemptOutcome()).isEqualTo("UNKNOWN");
    }

    @Test
    @DisplayName("a typed number of the wrong length is refused when it is typed")
    void typedNumberLengthIsCheckedAtOnce() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        assertThatThrownBy(() -> service.generatePartAForShipment(SHIPMENT, typedData("12345"), sampleContext()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("12 or 14 digits");
        assertThatThrownBy(() -> service.upsertForShipment(SHIPMENT, typedData("1234567890123")))
                .hasMessageContaining("12 or 14 digits");
        assertThatThrownBy(() -> service.create(new CreateEwayBillCommand(SHIPMENT, typedData("ABC"))))
                .hasMessageContaining("12 or 14 digits");
        assertThat(service.create(new CreateEwayBillCommand(SHIPMENT, typedData("1234 5678 9012"))).getEwayBillNumber())
                .isEqualTo("123456789012");
    }

    @Test
    void typedNumberOfAnotherShipmentIsNamed() {
        when(repository.findShipmentNumbersHolding(org.mockito.ArgumentMatchers.eq("123456789012"), any(), any()))
                .thenReturn(List.of("SHP-7"));

        assertThatThrownBy(() -> service.generatePartAForShipment(SHIPMENT, typedData("123456789012"), sampleContext()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already belongs to shipment SHP-7");
    }

    @Test
    @DisplayName("a wrong number stored earlier is named in plain words, not as a program error")
    void oldWrongNumberIsExplained() {
        useAccount();
        EwayBill bill = issued("MH12AB1234", 1);
        bill.setEwayBillNumber("12345");

        dispatch(bill, "KA01CD5678");

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastError()).contains("12345").contains("12 or 14 digits");
        verify(provider, never()).updatePartB(any());
        assertThatThrownBy(() -> {
            bill.setValidUntil(Instant.now().plusSeconds(3600));
            service.extend(bill.getId(), extension(100, "x"));
        }).hasMessageContaining("12 or 14 digits");
    }

    @Test
    void retryNamesTheStepThatFailed() {
        EwayBill bill = refused();
        bill.setPartBWanted(true);
        bill.setVehicleNumber("KA01CD5678");
        bill.setDispatchBranchId(BRANCH);
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.failure("vehicle not registered"));

        assertThatThrownBy(() -> service.retry(bill.getId())).hasMessageContaining("Part-B retry failed: vehicle");
    }

    // ------------------------------------------------------------- correct and retry

    private EwayBill refused() {
        useAccount();
        EwayBill bill = pending();
        bill.setVersion(4L);
        bill.setStatus(EwayBillStatus.FAILED);
        bill.setConsigneePincode("999999");
        bill.setConsigneeTradeName("Old Trade");
        bill.setLastAttemptOutcome(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.REJECTED);
        bill.setLastError("pincode does not exist");
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success("123456789012", null,
                null, "GSP", null));
        // lines are read back as they were last saved
        List<com.courier.modules.ewaybill.domain.EwayBillItem> lines =
                new java.util.ArrayList<>(List.of(EwayBillPreflightTest.validLine()));
        when(itemRepository.findAllByEwayBillIdWithinCompany(bill.getId(), COMPANY)).thenAnswer(inv ->
                List.copyOf(lines));
        when(itemRepository.save(any())).thenAnswer(inv -> {
            lines.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        org.mockito.Mockito.doAnswer(inv -> {
            lines.clear();
            return null;
        }).when(itemRepository).deleteAllByEwayBillIdAndCompanyId(bill.getId(), COMPANY);
        return bill;
    }

    private static com.courier.modules.ewaybill.application.command.CorrectEwayBillCommand correction(Long version,
                                                                                                      String hsn) {
        return new com.courier.modules.ewaybill.application.command.CorrectEwayBillCommand(version, "INVOICE",
                "INV-9", LocalDate.now(), new BigDecimal("118000"), 840,
                new com.courier.modules.ewaybill.application.command.CorrectEwayBillCommand.Party("27AAPFU0939F1ZV",
                        "Sender", "1 Market Yard", "Pune", "411001", "27"),
                new com.courier.modules.ewaybill.application.command.CorrectEwayBillCommand.Party(null,
                        "Receiver", "2 Main Road", "Bengaluru", "560001", "29"),
                List.of(new EwayBillService.GoodsLine("Phone", hsn, BigDecimal.ONE, "NOS",
                        new BigDecimal("100000"), null, null, new BigDecimal("18"), null)));
    }

    @Test
    void correctSendsNewData() {
        EwayBill bill = refused();

        EwayBill saved = service.correct(bill.getId(), correction(4L, "85171300"));

        org.mockito.ArgumentCaptor<EwayBillProvider.PartARequest> sent =
                org.mockito.ArgumentCaptor.forClass(EwayBillProvider.PartARequest.class);
        verify(provider).generatePartA(sent.capture());
        assertThat(sent.getValue().consigneePincode()).isEqualTo("560001");
        assertThat(sent.getValue().consigneeGstin()).isNull();
        assertThat(sent.getValue().consigneeTradeName()).as("the old trade name would be sent instead").isNull();
        assertThat(sent.getValue().documentNumber()).isEqualTo("INV-9");
        assertThat(sent.getValue().lines()).singleElement().satisfies(l ->
                assertThat(l.hsnCode()).isEqualTo("85171300"));
        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
        assertThat(saved.getInvoiceNumber()).as("still the booking's invoice").isEqualTo("INV-001");
    }

    @Test
    void correctRecalculatesTotals() {
        EwayBill bill = refused();

        service.correct(bill.getId(), correction(4L, "85171300"));

        assertThat(bill.getTaxableValue()).isEqualByComparingTo("100000");
        assertThat(bill.getIgstAmount()).isEqualTo(new BigDecimal("18000.00"));
        assertThat(bill.getCgstAmount()).isEqualByComparingTo("0");
    }

    private void correctRefused(EwayBill bill, String why) {
        assertThatThrownBy(() -> service.correct(bill.getId(), correction(4L, "85171300")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining(why);
        verify(provider, never()).generatePartA(any());
        verify(itemRepository, never()).deleteAllByEwayBillIdAndCompanyId(any(), any());
    }

    @Test
    void correctRefusedOnceNumbered() {
        EwayBill bill = refused();
        bill.setEwayBillNumber("123456789012");
        correctRefused(bill, "already has a number");
    }

    @Test
    void correctRefusedWhileCallRuns() {
        EwayBill bill = refused();
        bill.setStatus(EwayBillStatus.PART_A_PENDING);
        bill.setLastAttemptOutcome(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.IN_FLIGHT);
        bill.setLastAttemptAt(Instant.now());
        correctRefused(bill, "running right now");
    }

    @Test
    void correctRefusedWhenUnknown() {
        EwayBill bill = refused();
        bill.setLastAttemptOutcome(UNKNOWN);
        correctRefused(bill, "Retry it first");
    }

    @Test
    void staleVersionRefused() {
        EwayBill bill = refused();

        assertThatThrownBy(() -> service.correct(bill.getId(), correction(3L, "85171300")))
                .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);
        assertThat(bill.getConsigneePincode()).isEqualTo("999999");
    }

    @Test
    void correctStillInvalidIsSavedNotSent() {
        EwayBill bill = refused();

        EwayBill saved = service.correct(bill.getId(), correction(4L, "85"));

        verify(provider, never()).generatePartA(any());
        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(saved.getConsigneePincode()).isEqualTo("560001");
        EwayBillService.EwayBillDetail detail = service.detail(bill.getId());
        assertThat(detail.checks().errors()).extracting(EwayBillPreflight.Problem::field)
                .containsExactly("lines[0].hsnCode");
        assertThat(detail.lines()).singleElement().satisfies(l -> assertThat(l.getHsnCode()).isEqualTo("85"));
    }

    @Test
    @DisplayName("Retry cannot send a bill for a customer who has not authorised us")
    void retryAsksTheGateToo() {
        EwayBill bill = refused();
        gateRefuses("not authorised");
        when(repository.countInvoices(SHIPMENT, COMPANY)).thenReturn(2L);

        assertThatThrownBy(() -> service.retry(bill.getId())).hasMessageContaining("not authorised");

        verify(provider, never()).generatePartA(any());
        verify(gate).refusal(any(), any(), any(), org.mockito.ArgumentMatchers.eq(2));
    }

    @Test
    void shipmentEditRefreshesWaitingBill() {
        EwayBill bill = refused();
        bill.setNextRetryAt(Instant.now().plusSeconds(9999));
        bill.setFirstFailedAt(Instant.now().minusSeconds(9999));
        bill.setAutoRetries(3);
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(bill));

        service.generatePartAForShipment(SHIPMENT, sampleData(), validContext());

        verify(itemRepository).deleteAllByEwayBillIdAndCompanyId(bill.getId(), COMPANY);
        org.mockito.ArgumentCaptor<EwayBillProvider.PartARequest> sent =
                org.mockito.ArgumentCaptor.forClass(EwayBillProvider.PartARequest.class);
        verify(provider).generatePartA(sent.capture());
        assertThat(sent.getValue().consigneePincode()).isEqualTo("560001");
        assertThat(bill.getAutoRetries()).isZero();
        assertThat(bill.getFirstFailedAt()).isNull();
        assertThat(bill.getNextRetryAt()).isNull();
    }

    // ------------------------------------------------------------- test bills

    private EwayBill raisedWith(boolean production) {
        var a = new com.courier.modules.ewaybill.application.provider.GspAccount(UUID.randomUUID(), 0L, COMPANY,
                "29AAGCB7383J1Z4", production, "GENERIC", null, "u", "p", null, null);
        when(resolver.resolve(any(), any(), any())).thenReturn(
                new com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver.Resolved(provider, a));
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success("123456789012", null,
                null, "GSP", null));
        EwayBill bill = pending();
        worker.partA(COMPANY, bill.getId());
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(bill));
        return bill;
    }

    @Test
    void sandboxBillIsMarked() {
        assertThat(raisedWith(false).isTestBill()).isTrue();
        var snapshot = service.findLatestForShipment(SHIPMENT).orElseThrow();
        assertThat(snapshot.ewayBillNumber()).isEqualTo("TEST 123456789012");
        assertThat(snapshot.testBill()).isTrue();
    }

    @Test
    void productionBillIsNotMarked() {
        assertThat(raisedWith(true).isTestBill()).isFalse();
        var snapshot = service.findLatestForShipment(SHIPMENT).orElseThrow();
        assertThat(snapshot.ewayBillNumber()).isEqualTo("123456789012");
        assertThat(snapshot.testBill()).isFalse();
    }

    // ------------------------------------------------------------- expiry and extension

    private EwayBill endingIn(java.time.Duration left) {
        EwayBill bill = issued("MH12AB1234", 1);
        bill.setValidUntil(Instant.now().plus(left));
        bill.setDistance(300);
        return bill;
    }

    private static EwayBillService.ExtendCommand extension(int km, String remarks) {
        return new EwayBillService.ExtendCommand(com.courier.modules.ewaybill.domain.EwayBillExtendReason.ACCIDENT,
                remarks, "Pune", "411001", km);
    }

    @Test
    void expiresEightHoursAfterValidity() {
        EwayBill recent = endingIn(java.time.Duration.ofMinutes(-479));
        EwayBill old = endingIn(java.time.Duration.ofMinutes(-481));
        EwayBill unknown = issued("MH12AB1234", 1);
        unknown.setValidUntil(null);

        List.of(recent, old, unknown).forEach(b -> worker.expire(COMPANY, b.getId()));

        assertThat(recent.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(old.getStatus()).isEqualTo(EwayBillStatus.EXPIRED);
        assertThat(unknown.getStatus()).as("validity never known").isEqualTo(EwayBillStatus.GENERATED);
    }

    @Test
    void extendOnlyInWindow() {
        when(provider.extend(any())).thenReturn(EwayBillProvider.ExtendResult.ok(Instant.now().plusSeconds(99999)));
        EwayBill early = endingIn(java.time.Duration.ofHours(9));
        EwayBill late = endingIn(java.time.Duration.ofHours(-9));
        assertThatThrownBy(() -> service.extend(early.getId(), extension(100, "breakdown")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("8 hours before");
        assertThatThrownBy(() -> service.extend(late.getId(), extension(100, "breakdown")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("8 hours");
        verify(provider, never()).extend(any());

        EwayBill now = endingIn(java.time.Duration.ofHours(7));
        Instant before = now.getValidUntil();
        service.extend(now.getId(), extension(100, "breakdown"));

        assertThat(now.getValidUntil()).isAfter(before);
        assertThat(now.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        org.mockito.ArgumentCaptor<EwayBillProvider.ExtendRequest> sent =
                org.mockito.ArgumentCaptor.forClass(EwayBillProvider.ExtendRequest.class);
        verify(provider).extend(sent.capture());
        assertThat(sent.getValue().fromStateCode()).isEqualTo("27");
        assertThat(sent.getValue().reasonCode()).isEqualTo("ACCIDENT");
    }

    @Test
    void extendNeedsRemarksAndASensibleDistance() {
        EwayBill bill = endingIn(java.time.Duration.ofHours(1));

        assertThatThrownBy(() -> service.extend(bill.getId(), extension(100, " "))).hasMessageContaining("remarks");
        assertThatThrownBy(() -> service.extend(bill.getId(), extension(301, "x"))).hasMessageContaining("300 km");
        assertThatThrownBy(() -> service.extend(bill.getId(), extension(0, "x"))).hasMessageContaining("distance");
        verify(provider, never()).extend(any());
    }

    @Test
    void refusedExtensionLeavesTheBill() {
        EwayBill bill = endingIn(java.time.Duration.ofHours(1));
        Instant before = bill.getValidUntil();
        when(provider.extend(any())).thenReturn(EwayBillProvider.ExtendResult.failure(
                EwayBillProvider.FailureKind.REJECTED, "not the current transporter"));

        assertThatThrownBy(() -> service.extend(bill.getId(), extension(100, "x")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not the current transporter");
        assertThat(bill.getValidUntil()).isEqualTo(before);
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
    }

    @Test
    void expiredRetryRefusedUnlessDiscarded() {
        EwayBill bill = issued("MH12AB1234", 1);
        bill.setStatus(EwayBillStatus.EXPIRED);
        when(provider.getStatus("123456789012")).thenReturn(new EwayBillProvider.StatusResult(true, "ACT", null));
        assertThatThrownBy(() -> service.retry(bill.getId())).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("extend it or cancel it on the portal");
        verify(provider, never()).generatePartA(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.EXPIRED);

        when(provider.getStatus("123456789012")).thenReturn(new EwayBillProvider.StatusResult(true, "DIS", null));
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success("123456789099", null,
                null, "GSP", null));
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref"));
        service.retry(bill.getId());

        assertThat(bill.getEwayBillNumber()).isEqualTo("123456789099");
        assertThat(bill.getStatus()).as("the vehicle goes on the new bill too").isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getPartBCount()).isEqualTo(1);
        assertThat(bill.getValidUntil()).as("the old bill's validity is not the new one's").isNull();
    }

    // ------------------------------------------------------------- failure kinds, validity

    private EwayBill dispatchedWith(EwayBill bill, EwayBillProvider.PartBResult result) {
        when(repository.findAllByShipmentIdInWithinCompany(List.of(SHIPMENT), COMPANY)).thenReturn(List.of(bill));
        when(provider.updatePartB(any())).thenReturn(result);
        service.triggerPartBForShipments(List.of(SHIPMENT), new EwayBillService.DispatchDetails("KA01CD5678", "ROAD", BRANCH));
        return bill;
    }

    @Test
    void partBValiditySaved() {
        Instant until = Instant.now().plusSeconds(5 * 86400).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);

        EwayBill bill = dispatchedWith(issued("MH12AB1234", 1),
                EwayBillProvider.PartBResult.success("ref", Instant.now(), until));

        assertThat(bill.getValidUntil()).isEqualTo(until);
    }

    @Test
    void partBWithoutValidityKeepsOldOne() {
        EwayBill issued = issued("MH12AB1234", 1);
        Instant before = issued.getValidUntil();

        EwayBill bill = dispatchedWith(issued, EwayBillProvider.PartBResult.success("ref"));

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.getValidUntil()).isEqualTo(before);
    }

    @Test
    void unavailableIsNotRejected() {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());
        when(provider.generatePartA(any()))
                .thenReturn(EwayBillProvider.PartAResult.unavailable("GSP", "portal down"))
                .thenReturn(EwayBillProvider.PartAResult.accountRefused("GSP", "wrong password"))
                .thenReturn(EwayBillProvider.PartAResult.rejected("GSP", "bad HSN", "233"));

        EwayBill down = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());
        EwayBill account = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());
        EwayBill rejected = service.generatePartAForShipment(SHIPMENT, sampleData(), sampleContext());

        assertThat(List.of(down, account, rejected)).extracting(EwayBill::getStatus)
                .containsOnly(EwayBillStatus.FAILED);
        assertThat(List.of(down, account, rejected)).extracting(EwayBill::getLastAttemptOutcome).containsExactly(
                com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.UNAVAILABLE,
                com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.ACCOUNT,
                com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.REJECTED);
    }

    @Test
    void unansweredPartBIsUnknown() {
        EwayBill bill = dispatchedWith(issued("MH12AB1234", 1), EwayBillProvider.PartBResult.unknown("timed out"));

        assertThat(bill.getLastAttemptOutcome())
                .isEqualTo(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.UNKNOWN);
    }

    // ------------------------------------------------------------- shipment edited without E-Way Bill fields

    private ShipmentEwayBillContext contextTo(String consigneePincode, String consigneeName) {
        ShipmentEwayBillContext c = validContext();
        return new ShipmentEwayBillContext(c.consignorName(), c.consignorAddress(), c.consignorPincode(),
                consigneeName, c.consigneeAddress(), consigneePincode, c.productDescription(), c.consignorGst(),
                c.consigneeGst(), null, c.lines());
    }

    private EwayBill current(EwayBill bill) {
        when(repository.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(bill));
        return bill;
    }

    private EwayBillProvider.PartARequest lastPartA() {
        org.mockito.ArgumentCaptor<EwayBillProvider.PartARequest> sent =
                org.mockito.ArgumentCaptor.forClass(EwayBillProvider.PartARequest.class);
        verify(provider, org.mockito.Mockito.atLeastOnce()).generatePartA(sent.capture());
        return sent.getValue();
    }

    @Test
    @DisplayName("an edited pincode reaches the waiting bill, and a correction made on the bill stays")
    void shipmentEditReachesWaitingBill() {
        EwayBill bill = current(refused());
        bill.setConsignorName("Corrected Sender");

        service.refreshForShipment(SHIPMENT, contextTo("560001", "Receiver Co"), contextTo("560002", "Receiver Co"));

        assertThat(lastPartA().consigneePincode()).isEqualTo("560002");
        assertThat(lastPartA().consignorName()).isEqualTo("Corrected Sender");
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
        verify(itemRepository, never()).deleteAllByEwayBillIdAndCompanyId(any(), any());
    }

    @Test
    void editThatChangesNothingOnTheBillSendsNothing() {
        EwayBill bill = current(refused());

        service.refreshForShipment(SHIPMENT, validContext(), validContext());

        verify(provider, never()).generatePartA(any());
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
    }

    @Test
    void issuedBillIsNotTouchedByAnEdit() {
        EwayBill bill = current(issued("MH12AB1234", 1));

        service.refreshForShipment(SHIPMENT, contextTo("560001", "a"), contextTo("560002", "b"));
        service.noLongerRequired(SHIPMENT);

        assertThat(bill.getConsigneePincode()).isNull();
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
    }

    @Test
    @DisplayName("an edit is refused while a bill with the old data may be made")
    void editRefusedWhileOldDataMayBecomeABill() {
        EwayBill running = current(pending());
        running.setLastAttemptOutcome(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.IN_FLIGHT);
        running.setLastAttemptAt(Instant.now());
        assertThatThrownBy(() -> service.refreshForShipment(SHIPMENT, contextTo("560001", "a"),
                contextTo("560002", "a"))).isInstanceOf(BusinessRuleException.class).hasMessageContaining("running");
        assertThatThrownBy(() -> service.generatePartAForShipment(SHIPMENT, sampleData(), validContext()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("running");

        EwayBill unknown = current(unanswered());
        assertThatThrownBy(() -> service.refreshForShipment(SHIPMENT, contextTo("560001", "a"),
                contextTo("560002", "a"))).isInstanceOf(BusinessRuleException.class).hasMessageContaining("may exist");
        assertThatThrownBy(() -> service.noLongerRequired(SHIPMENT)).hasMessageContaining("may exist");
        assertThatThrownBy(() -> service.generatePartAForShipment(SHIPMENT, sampleData(), validContext()))
                .hasMessageContaining("may exist");
        assertThat(unknown.getLastAttemptOutcome()).isEqualTo(UNKNOWN);

        // A person who found the bill on the portal may still type its number.
        assertThat(service.generatePartAForShipment(SHIPMENT, typedData("331000123456"), validContext()).getStatus())
                .isEqualTo(EwayBillStatus.GENERATED);
    }

    @Test
    void billNoLongerRequiredIsCancelledHere() {
        EwayBill bill = current(refused());
        bill.setNextRetryAt(Instant.now());

        service.noLongerRequired(SHIPMENT);

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.CANCELLED);
        assertThat(bill.getNextRetryAt()).isNull();
    }

    @Test
    @DisplayName("preparing again never drops an issued number or a dispatched vehicle")
    void preparingAgainKeepsNumberAndVehicle() {
        EwayBill failedPartB = current(issued("MH12AB1234", 0));
        failedPartB.setStatus(EwayBillStatus.FAILED);
        service.generatePartAForShipment(SHIPMENT, sampleData(), validContext());
        service.upsertForShipment(SHIPMENT, sampleData());
        assertThat(failedPartB.getEwayBillNumber()).isEqualTo("123456789012");
        assertThat(failedPartB.getVehicleNumber()).isEqualTo("MH12AB1234");
        verify(provider, never()).generatePartA(any());

        EwayBill waiting = current(refused());
        waiting.setVehicleNumber("KA01CD5678");
        waiting.setPartBWanted(true);
        waiting.setDispatchBranchId(BRANCH);
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref"));
        service.generatePartAForShipment(SHIPMENT, sampleData(), validContext());
        assertThat(waiting.getVehicleNumber()).isEqualTo("KA01CD5678");
        assertThat(waiting.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
    }

    // ------------------------------------------------------------- cancelling when the answer is not known

    @Test
    void cancelRefusedWhilePartARuns() {
        EwayBill bill = pending();
        bill.setLastAttemptOutcome(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.IN_FLIGHT);
        bill.setLastAttemptAt(Instant.now());

        assertThatThrownBy(() -> service.cancel(bill.getId(), "x")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("running");
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.PART_A_PENDING);
    }

    @Test
    @DisplayName("cancelling an unanswered bill looks it up: found keeps it, not found cancels it")
    void cancelLooksUpAnUnansweredBill() {
        EwayBill made = unanswered();
        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.found("331000000001", null, null));
        assertThatThrownBy(() -> service.cancel(made.getId(), "x")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("331000000001");
        assertThat(made.getEwayBillNumber()).isEqualTo("331000000001");
        assertThat(made.getStatus()).isEqualTo(EwayBillStatus.PART_A_GENERATED);
        assertThat(made.raisedByAmbox()).isTrue();

        EwayBill notMade = unanswered();
        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.notFound());
        assertThat(service.cancel(notMade.getId(), "x").getStatus()).isEqualTo(EwayBillStatus.CANCELLED);
    }

    @Test
    void cancelOfAnUnansweredBillThatCannotBeLookedUpNeedsAPerson() {
        EwayBill bill = unanswered();
        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.unsupported());

        assertThatThrownBy(() -> service.cancel(bill.getId(), "x")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Check the E-Way Bill portal");
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastAttemptOutcome()).isEqualTo(UNKNOWN);

        assertThat(service.cancel(bill.getId(), null, "x", true).getStatus()).isEqualTo(EwayBillStatus.CANCELLED);
    }

    @Test
    @DisplayName("a cancel with no answer says so, and the next one reads the state first")
    void unansweredCancelIsNotARefusal() {
        EwayBill bill = issued("MH12AB1234", 1);
        when(provider.cancel(any())).thenReturn(EwayBillProvider.CancelResult.of(
                EwayBillProvider.FailureKind.UNKNOWN, "timed out", null));
        assertThatThrownBy(() -> service.cancel(bill.getId(), "DUPLICATE", null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("may have been cancelled");
        assertThat(bill.getLastAttemptOutcome()).isEqualTo(UNKNOWN);

        // Even when the 24 hours have passed since.
        bill.setPartAGeneratedAt(Instant.now().minus(java.time.Duration.ofHours(25)));
        when(provider.getStatus("123456789012")).thenReturn(new EwayBillProvider.StatusResult(true, "CNL", null));
        assertThat(service.cancel(bill.getId(), "DUPLICATE", null).getStatus()).isEqualTo(EwayBillStatus.CANCELLED);
        verify(provider, times(1)).cancel(any());
    }

    // ------------------------------------------------------------- a number that is already in use

    @Test
    void foundNumberOfAnotherShipmentIsNotTaken() {
        EwayBill bill = unanswered();
        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.found("331000000001", null, null));
        when(repository.findShipmentNumbersHolding("331000000001", bill.getId(), COMPANY))
                .thenReturn(List.of("AMB-7"));

        worker.recover(COMPANY, bill.getId());

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getEwayBillNumber()).isNull();
        assertThat(bill.getLastError()).contains("331000000001 already belongs to shipment AMB-7");
        assertThat(bill.getNextRetryAt()).isNull();
    }

    // ------------------------------------------------------------- a number made outside, entered afterwards

    @Test
    void enteredNumberSettlesTheBill() {
        EwayBill bill = refused();
        Instant until = Instant.now().plusSeconds(86400);

        EwayBill saved = service.enterNumber(bill.getId(), " 3310 0012 3456 ", until);

        assertThat(saved.getEwayBillNumber()).isEqualTo("331000123456");
        assertThat(saved.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(saved.getValidUntil()).isEqualTo(until);
        assertThat(saved.getLastError()).isNull();
        assertThat(saved.raisedByAmbox()).isFalse();
        assertThat(service.enterNumber(unanswered().getId(), "33100012345678", null).getStatus())
                .as("found on the portal after no answer").isEqualTo(EwayBillStatus.GENERATED);
        verify(provider, times(1)).generatePartA(any());
    }

    @Test
    void enteredNumberIsChecked() {
        EwayBill bill = refused();
        assertThatThrownBy(() -> service.enterNumber(bill.getId(), "12345", null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("12 or 14 digits");
        when(repository.findShipmentNumbersHolding("331000123456", bill.getId(), COMPANY))
                .thenReturn(List.of("AMB-7"));
        assertThatThrownBy(() -> service.enterNumber(bill.getId(), "331000123456", null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("AMB-7");
        assertThatThrownBy(() -> service.enterNumber(issued("MH12AB1234", 1).getId(), "331000123457", null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already has a number");
        EwayBill running = pending();
        running.setLastAttemptOutcome(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.IN_FLIGHT);
        running.setLastAttemptAt(Instant.now());
        assertThatThrownBy(() -> service.enterNumber(running.getId(), "331000123457", null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("running");
    }

    // ------------------------------------------------------------- Part-B failed on a valid bill

    private EwayBill failedPartB(java.time.Duration left) {
        EwayBill bill = endingIn(left);
        bill.setStatus(EwayBillStatus.FAILED);
        bill.setPartBWanted(true);
        bill.setLastError("vehicle not registered");
        return bill;
    }

    @Test
    void vehicleUpdatedOnPortalSettlesTheBill() {
        EwayBill bill = failedPartB(java.time.Duration.ofHours(20));

        service.vehicleUpdatedOnPortal(bill.getId());

        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.GENERATED);
        assertThat(bill.isPartBWanted()).isFalse();
        assertThat(bill.getLastError()).isNull();
        assertThat(bill.getPartBCount()).isEqualTo(2);
        verify(provider, never()).updatePartB(any());
        assertThatThrownBy(() -> service.vehicleUpdatedOnPortal(refused().getId()))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("a bill whose Part-B failed is still extended, and still expires")
    void failedPartBExtendsAndExpires() {
        EwayBill bill = failedPartB(java.time.Duration.ofHours(1));
        bill.setLastAttemptOutcome(UNKNOWN);
        Instant longer = Instant.now().plusSeconds(99999);
        when(provider.extend(any())).thenReturn(EwayBillProvider.ExtendResult.ok(longer));
        service.extend(bill.getId(), extension(100, "breakdown"));
        assertThat(bill.getValidUntil()).isEqualTo(longer);
        assertThat(bill.getStatus()).as("its vehicle still needs a person").isEqualTo(EwayBillStatus.FAILED);
        assertThat(bill.getLastAttemptOutcome()).as("Part-B is still unanswered").isEqualTo(UNKNOWN);

        EwayBill old = failedPartB(java.time.Duration.ofHours(-9));
        old.setPartBCount(0);
        worker.expire(COMPANY, old.getId());
        assertThat(old.getStatus()).isEqualTo(EwayBillStatus.EXPIRED);
        when(provider.getStatus(any())).thenReturn(new EwayBillProvider.StatusResult(true, "DIS", null));
        assertThat(worker.releaseExpired(COMPANY, old.getId(), false).isPartBWanted())
                .as("the vehicle never got on the old bill").isTrue();
    }

    // ------------------------------------------------------------- login refused while looking

    @Test
    void loginRefusedWhileLookingStopsTheAccount() {
        useAccount();
        EwayBill bill = unanswered();
        when(provider.findByDocument(any())).thenReturn(EwayBillProvider.LookupResult.failure(
                EwayBillProvider.FailureKind.ACCOUNT, "Invalid Password (102)"));
        worker.recover(COMPANY, bill.getId());
        verify(resolver, times(1)).block(any(), org.mockito.ArgumentMatchers.contains("Invalid Password"));
        assertThat(bill.getLastAttemptOutcome()).isEqualTo(UNKNOWN);

        EwayBill vehicle = dispatchedWith(issued("MH12AB1234", 1), EwayBillProvider.PartBResult.unknown("timed out"));
        when(provider.findVehicle(any(), any())).thenReturn(EwayBillProvider.VehicleLookupResult.failure(
                EwayBillProvider.FailureKind.ACCOUNT, "Invalid Password (102)"));
        worker.recover(COMPANY, vehicle.getId());
        verify(resolver, times(2)).block(any(), any());

        EwayBill expired = issued("MH12AB1234", 1);
        expired.setStatus(EwayBillStatus.EXPIRED);
        when(provider.getStatus(any())).thenReturn(EwayBillProvider.StatusResult.failure(
                EwayBillProvider.FailureKind.ACCOUNT, "Invalid Password (102)"));
        assertThatThrownBy(() -> service.retry(expired.getId())).isInstanceOf(BusinessRuleException.class);
        verify(resolver, times(3)).block(any(), any());
    }

    // ------------------------------------------------------------- what to check on the portal

    @Test
    @DisplayName("each unanswered case says what to look for on the portal, and a person's look counts")
    void portalQuestionsDiffer() {
        assertThatThrownBy(() -> service.retry(unanswered().getId())).hasMessageContaining("whether that bill exists");

        EwayBill vehicle = dispatchedWith(issued("MH12AB1234", 1), EwayBillProvider.PartBResult.unknown("timed out"));
        assertThatThrownBy(() -> service.retry(vehicle.getId())).hasMessageContaining("whether the vehicle is on the bill");

        EwayBill expired = issued("MH12AB1234", 1);
        expired.setStatus(EwayBillStatus.EXPIRED);
        when(provider.getStatus(any())).thenReturn(EwayBillProvider.StatusResult.notFound());
        assertThatThrownBy(() -> service.retry(expired.getId())).hasMessageContaining("still stands could not be read");
        when(provider.generatePartA(any())).thenReturn(EwayBillProvider.PartAResult.success("123456789099", null,
                null, "GSP", null));
        when(provider.updatePartB(any())).thenReturn(EwayBillProvider.PartBResult.success("ref"));
        service.retry(expired.getId(), true);
        assertThat(expired.getEwayBillNumber()).isEqualTo("123456789099");

        EwayBill standing = issued("MH12AB1234", 1);
        standing.setStatus(EwayBillStatus.EXPIRED);
        when(provider.getStatus(any())).thenReturn(new EwayBillProvider.StatusResult(true, "ACT", null));
        assertThatThrownBy(() -> service.retry(standing.getId(), true)).hasMessageContaining("still stands in the");
    }

    private EwayBillDataCommand sampleData() {
        return new EwayBillDataCommand(null, "INV-001", LocalDate.now(), new BigDecimal("60000"),
                "INVOICE", null, null, null, null, null, null, null, null, null, "27AAPFU0939F1ZV", "29AAGCB7383J1Z4");
    }

    /** With everything a GSP account needs. */
    private ShipmentEwayBillContext validContext() {
        return new ShipmentEwayBillContext("Sender Co", "123 Sender St", "411001",
                "Receiver Co", "456 Receiver St", "560001", "Electronics",
                new EwayBillService.PartyGst("27AAPFU0939F1ZV", "Sender Co", "Pune", "27"),
                new EwayBillService.PartyGst("29AAGCB7383J1Z4", "Receiver Co", "Bengaluru", "29"), null,
                List.of(new EwayBillService.GoodsLine("Laptop", "84713010", BigDecimal.ONE, "NOS",
                        new BigDecimal("50000"), null, null, new BigDecimal("18"), null)));
    }

    private ShipmentEwayBillContext sampleContext() {
        return new ShipmentEwayBillContext("Sender Co", "123 Sender St", "411001",
                "Receiver Co", "456 Receiver St", "560001", "Electronics");
    }
}
