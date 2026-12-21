package com.courier.modules.ewaybill.application;

import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.ewaybill.application.command.CreateEwayBillCommand;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.ewaybill.application.command.UpdateEwayBillCommand;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillDocumentType;
import com.courier.modules.ewaybill.domain.EwayBillItem;
import com.courier.modules.ewaybill.domain.EwayBillItemRepository;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillStatus;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * E-Way Bill Management use cases. See {@link EwayBillService} for the module's own
 * business rules and which entry point does what.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EwayBillServiceImpl implements EwayBillService {

    private static final String ENTITY = "EwayBill";
    private static final String WRITERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.OPERATOR + "')";
    private static final String READERS = "isAuthenticated()";
    /** Whoever may edit a shipment keeps its waiting bill in step with it. */
    private static final String SHIPMENT_EDITORS = WRITERS + " or @ticks.can('shipment-search', 'UPDATE')";

    private static final Set<String> DOCUMENT_EXTENSIONS = Set.of("pdf", "jpg", "jpeg", "png");
    /** A pending call older than this with no live attempt can be retried by hand. */
    private static final java.time.Duration STUCK_AFTER = java.time.Duration.ofMinutes(5);
    private static final Set<EwayBillStatus> PART_A_DONE = Set.of(
            EwayBillStatus.PART_A_GENERATED, EwayBillStatus.PART_B_PENDING, EwayBillStatus.GENERATED);

    private final EwayBillRepository repository;
    private final EwayBillItemRepository itemRepository;
    private final com.courier.modules.ewaybill.domain.EwayBillEventRepository eventRepository;
    private final com.courier.modules.ewaybill.application.gsp.EwayBillCallScheduler callScheduler;
    private final com.courier.modules.ewaybill.application.gsp.EwayBillGspWorker worker;
    private final com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver providerResolver;
    private final CompanySettingsService companySettingsService;
    private final FileStoragePort fileStoragePort;
    private final AuditService auditService;
    private final EwayBillAutomationGate automationGate;
    private final EwayBillPreflight preflight;

    // ------------------------------------------------------------- threshold / gate

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public BigDecimal mandatoryThreshold() {
        return companySettingsService.get().getEwayBillMandatoryValue();
    }

    @Override
    public boolean isRequired(BigDecimal invoiceValue) {
        return invoiceValue != null && invoiceValue.compareTo(mandatoryThreshold()) > 0;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public void requireBookingData(BigDecimal invoiceValue, EwayBillDataCommand ewayBill) {
        if (!isRequired(invoiceValue)) {
            return;
        }
        if (ewayBill == null || isBlank(ewayBill.invoiceNumber()) || ewayBill.invoiceDate() == null) {
            throw new BusinessRuleException(mandatoryMessage());
        }
    }

    /** Exact wording the brief specifies, with the company's own threshold interpolated —
     *  e.g. the default (49000.00) renders as "exceeds ₹49,000." */
    private String mandatoryMessage() {
        NumberFormat format = NumberFormat.getIntegerInstance(Locale.US);
        return "E-Way Bill is mandatory because invoice value exceeds ₹"
                + format.format(mandatoryThreshold()) + ".";
    }

    // ------------------------------------------------------------- Part-A (booking)

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_CREATE')")
    public EwayBill generatePartAForShipment(UUID shipmentId, EwayBillDataCommand data, ShipmentEwayBillContext ctx) {
        if (data == null) {
            return null;
        }
        UUID companyId = requireCompany();
        String invoiceNumber = blankToNull(data.invoiceNumber());

        // Idempotent by (shipment, invoice number): a retried booking call (e.g. a
        // client retry after a network blip) must never raise a second E-Way Bill for
        // the same invoice. Deliberately not "newest row regardless of invoice number"
        // — an edit that changes the invoice number is a new E-Way Bill, not an amend.
        EwayBill bill = repository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(b -> b.getStatus() != EwayBillStatus.CANCELLED)
                .filter(b -> Objects.equals(b.getInvoiceNumber(), invoiceNumber))
                .findFirst().orElse(null);

        if (bill != null && (PART_A_DONE.contains(bill.getStatus()) || keepsIssued(bill, data))) {
            log.info("E-Way Bill Part-A already generated for shipment {} invoice {} in company {} — skipping",
                    shipmentId, invoiceNumber, companyId);
            return bill;
        }
        boolean newBill = bill == null;
        if (newBill) {
            bill = EwayBill.builder().shipmentId(shipmentId).status(EwayBillStatus.PART_A_PENDING).build();
        }

        if (!newBill && isBlank(data.ewayBillNumber())) {
            worker.requireAnswered(bill);
        }
        String previousNumber = bill.getEwayBillNumber();
        applyData(bill, data);
        applyContext(bill, ctx);
        bill.applyInvariants();
        settleStatus(bill, previousNumber);
        if (bill.partAGenerated()) {
            // The desk typed the number of a bill already raised on the portal. Calling the
            // provider would raise a second one and replace the typed number.
            EwayBill typed = repository.save(bill);
            replaceLines(typed, companyId, ctx);
            log.info("E-Way Bill {} typed at booking for shipment {} in company {} -> {}", typed.getId(),
                    shipmentId, companyId, typed.getStatus());
            auditService.record(AuditAction.EWAY_BILL_CREATED, ENTITY, typed.getId(),
                    Map.of("shipmentId", shipmentId.toString(), "status", typed.getStatus().name()));
            return typed;
        }
        return prepare(bill, companyId, ctx, ctx == null ? 1 : ctx.invoiceCount(), newBill);
    }

    /**
     * Checks the bill and schedules its Part-A after commit.
     *
     * @param ctx holds the goods lines to store; null leaves the stored ones
     */
    private EwayBill prepare(EwayBill bill, UUID companyId, ShipmentEwayBillContext ctx, int invoiceCount,
                             boolean newBill) {
        UUID shipmentId = bill.getShipmentId();
        Optional<String> refusal = automationGate.refusal(companyId, bill, linesFor(bill, companyId, ctx),
                invoiceCount);
        if (refusal.isPresent() && newBill) {
            // Rolls the booking back: the desk either corrects it or types the number.
            throw new BusinessRuleException(refusal.get());
        }
        // A fresh preparation is a fresh start.
        bill.setLastAttemptOutcome(null);
        bill.setLastError(null);
        bill.clearRetry();
        if (refusal.isEmpty()) {
            // Should the server stop before the call, the recovery job picks it up.
            bill.setNextRetryAt(Instant.now().plus(
                    com.courier.modules.ewaybill.application.gsp.EwayBillGspWorker.RECOVER_AFTER));
        }
        // The bill row must exist before its lines (fk_eway_bill_items_bill).
        EwayBill saved = repository.save(bill);
        if (ctx != null && !ctx.lines().isEmpty()) {
            replaceLines(saved, companyId, ctx);
        }
        if (refusal.isPresent()) {
            // The shipment already had an unsent bill. Its edit stands; the bill waits for a person.
            saved.setLastError(refusal.get());
            applyStatus(saved, EwayBillStatus.FAILED);
            return repository.save(saved);
        }
        // The provider is called once this booking commits, off the request thread
        // (EwayBillCallScheduler): a GSP outage or a slow answer never touches the booking.
        callScheduler.partA(companyId, saved.getId());
        log.info("E-Way Bill {} Part-A prepared for shipment {} in company {}; call scheduled after commit",
                saved.getId(), shipmentId, companyId);
        return saved;
    }

    // ------------------------------------------------------------- Part-B (dispatch)

    @Override
    // Whoever may dispatch may complete the bills of what they dispatch.
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE') or hasAuthority('MANIFEST_DISPATCH')")
    public void triggerPartBForShipments(Collection<UUID> shipmentIds, DispatchDetails details) {
        if (shipmentIds == null || shipmentIds.isEmpty()) {
            return;
        }
        callScheduler.dispatched(requireCompany(), shipmentIds, details);
    }

    // ------------------------------------------------------------- manual attach

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_CREATE') or hasAuthority('EWAY_BILL_UPDATE')")
    public EwayBill upsertForShipment(UUID shipmentId, EwayBillDataCommand data) {
        if (data == null) {
            return null;
        }
        UUID companyId = requireCompany();
        EwayBill bill = repository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(b -> b.getStatus() != EwayBillStatus.CANCELLED)
                .findFirst().orElse(null);
        if (bill == null) {
            bill = EwayBill.builder().shipmentId(shipmentId).status(EwayBillStatus.PART_A_PENDING).build();
        } else if (keepsIssued(bill, data)) {
            return bill;
        } else if (isBlank(data.ewayBillNumber())) {
            worker.requireAnswered(bill);
        }
        String previousNumber = bill.getEwayBillNumber();
        applyData(bill, data);
        bill.applyInvariants();
        settleStatus(bill, previousNumber);

        EwayBill saved = repository.save(bill);
        log.info("E-Way Bill {} ({}) for shipment {} in company {} -> {}", saved.getEwayBillNumber(),
                saved.getId(), shipmentId, companyId, saved.getStatus());
        auditService.record(AuditAction.EWAY_BILL_CREATED, ENTITY, saved.getId(),
                Map.of("shipmentId", shipmentId.toString(), "status", saved.getStatus().name()));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(SHIPMENT_EDITORS)
    public void refreshForShipment(UUID shipmentId, ShipmentEwayBillContext before, ShipmentEwayBillContext after) {
        UUID companyId = requireCompany();
        EwayBill bill = waitingBill(shipmentId, companyId);
        if (bill == null) {
            return;
        }
        // Only what the edit changed: a correction made on the bill itself stays.
        boolean from = !before.sameConsignor(after);
        boolean to = !before.sameConsignee(after);
        boolean goods = !before.sameGoods(after);
        if (!from && !to && !goods && before.invoiceCount() == after.invoiceCount()) {
            return;
        }
        worker.requireAnswered(bill);
        if (!Objects.equals(before.consignorPincode(), after.consignorPincode())
                || !Objects.equals(before.consigneePincode(), after.consigneePincode())) {
            bill.setDistance(null);
        }
        if (from) {
            bill.setConsignorName(after.consignorName());
            bill.setConsignorAddress(after.consignorAddress());
            bill.setConsignorPincode(after.consignorPincode());
            bill.setConsignorGstin(null);
            applyParty(after.consignorGst(), true, bill);
        }
        if (to) {
            bill.setConsigneeName(after.consigneeName());
            bill.setConsigneeAddress(after.consigneeAddress());
            bill.setConsigneePincode(after.consigneePincode());
            bill.setConsigneeGstin(null);
            applyParty(after.consigneeGst(), false, bill);
        }
        if (goods) {
            bill.setProductDescription(after.productDescription());
            applyTotals(bill, after.lines());
        }
        bill.applyInvariants();
        applyStatus(bill, EwayBillStatus.PART_A_PENDING);
        prepare(bill, companyId, goods ? after : null, after.invoiceCount(), false);
    }

    @Override
    @Transactional
    @PreAuthorize(SHIPMENT_EDITORS)
    public void noLongerRequired(UUID shipmentId) {
        EwayBill bill = waitingBill(shipmentId, requireCompany());
        if (bill == null) {
            return;
        }
        worker.requireAnswered(bill);
        bill.transitionTo(EwayBillStatus.CANCELLED);
        bill.clearRetry();
        bill.setRemarks("Not needed any more: the shipment's value was lowered.");
        repository.save(bill);
        auditService.record(AuditAction.EWAY_BILL_CANCELLED, ENTITY, bill.getId(),
                Map.of("reason", "value lowered"));
    }

    /** The shipment's current bill when it has no number yet, else null. */
    private EwayBill waitingBill(UUID shipmentId, UUID companyId) {
        return repository.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(b -> b.getStatus() != EwayBillStatus.CANCELLED)
                .findFirst().filter(b -> !b.partAGenerated()).orElse(null);
    }

    /** The bill has a number and the data brings no other one: nothing on it may be replaced. */
    private static boolean keepsIssued(EwayBill bill, EwayBillDataCommand data) {
        return bill.partAGenerated()
                && (isBlank(data.ewayBillNumber()) || withoutSpaces(data.ewayBillNumber()).equals(bill.getEwayBillNumber()));
    }

    @Override
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE')")
    public EwayBill enterNumber(UUID id, String ewayBillNumber, Instant validUntil) {
        UUID companyId = requireCompany();
        EwayBill saved;
        try {
            saved = worker.enterNumber(companyId, id, ewayBillNumber, validUntil);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessRuleException("This E-Way Bill number is already used by another shipment.");
        }
        log.info("E-Way Bill {} entered by hand for bill {} in company {} by {}", saved.getEwayBillNumber(), id,
                companyId, currentActor());
        return saved;
    }

    @Override
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE')")
    public EwayBill vehicleUpdatedOnPortal(UUID id) {
        UUID companyId = requireCompany();
        EwayBill saved = worker.vehicleUpdatedOnPortal(companyId, id);
        log.info("Vehicle of E-Way Bill {} marked as updated on the portal in company {} by {}",
                saved.getEwayBillNumber(), companyId, currentActor());
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Optional<EwayBillSnapshot> findLatestForShipment(UUID shipmentId) {
        return currentFor(shipmentId, requireCompany()).map(this::toSnapshot);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, EwayBillSnapshot> findLatestForShipments(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        UUID companyId = requireCompany();
        return repository.findAllByShipmentIdInWithinCompany(shipmentIds, companyId).stream()
                .collect(Collectors.groupingBy(EwayBill::getShipmentId))
                .entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey,
                        e -> toSnapshot(e.getValue().stream().filter(b -> b.getStatus() != EwayBillStatus.CANCELLED)
                                .findFirst().orElse(e.getValue().get(0)))));
    }

    /** Newest non-cancelled row, or simply the newest if every row for this shipment has
     *  been cancelled — see the class doc on why more than one row may exist. */
    private Optional<EwayBill> currentFor(UUID shipmentId, UUID companyId) {
        List<EwayBill> all = repository.findAllByShipmentIdWithinCompany(shipmentId, companyId);
        return all.stream().filter(b -> b.getStatus() != EwayBillStatus.CANCELLED).findFirst()
                .or(() -> all.stream().findFirst());
    }

    private EwayBillSnapshot toSnapshot(EwayBill b) {
        return new EwayBillSnapshot(b.getId(),
                b.isTestBill() && b.partAGenerated() ? "TEST " + b.getEwayBillNumber() : b.getEwayBillNumber(), b.getStatus().name(), b.getInvoiceNumber(),
                b.getInvoiceValue(), b.getValidFrom(), b.getValidUntil(), b.getDocumentUrl(), b.getLastError(),
                b.isTestBill(),
                b.getLastAttemptOutcome() == null ? null : b.getLastAttemptOutcome().name());
    }

    // ------------------------------------------------------------- standalone lifecycle

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_CREATE')")
    public EwayBill create(CreateEwayBillCommand command) {
        UUID companyId = requireCompany();
        EwayBill bill = EwayBill.builder().shipmentId(command.shipmentId())
                .status(EwayBillStatus.PART_A_PENDING).build();
        applyData(bill, command.data());
        bill.applyInvariants();
        settleStatus(bill, null);
        EwayBill saved;
        try {
            saved = repository.save(bill);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED,
                    "No such shipment, or its E-Way Bill number is already used by this company.");
        }
        log.info("E-Way Bill {} ({}) created for shipment {} in company {} by {}",
                saved.getEwayBillNumber(), saved.getId(), command.shipmentId(), companyId, currentActor());
        auditService.record(AuditAction.EWAY_BILL_CREATED, ENTITY, saved.getId(),
                Map.of("shipmentId", command.shipmentId().toString()));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE')")
    public EwayBill update(UUID id, UpdateEwayBillCommand command) {
        UUID companyId = requireCompany();
        EwayBill bill = loadOrThrow(id, companyId);
        if (bill.getStatus() == EwayBillStatus.CANCELLED) {
            throw new BusinessRuleException("E-Way Bill %s is cancelled and cannot be edited."
                    .formatted(id));
        }
        requireCurrentVersion(bill, command.expectedVersion());
        applyData(bill, command.data());
        bill.applyInvariants();
        EwayBill saved = repository.save(bill);
        log.info("E-Way Bill {} ({}) updated in company {} by {}", saved.getEwayBillNumber(),
                saved.getId(), companyId, currentActor());
        auditService.record(AuditAction.EWAY_BILL_UPDATED, ENTITY, saved.getId(), Map.of());
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public EwayBill getById(UUID id) {
        return loadOrThrow(id, requireCompany());
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Page<EwayBill> search(UUID shipmentId, EwayBillStatus status, Pageable pageable) {
        return repository.search(requireCompany(), shipmentId, status, pageable);
    }

    @Override
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE')")
    public EwayBill retry(UUID id, boolean checkedOnPortal) {
        UUID companyId = requireCompany();
        EwayBill bill = loadOrThrow(id, companyId);
        if (bill.getStatus() != EwayBillStatus.FAILED && bill.getStatus() != EwayBillStatus.EXPIRED
                && !stuckPending(bill)) {
            throw new BusinessRuleException(
                    "E-Way Bill %s is not FAILED/EXPIRED or stuck pending, so there is nothing to retry.".formatted(id));
        }

        if (bill.getStatus() == EwayBillStatus.EXPIRED && !providerResolver.hasNoProvider(companyId)) {
            // The government system refuses a second bill for a document whose first one still stands.
            bill = worker.releaseExpired(companyId, id, checkedOnPortal);
        }
        boolean retryPartB = bill.partAGenerated() && bill.getStatus() != EwayBillStatus.EXPIRED;
        if (bill.getStatus() == EwayBillStatus.FAILED || bill.getStatus() == EwayBillStatus.EXPIRED) {
            applyStatus(bill, retryPartB ? EwayBillStatus.PART_B_PENDING : EwayBillStatus.PART_A_PENDING);
            repository.saveAndFlush(bill);
        }
        // Retry is a person waiting for the answer, so the call runs now (in its own
        // transactions, see EwayBillGspWorker), not after commit.
        EwayBill saved = retryPartB ? worker.partB(companyId, id, checkedOnPortal)
                : worker.partA(companyId, id, checkedOnPortal);

        log.info("E-Way Bill {} ({}) retried -> {} in company {} by {}", saved.getEwayBillNumber(),
                saved.getId(), saved.getStatus(), companyId, currentActor());
        auditService.record(AuditAction.EWAY_BILL_RETRIED, ENTITY, saved.getId(),
                Map.of("status", saved.getStatus().name()));
        if (saved.getStatus() == EwayBillStatus.FAILED) {
            throw new BusinessRuleException("E-Way Bill " + (saved.partAGenerated() ? "Part-B" : "Part-A") + " retry failed: "
                    + (saved.getLastError() == null ? "no response from the provider" : saved.getLastError()));
        }
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public EwayBillDetail detail(UUID id) {
        UUID companyId = requireCompany();
        EwayBill bill = loadOrThrow(id, companyId);
        List<EwayBillItem> lines = itemRepository.findAllByEwayBillIdWithinCompany(id, companyId);
        return new EwayBillDetail(bill, lines, preflight.check(bill, lines,
                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))));
    }

    @Override
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE')")
    public EwayBill correct(UUID id, com.courier.modules.ewaybill.application.command.CorrectEwayBillCommand command) {
        UUID companyId = requireCompany();
        worker.correct(companyId, id, bill -> {
            requireCurrentVersion(bill, command.expectedVersion());
            bill.setDocumentType(parseDocumentType(command.documentType()));
            bill.setDocumentNumber(command.documentNumber());
            bill.setDocumentDate(command.documentDate());
            bill.setInvoiceValue(command.invoiceValue());
            bill.setDistance(command.distance());
            var from = command.consignor();
            bill.setConsignorGstin(from.gstin());
            bill.setConsignorName(from.name());
            bill.setConsignorTradeName(null);
            bill.setConsignorAddress(from.address());
            bill.setConsignorPlace(from.place());
            bill.setConsignorPincode(blankToNull(from.pincode()));
            bill.setConsignorStateCode(stateCodeFor(from.gstin(), blankToNull(from.stateCode())));
            var to = command.consignee();
            bill.setConsigneeGstin(to.gstin());
            bill.setConsigneeName(to.name());
            bill.setConsigneeTradeName(null);
            bill.setConsigneeAddress(to.address());
            bill.setConsigneePlace(to.place());
            bill.setConsigneePincode(blankToNull(to.pincode()));
            bill.setConsigneeStateCode(stateCodeFor(to.gstin(), blankToNull(to.stateCode())));
            applyTotals(bill, command.lines());
        }, toItems(id, command.lines()));
        EwayBill saved = worker.partA(companyId, id);
        log.info("E-Way Bill {} corrected and sent -> {} in company {} by {}", id, saved.getStatus(), companyId,
                currentActor());
        return saved;
    }

    @Override
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE')")
    public EwayBill extend(UUID id, ExtendCommand command) {
        UUID companyId = requireCompany();
        EwayBill bill = loadOrThrow(id, companyId);
        if (bill.getStatus() != EwayBillStatus.GENERATED
                && !(bill.getStatus() == EwayBillStatus.FAILED && bill.partAGenerated())) {
            throw new BusinessRuleException("Only an E-Way Bill with its vehicle on it can be extended.");
        }
        if (providerResolver.hasNoProvider(companyId)) {
            throw new BusinessRuleException("No GSP account is enabled. Extend this E-Way Bill on the portal.");
        }
        if (!EwayBill.isNumber(bill.getEwayBillNumber())) {
            throw new BusinessRuleException(EwayBill.wrongNumber(bill.getEwayBillNumber()));
        }
        if (command.reason() == null || isBlank(command.remarks())) {
            throw new BusinessRuleException("Pick the reason and explain it in the remarks.");
        }
        if (isBlank(command.place()) || isBlank(command.pincode())) {
            throw new BusinessRuleException("Say where the goods are now: place and pincode.");
        }
        if (command.remainingKm() < 1) {
            throw new BusinessRuleException("Enter the remaining distance in km.");
        }
        if (bill.getDistance() != null && bill.getDistance() > 0 && command.remainingKm() > bill.getDistance()) {
            throw new BusinessRuleException("Remaining distance cannot be more than the bill's "
                    + bill.getDistance() + " km.");
        }
        Instant ends = bill.getValidUntil();
        java.time.Duration window = com.courier.modules.ewaybill.application.gsp.EwayBillGspWorker.EXTENSION_WINDOW;
        Instant now = Instant.now();
        if (ends == null || now.isBefore(ends.minus(window)) || now.isAfter(ends.plus(window))) {
            throw new BusinessRuleException("An E-Way Bill can be extended only from 8 hours before to 8 hours after "
                    + "its validity ends" + (ends == null ? ", and this one's validity is not known." : " ("
                    + java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)
                            .withZone(java.time.ZoneId.of("Asia/Kolkata")).format(ends) + ")."));
        }
        EwayBill saved = worker.extend(companyId, id, command);
        log.info("E-Way Bill {} ({}) extended to {} in company {} by {}", saved.getEwayBillNumber(), id,
                saved.getValidUntil(), companyId, currentActor());
        return saved;
    }

    /** A pending call that never ran (the server stopped first) or whose claim went stale. */
    private static boolean stuckPending(EwayBill bill) {
        if (bill.getStatus() != EwayBillStatus.PART_A_PENDING && bill.getStatus() != EwayBillStatus.PART_B_PENDING) {
            return false;
        }
        Instant since = bill.getLastAttemptAt() != null ? bill.getLastAttemptAt() : bill.getUpdatedAt();
        return since == null || since.isBefore(Instant.now().minus(STUCK_AFTER));
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE')")
    public String upload(UUID id, UploadCommand command) {
        UUID companyId = requireCompany();
        EwayBill bill = loadOrThrow(id, companyId);
        if (bill.getStatus() == EwayBillStatus.CANCELLED) {
            throw new BusinessRuleException("E-Way Bill %s is cancelled and cannot take a new document."
                    .formatted(id));
        }
        String extension = extensionOf(command.filename());
        if (!DOCUMENT_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only PDF, JPG or PNG are accepted for an E-Way Bill document.");
        }

        String key = "%s/%s/eway-bill-%s.%s".formatted(companyId, bill.getShipmentId(),
                UUID.randomUUID(), extension);
        FileStoragePort.StoredFile stored = fileStoragePort.upload(new FileStoragePort.UploadRequest(
                command.content(), key, command.contentType(), "eway-bill"));
        bill.setDocumentUrl(stored.url());
        repository.save(bill);

        auditService.record(AuditAction.EWAY_BILL_UPLOADED, ENTITY, bill.getId(),
                Map.of("shipmentId", bill.getShipmentId().toString()));
        return stored.url();
    }

    @Override
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE')")
    public EwayBill cancel(UUID id, String reasonCode, String remarks, boolean checkedOnPortal) {
        UUID companyId = requireCompany();
        EwayBill bill = loadOrThrow(id, companyId);
        if (bill.getStatus() == EwayBillStatus.CANCELLED) {
            throw new BusinessRuleException("E-Way Bill %s is already cancelled.".formatted(id));
        }
        com.courier.modules.ewaybill.domain.EwayBillCancelReason reason = isBlank(reasonCode) ? null
                : parseEnum(com.courier.modules.ewaybill.domain.EwayBillCancelReason.class, reasonCode,
                "cancel reason", null);
        if (bill.partAGenerated() && reason == null) {
            throw new BusinessRuleException("Pick why this E-Way Bill is cancelled: DUPLICATE, ORDER_CANCELLED, "
                    + "DATA_ENTRY_MISTAKE or OTHERS.");
        }
        if (reason == com.courier.modules.ewaybill.domain.EwayBillCancelReason.OTHERS && isBlank(remarks)) {
            throw new BusinessRuleException("Say why in the remarks when the cancel reason is OTHERS.");
        }
        EwayBill saved = worker.cancel(companyId, id, reason, remarks, checkedOnPortal);
        log.info("E-Way Bill {} ({}) cancelled ({}) in company {} by {}", saved.getEwayBillNumber(),
                saved.getId(), reason, companyId, currentActor());
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(WRITERS + " or hasAuthority('EWAY_BILL_UPDATE')")
    public List<com.courier.modules.ewaybill.domain.EwayBillEvent> events(UUID id) {
        UUID companyId = requireCompany();
        loadOrThrow(id, companyId);
        return eventRepository.findAllByEwayBillIdWithinCompany(id, companyId);
    }

    // ------------------------------------------------------------------------ helpers

    private static String withoutSpaces(String number) {
        return number.replaceAll("\\s", "");
    }

    /** The number as typed, checked here so that the desk is told what is wrong with it. */
    private String typedNumber(EwayBill bill, String typed) {
        if (isBlank(typed)) {
            return null;
        }
        String number = withoutSpaces(typed);
        if (number.equals(bill.getEwayBillNumber())) {
            return number;
        }
        if (!EwayBill.isNumber(number)) {
            throw new BusinessRuleException("An E-Way Bill number is 12 or 14 digits.");
        }
        UUID self = bill.getId() == null ? new UUID(0, 0) : bill.getId();
        repository.findShipmentNumbersHolding(number, self, requireCompany()).stream().findFirst().ifPresent(other -> {
            throw new BusinessRuleException("E-Way Bill " + number + " already belongs to shipment " + other + ".");
        });
        return number;
    }

    private void applyData(EwayBill bill, EwayBillDataCommand data) {
        // ewayBillNumber/transporterId/vehicleNumber/distance/validFrom/validUntil are
        // only meaningful when a person typed them in. A bill the provider generates gets
        // its number and validity from the provider's answer instead.
        bill.setEwayBillNumber(typedNumber(bill, data.ewayBillNumber()));
        bill.setInvoiceNumber(data.invoiceNumber());
        bill.setInvoiceDate(data.invoiceDate());
        bill.setInvoiceValue(data.invoiceValue());
        bill.setDocumentType(parseDocumentType(data.documentType()));
        bill.setDocumentNumber(data.documentNumber());
        bill.setDocumentDate(data.documentDate());
        bill.setTransporterId(data.transporterId());
        if (!bill.isPartBWanted() || !isBlank(data.vehicleNumber())) {
            bill.setVehicleNumber(data.vehicleNumber()); // a dispatched vehicle not yet sent stays
        }
        bill.setDistance(data.distance());
        bill.setValidFrom(data.validFrom());
        bill.setValidUntil(data.validUntil());
        bill.setConsignorGstin(data.consignorGstin());
        bill.setConsigneeGstin(data.consigneeGstin());
        bill.setSupplyType(parseEnum(com.courier.shared.gst.SupplyType.class, data.supplyType(), "supply type",
                com.courier.shared.gst.SupplyType.OUTWARD));
        bill.setSubSupplyType(parseEnum(com.courier.shared.gst.SubSupplyType.class, data.subSupplyType(),
                "sub-supply type", com.courier.shared.gst.SubSupplyType.SUPPLY));
        bill.setTransactionType(parseEnum(com.courier.shared.gst.TransactionType.class, data.transactionType(),
                "transaction type", com.courier.shared.gst.TransactionType.REGULAR));
        if (data.documentUrl() != null && !data.documentUrl().isBlank()) {
            bill.setDocumentUrl(data.documentUrl().trim());
        }
        if (data.remarks() != null) {
            bill.setRemarks(data.remarks());
        }
    }

    private void applyContext(EwayBill bill, ShipmentEwayBillContext ctx) {
        if (ctx == null) {
            return;
        }
        bill.setConsignorName(ctx.consignorName());
        bill.setConsignorAddress(ctx.consignorAddress());
        bill.setConsignorPincode(ctx.consignorPincode());
        bill.setConsigneeName(ctx.consigneeName());
        bill.setConsigneeAddress(ctx.consigneeAddress());
        bill.setConsigneePincode(ctx.consigneePincode());
        bill.setProductDescription(ctx.productDescription());
        if (ctx.invoiceId() != null) {
            bill.setInvoiceId(ctx.invoiceId());
        }
        applyParty(ctx.consignorGst(), true, bill);
        applyParty(ctx.consigneeGst(), false, bill);
        applyTotals(bill, ctx.lines());
    }

    /** The shipment's party GST data fills the bill; a GSTIN typed into the booking's own
     *  E-Way Bill block (already on the row from {@link #applyData}) wins over it. */
    private static void applyParty(EwayBillService.PartyGst party, boolean consignor, EwayBill bill) {
        if (party == null) {
            return;
        }
        if (consignor) {
            if (isBlank(bill.getConsignorGstin())) bill.setConsignorGstin(party.gstin());
            bill.setConsignorTradeName(party.tradeName());
            bill.setConsignorPlace(party.place());
            bill.setConsignorStateCode(stateCodeFor(bill.getConsignorGstin(), party.stateCode()));
        } else {
            if (isBlank(bill.getConsigneeGstin())) bill.setConsigneeGstin(party.gstin());
            bill.setConsigneeTradeName(party.tradeName());
            bill.setConsigneePlace(party.place());
            bill.setConsigneeStateCode(stateCodeFor(bill.getConsigneeGstin(), party.stateCode()));
        }
    }

    /** A registered party's state is the one its GSTIN names; otherwise the shipment's own. */
    private static String stateCodeFor(String gstin, String fallback) {
        return com.courier.shared.gst.Gstin.stateCode(com.courier.shared.gst.Gstin.normalize(gstin))
                .orElse(fallback);
    }

    /** Taxable value and each tax amount, summed over the goods lines (rate x taxable value / 100,
     *  rounded to paise). Left null when no line carries a taxable value. */
    private static void applyTotals(EwayBill bill, List<EwayBillService.GoodsLine> lines) {
        if (lines == null || lines.stream().noneMatch(l -> l.taxableValue() != null)) {
            return;
        }
        BigDecimal taxable = BigDecimal.ZERO, cgst = BigDecimal.ZERO, sgst = BigDecimal.ZERO,
                igst = BigDecimal.ZERO, cess = BigDecimal.ZERO;
        for (EwayBillService.GoodsLine l : lines) {
            BigDecimal value = l.taxableValue() == null ? BigDecimal.ZERO : l.taxableValue();
            taxable = taxable.add(value);
            cgst = cgst.add(tax(value, l.cgstRate()));
            sgst = sgst.add(tax(value, l.sgstRate()));
            igst = igst.add(tax(value, l.igstRate()));
            cess = cess.add(tax(value, l.cessRate()));
        }
        bill.setTaxableValue(taxable);
        bill.setCgstAmount(cgst);
        bill.setSgstAmount(sgst);
        bill.setIgstAmount(igst);
        bill.setCessAmount(cess);
    }

    private static BigDecimal tax(BigDecimal value, BigDecimal ratePercent) {
        if (ratePercent == null || ratePercent.signum() == 0) {
            return BigDecimal.ZERO;
        }
        return value.multiply(ratePercent).divide(BigDecimal.valueOf(100), 2, java.math.RoundingMode.HALF_UP);
    }

    /** Snapshots the goods lines onto the bill, replacing any earlier snapshot. Only called
     *  while the bill is still being prepared (Part-A not yet issued), so an issued bill's
     *  lines are never rewritten. */
    private void replaceLines(EwayBill bill, UUID companyId, ShipmentEwayBillContext ctx) {
        if (ctx == null || ctx.lines().isEmpty()) {
            return;
        }
        itemRepository.deleteAllByEwayBillIdAndCompanyId(bill.getId(), companyId);
        toItems(bill.getId(), ctx.lines()).forEach(itemRepository::save);
    }

    /** The goods lines this preparation will leave on the bill. */
    private List<EwayBillItem> linesFor(EwayBill bill, UUID companyId, ShipmentEwayBillContext ctx) {
        if (ctx != null && !ctx.lines().isEmpty()) {
            return toItems(bill.getId(), ctx.lines());
        }
        return bill.getId() == null ? List.of()
                : itemRepository.findAllByEwayBillIdWithinCompany(bill.getId(), companyId);
    }

    private static List<EwayBillItem> toItems(UUID billId, List<EwayBillService.GoodsLine> lines) {
        List<EwayBillItem> items = new java.util.ArrayList<>();
        for (EwayBillService.GoodsLine l : lines) {
            items.add(EwayBillItem.builder()
                    .ewayBillId(billId)
                    .lineNumber(items.size() + 1)
                    .productName(l.productName())
                    .hsnCode(l.hsnCode())
                    .quantity(l.quantity())
                    .quantityUnit(l.quantityUnit() == null ? null
                            : com.courier.shared.gst.QuantityUnit.valueOf(l.quantityUnit()))
                    .taxableValue(l.taxableValue())
                    .cgstRate(l.cgstRate())
                    .sgstRate(l.sgstRate())
                    .igstRate(l.igstRate())
                    .cessRate(l.cessRate())
                    .build());
        }
        return items;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw, String label, E fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("No such E-Way Bill " + label + ": " + raw);
        }
    }

    private EwayBillDocumentType parseDocumentType(String raw) {
        if (raw == null || raw.isBlank()) {
            return EwayBillDocumentType.INVOICE;
        }
        try {
            return EwayBillDocumentType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("No such E-Way Bill document type: " + raw);
        }
    }

    /** Only calls {@link EwayBill#transitionTo} when the status is actually changing —
     *  re-processing a row already at the target status must not throw just because
     *  {@code EwayBillStatus.canTransitionTo} refuses a self-loop. */
    /** Where a bill stands once its data is set: no number, still to be generated; a typed
     *  number, done. A provider-issued number merely sent back leaves the bill where it is. */
    private void settleStatus(EwayBill bill, String previousNumber) {
        if (!bill.partAGenerated()) {
            applyStatus(bill, EwayBillStatus.PART_A_PENDING);
        } else if (bill.getPartAGeneratedAt() == null || !bill.getEwayBillNumber().equals(previousNumber)) {
            bill.acceptTypedNumber();
        }
    }

    private void applyStatus(EwayBill bill, EwayBillStatus next) {
        if (bill.getStatus() != next) {
            bill.transitionTo(next);
        }
    }

    private static String extensionOf(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        return dot < 0 || dot == filename.length() - 1 ? "" : filename.substring(dot + 1).toLowerCase();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** Never surfaces a raw exception message from an HTTP client to a user-visible
     *  field — those can echo request content (headers, body) that must never be logged
     *  or stored. Callers that need a user-facing reason use the provider's own
     *  {@code failureReason} instead; this is only for the "provider threw" catch-all. */
    private static String safeMessage(Exception e) {
        return e.getClass().getSimpleName();
    }

    private EwayBill loadOrThrow(UUID id, UUID companyId) {
        return repository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    private void requireCurrentVersion(EwayBill bill, Long expectedVersion) {
        if (expectedVersion == null) {
            return;
        }
        if (!Objects.equals(bill.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(EwayBill.class, bill.getId());
        }
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. E-Way Bills belong to a company, so this "
                        + "operation must be performed by a user of that company."));
    }

    private String currentActor() {
        return SecurityUtils.getCurrentUser()
                .map(user -> user.email() == null ? user.userId().toString() : user.email())
                .orElse("system");
    }
}
