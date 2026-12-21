package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.application.EwayBillAutomationGate;
import com.courier.modules.ewaybill.application.EwayBillConsignorService;
import com.courier.modules.ewaybill.application.EwayBillService;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider;
import com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome;
import com.courier.modules.ewaybill.domain.EwayBillCancelReason;
import com.courier.modules.ewaybill.domain.EwayBillItemRepository;
import com.courier.modules.ewaybill.domain.EwayBillOperation;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillStatus;
import com.courier.modules.ewaybill.domain.EwayBillBranchPort;
import com.courier.modules.ewaybill.domain.VehicleNumber;
import com.courier.modules.shipment.domain.GstStateLookupPort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Makes the provider calls for one E-Way Bill, in three steps so no database transaction
 * is held open across an HTTP call:
 *
 * <ol>
 *   <li><b>Claim</b> (own transaction): the bill must be waiting for this call and not
 *       already claimed by a live attempt. It gets a fresh request id and
 *       {@code IN_FLIGHT}; the version check stops two workers claiming it at once.</li>
 *   <li><b>Call</b> (no transaction): pick the provider for this company and GSTIN, and
 *       call it. A Part-A whose previous attempt ended {@code UNKNOWN} (timed out, may have
 *       gone through) is looked up by its document first, so it is not raised twice.</li>
 *   <li><b>Record</b>: the call goes to {@code eway_bill_events} (own transaction), then
 *       the outcome onto the bill (own transaction).</li>
 * </ol>
 *
 * The caller binds the company ({@code CompanyContext}). Never throws for a provider
 * outcome, except {@link #cancel}, whose caller is a person waiting for the answer.
 */
@Slf4j
@Component
public class EwayBillGspWorker {

    /** An {@code IN_FLIGHT} claim older than this is taken to be dead (the server stopped mid-call). */
    static final Duration STALE_CLAIM = Duration.ofMinutes(2);
    /** A prepared or claimed call that has not ended by then is taken up by the recovery job. */
    public static final Duration RECOVER_AFTER = Duration.ofMinutes(5);
    /** The government system cancels a bill only this long after it was made. */
    private static final Duration CANCEL_WITHIN = Duration.ofHours(24);
    private static final String TYPED_CANCEL_NOTE =
            "Number entered by hand: cancel it on the portal too if it is not used.";
    /** Validity may be extended this long before and after it ends. */
    public static final Duration EXTENSION_WINDOW = Duration.ofHours(8);
    /** The government system's words for a bill that no longer stands. */
    private static final Set<String> GONE = Set.of("DIS", "CNL");
    private static final String CHECK_PORTAL = "). Check the E-Way Bill portal before retrying.";
    private static final String RUNNING =
            "A call for this E-Way Bill is running right now. Try again in a minute.";
    private static final String TOO_LATE = "This E-Way Bill was made more than 24 hours ago, and the government "
            + "system does not cancel it after that.";
    private static final String ENTITY = "EwayBill";

    private final EwayBillRepository repository;
    private final EwayBillItemRepository itemRepository;
    private final EwayBillProviderResolver resolver;
    private final EwayBillEventRecorder recorder;
    private final AuditService auditService;
    private final EwayBillBranchPort branches;
    private final GstStateLookupPort gstStates;
    private final EwayBillAutomationGate gate;
    private final EwayBillConsignorService consignorService;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    public EwayBillGspWorker(EwayBillRepository repository, EwayBillItemRepository itemRepository,
                             EwayBillProviderResolver resolver, EwayBillEventRecorder recorder,
                             AuditService auditService, PlatformTransactionManager transactionManager,
                             EwayBillBranchPort branches, GstStateLookupPort gstStates,
                             EwayBillAutomationGate gate, EwayBillConsignorService consignorService) {
        this(repository, itemRepository, resolver, recorder, auditService, transactionManager, branches, gstStates,
                gate, consignorService, Clock.systemUTC());
    }

    EwayBillGspWorker(EwayBillRepository repository, EwayBillItemRepository itemRepository,
                      EwayBillProviderResolver resolver, EwayBillEventRecorder recorder,
                      AuditService auditService, PlatformTransactionManager transactionManager,
                      EwayBillBranchPort branches, GstStateLookupPort gstStates, EwayBillAutomationGate gate,
                      EwayBillConsignorService consignorService, Clock clock) {
        this.repository = repository;
        this.itemRepository = itemRepository;
        this.resolver = resolver;
        this.recorder = recorder;
        this.auditService = auditService;
        this.branches = branches;
        this.gstStates = gstStates;
        this.gate = gate;
        this.consignorService = consignorService;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    // ------------------------------------------------------------------ Part-A

    /**
     * Raises Part-A for a bill in {@code PART_A_PENDING}. Anything else is left alone. When a
     * dispatch already asked for the vehicle to be sent, Part-B follows at once.
     */
    public EwayBill partA(UUID companyId, UUID billId) {
        return partA(companyId, billId, false);
    }

    /** @param checkedOnPortal a person looked and an earlier, unanswered attempt made no bill */
    public EwayBill partA(UUID companyId, UUID billId, boolean checkedOnPortal) {
        EwayBill bill = raisePartA(companyId, billId, checkedOnPortal);
        return bill.isPartBWanted() && bill.getStatus() == EwayBillStatus.PART_B_PENDING
                ? partB(companyId, billId) : bill;
    }

    /**
     * Takes up a bill whose automatic retry is due: one the GSP could not be reached for, or
     * one whose call never ran or never ended.
     */
    public EwayBill recover(UUID companyId, UUID billId) {
        boolean noProvider = resolver.hasNoProvider(companyId);
        EwayBill bill = tx.execute(status -> {
            EwayBill b = load(companyId, billId);
            if (noProvider) {
                return holdWithoutAccount(b);
            }
            if (b.getStatus() == EwayBillStatus.FAILED && b.getNextRetryAt() != null) {
                b.transitionTo(b.partAGenerated() ? EwayBillStatus.PART_B_PENDING : EwayBillStatus.PART_A_PENDING);
                return repository.save(b);
            }
            return b;
        });
        if (noProvider) {
            return bill;
        }
        return switch (bill.getStatus()) {
            case PART_A_PENDING -> partA(companyId, billId);
            case PART_B_PENDING -> partB(companyId, billId);
            default -> bill;
        };
    }

    /** Shown to a person, and due again once an account is switched on. */
    private EwayBill holdWithoutAccount(EwayBill bill) {
        if (running(bill)) {
            return bill;
        }
        if (bill.getStatus() == EwayBillStatus.PART_A_PENDING || bill.getStatus() == EwayBillStatus.PART_B_PENDING) {
            bill.transitionTo(EwayBillStatus.FAILED);
        }
        bill.clearRetry();
        if (bill.getStatus() == EwayBillStatus.FAILED) {
            bill.setLastAttemptOutcome(unanswered(bill) ? EwayBillAttemptOutcome.UNKNOWN
                    : EwayBillAttemptOutcome.ACCOUNT);
            bill.setLastError("No GSP account is switched on, so this E-Way Bill was not sent. It is sent when one is "
                    + "switched on in Settings, or make it on the portal and enter its number.");
        }
        return repository.save(bill);
    }

    private EwayBill raisePartA(UUID companyId, UUID billId, boolean checkedOnPortal) {
        Claim claim = claim(companyId, billId, EwayBillStatus.PART_A_PENDING);
        if (claim == null) {
            return load(companyId, billId);
        }
        EwayBill bill = claim.bill();
        EwayBillProviderResolver.Resolved resolved = resolve(companyId, bill);
        EwayBillProvider provider = resolved.provider();
        String transporterId = firstNonBlank(bill.getTransporterId(), resolved.transporterId());
        EwayBillProvider.PartARequest request = toPartARequest(bill, companyId)
                .withCall(transporterId, claim.requestId().toString());

        Outcome outcome = null;
        if (claim.previousUnknown() && !checkedOnPortal) {
            outcome = lookUp(companyId, bill, claim.requestId(), resolved);
        }
        if (outcome == null && resolved.account() != null) {
            // Asked again at sending time: Retry and Correct come here without passing the booking.
            outcome = gate.refusal(companyId, bill, itemRepository.findAllByEwayBillIdWithinCompany(billId, companyId),
                            (int) repository.countInvoices(bill.getShipmentId(), companyId))
                    .map(why -> Outcome.rejected(null, null, why)).orElse(null);
        }
        if (outcome == null) {
            outcome = timed(companyId, bill.getId(), EwayBillOperation.PART_A, claim.requestId(), resolved, request,
                    () -> {
                        EwayBillProvider.PartAResult r = provider.generatePartA(request);
                        if (r == null) return Outcome.error(null, "No response from the E-Way Bill provider.");
                        if (r.success()) {
                            return Outcome.success(r, r.providerName(), r.ewayBillNumber(), r.validFrom(),
                                    r.validUntil(), r.providerReference());
                        }
                        return eInvoiceSupplier(companyId, bill, r, Outcome.failed(r, r.providerName(),
                                r.failureReason(), r.failureKind()));
                    });
        }
        Outcome finalOutcome = unlessTaken(companyId, billId, outcome);
        return finish(companyId, billId, claim.requestId(), EwayBillStatus.PART_A_PENDING, b -> {
            if (finalOutcome.kind() == EwayBillAttemptOutcome.SUCCESS) {
                issue(b, finalOutcome, transporterId, resolved);
            } else {
                fail(b, "PART_A", finalOutcome);
            }
            b.setLastAttemptOutcome(finalOutcome.kind());
        });
    }

    private void issue(EwayBill b, Outcome issued, String transporterId, EwayBillProviderResolver.Resolved resolved) {
        b.setEwayBillNumber(issued.ewayBillNumber());
        b.setValidFrom(issued.validFrom());
        b.setValidUntil(issued.validUntil());
        b.setProviderName(issued.providerName());
        b.setProviderReference(issued.providerReference());
        if (isBlank(b.getTransporterId())) b.setTransporterId(transporterId);
        b.setPartAGeneratedAt(Instant.now(clock));
        b.setTestBill(resolved.account() != null && !resolved.account().production());
        b.setLastError(null);
        b.clearRetry();
        if (b.isPartBWanted()) b.setNextRetryAt(Instant.now(clock).plus(RECOVER_AFTER));
        if (b.getStatus() != EwayBillStatus.PART_A_PENDING) b.transitionTo(EwayBillStatus.PART_A_PENDING);
        b.transitionTo(EwayBillStatus.PART_A_GENERATED);
        if (b.isPartBWanted()) b.transitionTo(EwayBillStatus.PART_B_PENDING);
        auditService.record(AuditAction.EWAY_BILL_PART_A_GENERATED, ENTITY, b.getId(),
                Map.of("shipmentId", String.valueOf(b.getShipmentId()),
                        "ewayBillNumber", nullToEmpty(b.getEwayBillNumber())));
    }

    /** A number is held by one bill only. One that another shipment already has cannot be stored here. */
    private Outcome unlessTaken(UUID companyId, UUID billId, Outcome outcome) {
        if (outcome.kind() != EwayBillAttemptOutcome.SUCCESS || isBlank(outcome.ewayBillNumber())) {
            return outcome;
        }
        return takenBy(companyId, billId, outcome.ewayBillNumber())
                .map(why -> Outcome.rejected(outcome.response(), outcome.providerName(), why)).orElse(outcome);
    }

    private java.util.Optional<String> takenBy(UUID companyId, UUID billId, String number) {
        return repository.findShipmentNumbersHolding(number, billId, companyId).stream().findFirst()
                .map(shipment -> "E-Way Bill " + number + " already belongs to shipment " + shipment + ".");
    }

    /** The government refused because the sender issues e-invoices: remember it, and say what to do. */
    private Outcome eInvoiceSupplier(UUID companyId, EwayBill bill, EwayBillProvider.PartAResult result,
                                     Outcome refused) {
        if (!EwayBillAutomationGate.E_INVOICE_SUPPLIER.equals(result.errorCode())) {
            return refused;
        }
        try {
            consignorService.markEInvoice(companyId, bill.getConsignorGstin(), bill.getConsignorName());
        } catch (Exception e) {
            log.error("Sender of E-Way Bill {} could not be marked as e-invoicing: {}", bill.getId(),
                    e.getClass().getSimpleName());
        }
        return Outcome.rejected(result, result.providerName(), EwayBillAutomationGate.eInvoiceMessage(bill));
    }

    /** Asks the provider whether this document already has a bill. Null: go ahead with Part-A. */
    private Outcome lookUp(UUID companyId, EwayBill bill, UUID requestId, EwayBillProviderResolver.Resolved resolved) {
        EwayBillProvider.LookupRequest request = new EwayBillProvider.LookupRequest(
                bill.getDocumentType() == null ? null : bill.getDocumentType().name(),
                firstNonBlank(bill.getDocumentNumber(), bill.getInvoiceNumber()),
                bill.getDocumentDate() != null ? bill.getDocumentDate() : bill.getInvoiceDate(),
                firstNonBlank(resolved.gstin(), bill.getConsignorGstin()), bill.getConsignorGstin(),
                bill.getConsigneeGstin(), requestId.toString());
        Outcome looked = timed(companyId, bill.getId(), EwayBillOperation.LOOKUP, requestId, resolved, request, () -> {
            EwayBillProvider.LookupResult r = resolved.provider().findByDocument(request);
            if (r == null || !r.supported()) return Outcome.error(r, "The provider cannot look bills up.");
            if (r.found()) {
                return Outcome.success(r, null, r.ewayBillNumber(), r.validFrom(), r.validUntil(), null);
            }
            return r.failureReason() == null ? Outcome.rejected(r, null, "No bill for this document yet.")
                    : Outcome.notRead(r, r.failureReason(), r.failureKind());
        });
        if (looked.kind() == EwayBillAttemptOutcome.SUCCESS) {
            log.info("E-Way Bill {} found by lookup for bill {} after an unanswered Part-A", looked.ewayBillNumber(),
                    bill.getId());
            return looked;
        }
        if (looked.kind() == EwayBillAttemptOutcome.REJECTED) {
            return null; // a clear "no such bill"
        }
        // Could not tell: raising another might duplicate it. Leave it for a person to check.
        return Outcome.forAPerson("An earlier attempt got no answer and the provider could not be asked whether that "
                + "bill exists (" + looked.message() + CHECK_PORTAL);
    }

    // ------------------------------------------------------------------ Part-B

    /** Sends the vehicle for a bill in {@code PART_B_PENDING}. Anything else is left alone. */
    public EwayBill partB(UUID companyId, UUID billId) {
        return partB(companyId, billId, false);
    }

    /** @param checkedOnPortal a person looked and an earlier, unanswered attempt did not go through */
    public EwayBill partB(UUID companyId, UUID billId, boolean checkedOnPortal) {
        Claim claim = claim(companyId, billId, EwayBillStatus.PART_B_PENDING);
        if (claim == null) {
            return load(companyId, billId);
        }
        EwayBill bill = claim.bill();
        EwayBillProviderResolver.Resolved resolved = resolve(companyId, bill);
        String transporterId = firstNonBlank(bill.getTransporterId(), resolved.transporterId());
        DispatchPlace from = dispatchPlace(companyId, bill);
        EwayBillProvider.PartBRequest request = new EwayBillProvider.PartBRequest(bill.getEwayBillNumber(),
                bill.getVehicleNumber(), transporterId, bill.getTransportMode(), from.place(), from.stateCode(),
                bill.getPartBCount() + 1, claim.requestId().toString());
        String problem = resolved.account() == null ? null : partBProblem(bill, from);
        Outcome already = claim.previousUnknown() && !checkedOnPortal
                ? lookUpVehicle(companyId, bill, claim.requestId(), resolved) : null;
        Outcome outcome = already != null ? already
                : problem != null ? Outcome.rejected(null, null, problem) : timed(companyId, bill.getId(), EwayBillOperation.PART_B, claim.requestId(), resolved, request,
                () -> {
                    EwayBillProvider.PartBResult r = resolved.provider().updatePartB(request);
                    if (r == null) return Outcome.error(null, "No response from the E-Way Bill provider.");
                    if (r.success()) {
                        return Outcome.success(r, null, null, r.validFrom(), r.validUntil(), r.providerReference());
                    }
                    return Outcome.failed(r, null, r.failureReason(), r.failureKind());
                });
        EwayBill finished = finish(companyId, billId, claim.requestId(), EwayBillStatus.PART_B_PENDING, b -> {
            // Another dispatch may have put a new vehicle on the bill while this call ran.
            boolean vehicleChanged = !Objects.equals(b.getVehicleNumber(), request.vehicleNumber());
            b.setDispatchFromPlace(from.place());
            b.setDispatchFromStateCode(from.stateCode());
            if (outcome.kind() == EwayBillAttemptOutcome.SUCCESS) {
                if (outcome.providerReference() != null) b.setProviderReference(outcome.providerReference());
                if (isBlank(b.getTransporterId())) b.setTransporterId(transporterId);
                // The validity starts with the first vehicle. A reply without one leaves what is known.
                if (outcome.validFrom() != null) b.setValidFrom(outcome.validFrom());
                if (outcome.validUntil() != null) b.setValidUntil(outcome.validUntil());
                b.setPartBGeneratedAt(Instant.now(clock));
                b.setPartBCount(b.getPartBCount() + 1);
                b.setPartBWanted(vehicleChanged);
                b.clearRetry();
                b.setLastError(null);
                b.transitionTo(EwayBillStatus.GENERATED);
                auditService.record(AuditAction.EWAY_BILL_PART_B_GENERATED, ENTITY, b.getId(),
                        Map.of("shipmentId", String.valueOf(b.getShipmentId()),
                                "vehicleNumber", nullToEmpty(b.getVehicleNumber()),
                                "leg", String.valueOf(b.getPartBCount())));
            } else {
                fail(b, "PART_B", outcome);
            }
            b.setLastAttemptOutcome(outcome.kind());
            if (vehicleChanged) {
                b.setLastAttemptOutcome(null);
                b.clearRetry();
                b.setNextRetryAt(Instant.now(clock).plus(RECOVER_AFTER));
                b.transitionTo(EwayBillStatus.PART_B_PENDING);
            }
        });
        boolean sendNewVehicle = finished.getStatus() == EwayBillStatus.PART_B_PENDING
                && claim.requestId().equals(finished.getLastRequestId()) && finished.getLastAttemptOutcome() == null;
        return sendNewVehicle ? partB(companyId, billId) : finished;
    }

    /** Whether an unanswered Part-B went through after all. Null: it did not, so send it. */
    private Outcome lookUpVehicle(UUID companyId, EwayBill bill, UUID requestId,
                                  EwayBillProviderResolver.Resolved resolved) {
        Map<String, String> request = Map.of("ewayBillNumber", nullToEmpty(bill.getEwayBillNumber()),
                "vehicleNumber", nullToEmpty(bill.getVehicleNumber()));
        Outcome looked = timed(companyId, bill.getId(), EwayBillOperation.STATUS, requestId, resolved, request, () -> {
            EwayBillProvider.VehicleLookupResult r = resolved.provider().findVehicle(bill.getEwayBillNumber(),
                    bill.getVehicleNumber());
            if (r == null || !r.supported()) return Outcome.error(r, "The provider cannot read bills back.");
            if (r.found()) return Outcome.success(r, null, null, null, r.validUntil(), null);
            return r.failureReason() == null ? Outcome.rejected(r, null, "This vehicle is not on the bill yet.")
                    : Outcome.notRead(r, r.failureReason(), r.failureKind());
        });
        return switch (looked.kind()) {
            case SUCCESS -> looked;
            case REJECTED -> null;
            default -> Outcome.forAPerson("An earlier attempt got no answer and the provider could not say whether "
                    + "the vehicle is on the bill (" + looked.message() + CHECK_PORTAL);
        };
    }

    private record DispatchPlace(String place, String stateCode) {
    }

    /** Read from the branch at every call, so correcting the branch's pincode and retrying is enough. */
    private DispatchPlace dispatchPlace(UUID companyId, EwayBill bill) {
        EwayBillBranchPort.BranchPlace branch = bill.getDispatchBranchId() == null ? null
                : branches.findPlace(bill.getDispatchBranchId(), companyId).orElse(null);
        if (branch == null) {
            return new DispatchPlace(bill.getDispatchFromPlace(), bill.getDispatchFromStateCode());
        }
        String state = isBlank(branch.pincode()) ? null
                : gstStates.gstStateCodeForPincode(branch.pincode().trim()).orElse(null);
        return new DispatchPlace(truncate(branch.city(), 100), state);
    }

    /** What would make the government refuse this Part-B, in words staff can act on. Null: nothing. */
    private static String partBProblem(EwayBill bill, DispatchPlace from) {
        if (!EwayBill.isNumber(bill.getEwayBillNumber())) {
            return EwayBill.wrongNumber(bill.getEwayBillNumber());
        }
        if (!VehicleNumber.isValid(VehicleNumber.normalize(bill.getVehicleNumber()))) {
            return "The vehicle number " + nullToEmpty(bill.getVehicleNumber()) + " is not in a format the E-Way Bill "
                    + "system accepts, for example MH12AB1234.";
        }
        if (isBlank(from.place()) || isBlank(from.stateCode())) {
            return "The state the vehicle leaves from is not known: check the branch's pincode and city, then retry.";
        }
        return null;
    }

    // ------------------------------------------------------------------ correct

    /** Changes a bill that has no number yet and puts it back to {@code PART_A_PENDING}, in one transaction. */
    public EwayBill correct(UUID companyId, UUID billId, java.util.function.Consumer<EwayBill> change,
                            java.util.List<com.courier.modules.ewaybill.domain.EwayBillItem> lines) {
        return tx.execute(status -> {
            EwayBill bill = load(companyId, billId);
            if (bill.getStatus() == EwayBillStatus.CANCELLED) {
                throw new BusinessRuleException("This E-Way Bill is cancelled and cannot be corrected.");
            }
            if (bill.partAGenerated()) {
                throw new BusinessRuleException("This E-Way Bill already has a number, so its details cannot change. "
                        + "Cancel it and make a new one.");
            }
            requireAnswered(bill);
            change.accept(bill);
            bill.applyInvariants();
            bill.setLastError(null);
            bill.setLastAttemptOutcome(null);
            bill.clearRetry();
            bill.setNextRetryAt(Instant.now(clock).plus(RECOVER_AFTER));
            if (bill.getStatus() != EwayBillStatus.PART_A_PENDING) {
                bill.transitionTo(EwayBillStatus.PART_A_PENDING);
            }
            EwayBill saved = repository.saveAndFlush(bill);
            itemRepository.deleteAllByEwayBillIdAndCompanyId(billId, companyId);
            lines.forEach(itemRepository::save);
            auditService.record(AuditAction.EWAY_BILL_UPDATED, ENTITY, billId, Map.of("corrected", true));
            return saved;
        });
    }

    /** @throws BusinessRuleException a call is running or got no answer, so a bill with today's data may exist */
    public void requireAnswered(EwayBill bill) {
        requireNotRunning(bill);
        if (unanswered(bill)) {
            throw new BusinessRuleException("The last E-Way Bill attempt got no answer, so the bill may exist. Retry "
                    + "it first, so that it is looked up.");
        }
    }

    private void requireNotRunning(EwayBill bill) {
        if (running(bill)) {
            throw new BusinessRuleException(RUNNING);
        }
    }

    private static boolean unanswered(EwayBill bill) {
        return bill.getLastAttemptOutcome() == EwayBillAttemptOutcome.UNKNOWN
                || bill.getLastAttemptOutcome() == EwayBillAttemptOutcome.IN_FLIGHT;
    }

    // ------------------------------------------------------------------ settled by a person

    /** Puts a number a person made on the portal onto a bill that has none. */
    public EwayBill enterNumber(UUID companyId, UUID billId, String typed, Instant validUntil) {
        String number = typed == null ? "" : typed.replaceAll("\\s", "");
        if (!EwayBill.isNumber(number)) {
            throw new BusinessRuleException("An E-Way Bill number is 12 or 14 digits.");
        }
        takenBy(companyId, billId, number).ifPresent(why -> {
            throw new BusinessRuleException(why);
        });
        return tx.execute(status -> {
            EwayBill bill = load(companyId, billId);
            if (bill.partAGenerated()) {
                throw new BusinessRuleException("This E-Way Bill already has a number.");
            }
            requireNotRunning(bill);
            bill.setEwayBillNumber(number);
            bill.setValidFrom(null);
            bill.setValidUntil(validUntil);
            bill.acceptTypedNumber();
            auditService.record(AuditAction.EWAY_BILL_UPDATED, ENTITY, billId, Map.of("enteredNumber", number));
            return repository.save(bill);
        });
    }

    /** Part-B failed here and a person put the vehicle on the bill on the portal. */
    public EwayBill vehicleUpdatedOnPortal(UUID companyId, UUID billId) {
        return tx.execute(status -> {
            EwayBill bill = load(companyId, billId);
            if (bill.getStatus() != EwayBillStatus.FAILED || !bill.partAGenerated()) {
                throw new BusinessRuleException("Only an E-Way Bill whose vehicle could not be sent is settled this "
                        + "way.");
            }
            requireNotRunning(bill);
            bill.transitionTo(EwayBillStatus.PART_B_PENDING);
            bill.transitionTo(EwayBillStatus.GENERATED);
            bill.setPartBWanted(false);
            bill.setPartBGeneratedAt(Instant.now(clock));
            bill.setPartBCount(bill.getPartBCount() + 1);
            bill.setLastError(null);
            bill.setLastAttemptOutcome(null);
            bill.clearRetry();
            auditService.record(AuditAction.EWAY_BILL_PART_B_GENERATED, ENTITY, billId,
                    Map.of("shipmentId", String.valueOf(bill.getShipmentId()),
                            "vehicleNumber", nullToEmpty(bill.getVehicleNumber()), "onPortal", true));
            return repository.save(bill);
        });
    }

    // ------------------------------------------------------------------ cancel

    /**
     * Cancels an issued bill with the provider, then marks it {@code CANCELLED}. A bill with
     * no number yet, or with a number a person typed, is only marked.
     *
     * @param checkedOnPortal a person looked and an earlier, unanswered Part-A made no bill
     * @throws BusinessRuleException the provider refused or could not be reached; the bill
     *         stays as it was and the attempt is on the call log
     */
    public EwayBill cancel(UUID companyId, UUID billId, EwayBillCancelReason reason, String remarks,
                           boolean checkedOnPortal) {
        EwayBill current = load(companyId, billId);
        if (current.getStatus() == EwayBillStatus.CANCELLED) {
            throw new BusinessRuleException("E-Way Bill %s is already cancelled.".formatted(billId));
        }
        if (!current.partAGenerated()) {
            return cancelWithoutNumber(companyId, current, reason, remarks, checkedOnPortal);
        }
        if (!current.raisedByAmbox()) {
            // Only whoever made a bill can cancel it. A typed number is just taken off the shipment.
            return finishCancel(companyId, billId, null, reason, withNote(remarks));
        }
        boolean tooLate = current.getPartAGeneratedAt().plus(CANCEL_WITHIN).isBefore(Instant.now(clock));
        if (tooLate && !unanswered(current)) {
            throw new BusinessRuleException(TOO_LATE);
        }
        Claim claim = claim(companyId, billId, current.getStatus());
        if (claim == null) {
            throw new BusinessRuleException(RUNNING);
        }
        EwayBillProviderResolver.Resolved resolved = resolve(companyId, claim.bill());
        if (claim.previousUnknown()) {
            // The unanswered call may have been a cancellation that went through.
            if (cancelledRemotely(companyId, claim, resolved)) {
                return finishCancel(companyId, billId, claim.requestId(), reason, remarks);
            }
            if (tooLate) {
                finish(companyId, billId, claim.requestId(), null,
                        b -> b.setLastAttemptOutcome(EwayBillAttemptOutcome.UNKNOWN));
                throw new BusinessRuleException(TOO_LATE);
            }
        }
        EwayBillProvider.CancelRequest request = new EwayBillProvider.CancelRequest(claim.bill().getEwayBillNumber(),
                reason == null ? null : reason.name(), remarks, claim.requestId().toString());
        Outcome outcome = timed(companyId, billId, EwayBillOperation.CANCEL, claim.requestId(), resolved, request, () -> {
            EwayBillProvider.CancelResult r = resolved.provider().cancel(request);
            if (r == null) return Outcome.error(null, "No response from the E-Way Bill provider.");
            return r.success() ? Outcome.success(r, null, null, null, null, null)
                    : Outcome.failed(r, null, r.failureReason(), r.failureKind());
        });
        if (outcome.kind() == EwayBillAttemptOutcome.SUCCESS) {
            return finishCancel(companyId, billId, claim.requestId(), reason, remarks);
        }
        finish(companyId, billId, claim.requestId(), null, b -> b.setLastAttemptOutcome(
                claim.previousUnknown() ? EwayBillAttemptOutcome.UNKNOWN : outcome.kind()));
        if (outcome.kind() == EwayBillAttemptOutcome.UNKNOWN) {
            throw new BusinessRuleException("No answer came back, so the E-Way Bill may have been cancelled. Cancel it "
                    + "again in a few minutes: its state is read first.");
        }
        throw new BusinessRuleException("E-Way Bill cancellation was refused: " + outcome.message());
    }

    private EwayBill cancelWithoutNumber(UUID companyId, EwayBill current, EwayBillCancelReason reason, String remarks,
                                         boolean checkedOnPortal) {
        UUID billId = current.getId();
        Claim claim = claim(companyId, billId, current.getStatus());
        if (claim == null) {
            throw new BusinessRuleException(RUNNING);
        }
        if (!claim.previousUnknown() || checkedOnPortal || resolver.hasNoProvider(companyId)) {
            return finishCancel(companyId, billId, claim.requestId(), reason, remarks);
        }
        EwayBillProviderResolver.Resolved resolved = resolve(companyId, claim.bill());
        Outcome looked = lookUp(companyId, claim.bill(), claim.requestId(), resolved);
        if (looked == null) {
            return finishCancel(companyId, billId, claim.requestId(), reason, remarks);
        }
        Outcome found = unlessTaken(companyId, billId, looked);
        if (found.kind() == EwayBillAttemptOutcome.REJECTED) {
            // The number the government has for this document is another shipment's bill, not this one.
            return finishCancel(companyId, billId, claim.requestId(), reason, remarks);
        }
        finish(companyId, billId, claim.requestId(), null, b -> {
            if (found.kind() == EwayBillAttemptOutcome.SUCCESS) {
                issue(b, found, firstNonBlank(b.getTransporterId(), resolved.transporterId()), resolved);
            }
            b.setLastAttemptOutcome(found.kind());
        });
        throw new BusinessRuleException(found.kind() == EwayBillAttemptOutcome.SUCCESS
                ? "The earlier attempt did make E-Way Bill " + found.ewayBillNumber() + ". It is on the shipment now: "
                        + "pick a reason and cancel it again."
                : found.message());
    }

    private boolean cancelledRemotely(UUID companyId, Claim claim, EwayBillProviderResolver.Resolved resolved) {
        String number = claim.bill().getEwayBillNumber();
        return timed(companyId, claim.bill().getId(), EwayBillOperation.STATUS, claim.requestId(), resolved,
                Map.of("ewayBillNumber", number), () -> {
                    EwayBillProvider.StatusResult r = resolved.provider().getStatus(number);
                    if (r == null || !r.found()) {
                        return Outcome.notRead(r, r == null || r.detail() == null ? "no answer" : r.detail(),
                                r == null ? null : r.failureKind());
                    }
                    return "CNL".equalsIgnoreCase(r.remoteStatus()) ? Outcome.success(r, null, null, null, null, null)
                            : Outcome.rejected(r, null, "it is " + r.remoteStatus());
                }).kind() == EwayBillAttemptOutcome.SUCCESS;
    }

    private static String withNote(String remarks) {
        String own = remarks == null ? "" : remarks.trim();
        int room = 500 - TYPED_CANCEL_NOTE.length() - 1;
        return own.isEmpty() ? TYPED_CANCEL_NOTE
                : own.substring(0, Math.min(own.length(), room)).trim() + " " + TYPED_CANCEL_NOTE;
    }

    private EwayBill finishCancel(UUID companyId, UUID billId, UUID requestId, EwayBillCancelReason reason,
                                  String remarks) {
        return finish(companyId, billId, requestId, null, b -> {
            b.transitionTo(EwayBillStatus.CANCELLED);
            b.clearRetry();
            b.setCancelReasonCode(reason);
            if (remarks != null && !remarks.isBlank()) b.setRemarks(remarks.trim());
            if (requestId != null) b.setLastAttemptOutcome(EwayBillAttemptOutcome.SUCCESS);
            auditService.record(AuditAction.EWAY_BILL_CANCELLED, ENTITY, b.getId(),
                    Map.of("reason", reason == null ? "" : reason.name()));
        });
    }

    // ------------------------------------------------------------------ expiry

    /** Marks the bill {@code EXPIRED} when it can no longer be extended either. */
    public void expire(UUID companyId, UUID billId) {
        tx.executeWithoutResult(status -> {
            EwayBill bill = load(companyId, billId);
            boolean issued = bill.getStatus() == EwayBillStatus.GENERATED
                    || bill.getStatus() == EwayBillStatus.PART_A_GENERATED
                    || (bill.getStatus() == EwayBillStatus.FAILED && bill.partAGenerated() && !running(bill));
            if (issued && bill.getValidUntil() != null
                    && bill.getValidUntil().plus(EXTENSION_WINDOW).isBefore(Instant.now(clock))) {
                bill.transitionTo(EwayBillStatus.EXPIRED);
                bill.clearRetry();
                repository.save(bill);
            }
        });
    }

    /**
     * Before raising a new bill for an expired one: the old one must no longer stand in the
     * government system. Clears the old number, and asks for the vehicle to go on the new bill.
     *
     * @param checkedOnPortal a person looked and the old bill no longer stands; counts only when
     *                        the state cannot be read
     * @throws BusinessRuleException it still stands, or its state could not be read
     */
    public EwayBill releaseExpired(UUID companyId, UUID billId, boolean checkedOnPortal) {
        EwayBill bill = load(companyId, billId);
        if (!bill.partAGenerated()) {
            return bill;
        }
        EwayBillProviderResolver.Resolved resolved = resolve(companyId, bill);
        Map<String, String> request = Map.of("ewayBillNumber", bill.getEwayBillNumber());
        Outcome read = timed(companyId, billId, EwayBillOperation.STATUS, UUID.randomUUID(), resolved, request, () -> {
            EwayBillProvider.StatusResult r = resolved.provider().getStatus(bill.getEwayBillNumber());
            if (r == null || !r.found()) {
                return Outcome.notRead(r, r == null || r.detail() == null ? "no answer" : r.detail(),
                        r == null ? null : r.failureKind());
            }
            return GONE.contains(nullToEmpty(r.remoteStatus()).toUpperCase(java.util.Locale.ROOT))
                    ? Outcome.success(r, null, null, null, null, null)
                    : Outcome.rejected(r, null, "it is " + r.remoteStatus());
        });
        if (read.kind() == EwayBillAttemptOutcome.REJECTED) {
            throw new BusinessRuleException("E-Way Bill " + bill.getEwayBillNumber() + " still stands in the "
                    + "government system: extend it or cancel it on the portal.");
        }
        if (read.kind() != EwayBillAttemptOutcome.SUCCESS && !checkedOnPortal) {
            throw new BusinessRuleException("Whether E-Way Bill " + bill.getEwayBillNumber()
                    + " still stands could not be read (" + read.message() + CHECK_PORTAL);
        }
        return finish(companyId, billId, null, EwayBillStatus.EXPIRED, b -> {
            b.setPartBWanted((b.isPartBWanted() || b.getPartBCount() > 0) && !isBlank(b.getVehicleNumber()));
            b.setPartBCount(0);
            b.setEwayBillNumber(null);
            b.setPartAGeneratedAt(null);
            b.setPartBGeneratedAt(null);
            b.setValidFrom(null);
            b.setValidUntil(null);
            b.setLastAttemptOutcome(null);
        });
    }

    /** @throws BusinessRuleException the place is unknown, or the provider refused; the bill stays as it was */
    public EwayBill extend(UUID companyId, UUID billId, EwayBillService.ExtendCommand command) {
        String state = gstStates.gstStateCodeForPincode(command.pincode().trim()).orElseThrow(() ->
                new BusinessRuleException("The state of pincode " + command.pincode() + " is not known. Check it."));
        EwayBill current = load(companyId, billId);
        boolean partBFailed = current.getStatus() == EwayBillStatus.FAILED && current.partAGenerated();
        Claim claim = claim(companyId, billId, partBFailed ? EwayBillStatus.FAILED : EwayBillStatus.GENERATED);
        if (claim == null) {
            throw new BusinessRuleException(RUNNING);
        }
        EwayBill bill = claim.bill();
        EwayBillProviderResolver.Resolved resolved = resolve(companyId, bill);
        EwayBillProvider.ExtendRequest request = new EwayBillProvider.ExtendRequest(bill.getEwayBillNumber(),
                bill.getVehicleNumber(), command.place().trim(), state, command.pincode().trim(),
                command.remainingKm(), command.reason().name(), command.remarks().trim(),
                claim.requestId().toString());
        Outcome outcome = isBlank(bill.getVehicleNumber())
                ? Outcome.rejected(null, null, "its vehicle is not known here. Extend it on the portal")
                : timed(companyId, billId, EwayBillOperation.EXTEND, claim.requestId(), resolved, request, () -> {
                    EwayBillProvider.ExtendResult r = resolved.provider().extend(request);
                    if (r == null) return Outcome.error(null, "No response from the E-Way Bill provider.");
                    return r.success() ? Outcome.success(r, null, null, null, r.validUntil(), null)
                            : Outcome.failed(r, null, r.failureReason(), r.failureKind());
                });
        EwayBill saved = finish(companyId, billId, claim.requestId(), null, b -> {
            // An unanswered Part-B stays unanswered, so its retry still looks first.
            b.setLastAttemptOutcome(partBFailed && claim.previousUnknown() ? EwayBillAttemptOutcome.UNKNOWN
                    : outcome.kind());
            if (outcome.kind() == EwayBillAttemptOutcome.SUCCESS) {
                if (outcome.validUntil() != null) b.setValidUntil(outcome.validUntil());
                auditService.record(AuditAction.EWAY_BILL_EXTENDED, ENTITY, b.getId(),
                        Map.of("reason", command.reason().name(), "place", command.place(),
                                "validUntil", String.valueOf(b.getValidUntil())));
            }
        });
        if (outcome.kind() == EwayBillAttemptOutcome.UNKNOWN) {
            throw new BusinessRuleException("No answer came back, so the E-Way Bill may have been extended. Check the "
                    + "portal before trying again.");
        }
        if (outcome.kind() != EwayBillAttemptOutcome.SUCCESS) {
            throw new BusinessRuleException("E-Way Bill could not be extended: " + outcome.message());
        }
        return saved;
    }

    // ------------------------------------------------------------------ steps

    private record Claim(EwayBill bill, UUID requestId, boolean previousUnknown) {
    }

    /** Step 1. Null when the bill is not waiting for this call or a live attempt holds it. */
    private boolean running(EwayBill bill) {
        return bill.getLastAttemptOutcome() == EwayBillAttemptOutcome.IN_FLIGHT && bill.getLastAttemptAt() != null
                && !bill.getLastAttemptAt().isBefore(Instant.now(clock).minus(STALE_CLAIM));
    }

    private Claim claim(UUID companyId, UUID billId, EwayBillStatus expected) {
        try {
            return tx.execute(status -> {
                EwayBill bill = load(companyId, billId);
                if (bill.getStatus() != expected) {
                    return null;
                }
                boolean stale = bill.getLastAttemptOutcome() == EwayBillAttemptOutcome.IN_FLIGHT && !running(bill);
                if (running(bill)) {
                    log.info("E-Way Bill {} is already being called (request {}); skipping", billId,
                            bill.getLastRequestId());
                    return null;
                }
                boolean previousUnknown = stale || bill.getLastAttemptOutcome() == EwayBillAttemptOutcome.UNKNOWN;
                UUID requestId = UUID.randomUUID();
                bill.setLastRequestId(requestId);
                bill.setLastAttemptOutcome(EwayBillAttemptOutcome.IN_FLIGHT);
                bill.setLastAttemptAt(Instant.now(clock));
                if (expected == EwayBillStatus.PART_A_PENDING || expected == EwayBillStatus.PART_B_PENDING) {
                    bill.setNextRetryAt(Instant.now(clock).plus(RECOVER_AFTER));
                }
                EwayBill saved = repository.saveAndFlush(bill);
                return new Claim(saved, requestId, previousUnknown);
            });
        } catch (OptimisticLockingFailureException e) {
            log.info("E-Way Bill {} was claimed by another worker; skipping", billId);
            return null;
        }
    }

    /** Step 3b. Applies the outcome if the bill is still where the claim left it. */
    private EwayBill finish(UUID companyId, UUID billId, UUID requestId, EwayBillStatus expected,
                            java.util.function.Consumer<EwayBill> change) {
        for (int attempt = 1; ; attempt++) {
            try {
                return finishOnce(companyId, billId, requestId, expected, change);
            } catch (OptimisticLockingFailureException e) {
                // A dispatch or an edit saved the bill at the same moment. The answer must not be
                // lost (it may hold the issued number), so read the bill again and apply it again.
                if (attempt == 3) throw e;
            }
        }
    }

    private EwayBill finishOnce(UUID companyId, UUID billId, UUID requestId, EwayBillStatus expected,
                                java.util.function.Consumer<EwayBill> change) {
        return tx.execute(status -> {
            EwayBill bill = load(companyId, billId);
            if (requestId != null && !requestId.equals(bill.getLastRequestId())) {
                log.warn("E-Way Bill {} was reclaimed (request {} replaced by {}); this outcome is only on the "
                        + "call log", billId, requestId, bill.getLastRequestId());
                return bill;
            }
            if (expected != null && bill.getStatus() != expected) {
                return bill;
            }
            change.accept(bill);
            bill.setLastAttemptAt(Instant.now(clock));
            return repository.save(bill);
        });
    }

    private void fail(EwayBill bill, String stage, Outcome outcome) {
        String reason = outcome.message();
        scheduleRetry(bill, outcome);
        bill.setLastError(reason);
        bill.setRetryCount(bill.getRetryCount() + 1);
        bill.transitionTo(EwayBillStatus.FAILED);
        log.warn("E-Way Bill {} {} failed for shipment {} in company {}: {}", bill.getId(), stage,
                bill.getShipmentId(), bill.getCompanyId(), reason);
        auditService.record(AuditAction.EWAY_BILL_GENERATION_FAILED, ENTITY, bill.getId(),
                Map.of("shipmentId", String.valueOf(bill.getShipmentId()), "stage", stage,
                        "reason", nullToEmpty(reason)));
    }

    /** Only what never got through, or got no answer, is tried again by itself. */
    private void scheduleRetry(EwayBill bill, Outcome outcome) {
        boolean again = !outcome.needsPerson() && (outcome.kind() == EwayBillAttemptOutcome.UNAVAILABLE
                || outcome.kind() == EwayBillAttemptOutcome.UNKNOWN);
        if (!again) {
            bill.clearRetry();
            return;
        }
        Instant now = Instant.now(clock);
        if (bill.getFirstFailedAt() == null) bill.setFirstFailedAt(now);
        bill.setNextRetryAt(RetrySchedule.next(bill.getFirstFailedAt(), bill.getAutoRetries(), now).orElse(null));
        bill.setAutoRetries(bill.getAutoRetries() + 1);
    }

    private EwayBillProviderResolver.Resolved resolve(UUID companyId, EwayBill bill) {
        return resolver.resolve(companyId, bill.getConsignorGstin(), bill.getConsigneeGstin());
    }

    /** Step 2 + 3a: makes the call, catches anything, writes the call log. */
    private Outcome timed(UUID companyId, UUID billId, EwayBillOperation operation, UUID requestId,
                          EwayBillProviderResolver.Resolved resolved, Object request,
                          java.util.function.Supplier<Outcome> call) {
        Instant started = Instant.now(clock);
        long t0 = System.nanoTime();
        Outcome outcome;
        try {
            outcome = call.get();
        } catch (Exception e) {
            log.error("E-Way Bill {} {} threw: {}", billId, operation, e.getClass().getSimpleName());
            outcome = Outcome.error(null, "E-Way Bill provider error: " + e.getClass().getSimpleName());
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        if (outcome.kind() == EwayBillAttemptOutcome.ACCOUNT && resolved.account() != null) {
            try {
                if (!resolver.block(resolved.account(), outcome.message())) {
                    outcome = Outcome.failed(outcome.response(), outcome.providerName(), "The GSP login was changed "
                            + "while this call ran, so it is tried again.", EwayBillProvider.FailureKind.UNAVAILABLE);
                }
            } catch (Exception e) {
                log.error("E-Way Bill GSP account {} could not be blocked: {}", resolved.account(),
                        e.getClass().getSimpleName());
            }
        }
        try {
            recorder.record(new EwayBillEventRecorder.Call(companyId, billId, operation, requestId,
                    firstNonBlank(outcome.providerName(), resolved.provider().getClass().getSimpleName()),
                    resolved.gstin(), outcome.kind(), outcome.message(), request, outcome.response(), ms, started));
        } catch (Exception e) {
            log.error("Could not write the E-Way Bill call log for bill {}: {}", billId, e.getClass().getSimpleName());
        }
        return outcome;
    }

    private record Outcome(EwayBillAttemptOutcome kind, Object response, String providerName, String message,
                           String ewayBillNumber, Instant validFrom, Instant validUntil, String providerReference,
                           boolean needsPerson) {
        static Outcome success(Object response, String providerName, String number, Instant from, Instant until,
                               String reference) {
            return new Outcome(EwayBillAttemptOutcome.SUCCESS, response, providerName, null, number, from, until,
                    reference, false);
        }

        static Outcome rejected(Object response, String providerName, String message) {
            return new Outcome(EwayBillAttemptOutcome.REJECTED, response, providerName, message, null, null, null, null, false);
        }

        static Outcome unknown(Object response, String providerName, String message) {
            return new Outcome(EwayBillAttemptOutcome.UNKNOWN, response, providerName, message, null, null, null, null, false);
        }

        /** A question that got no usable answer. A refusal to answer is not a "no". */
        static Outcome notRead(Object response, String message, EwayBillProvider.FailureKind kind) {
            return kind == null || kind == EwayBillProvider.FailureKind.REJECTED ? unknown(response, null, message)
                    : failed(response, null, message, kind);
        }

        static Outcome failed(Object response, String providerName, String message,
                              EwayBillProvider.FailureKind kind) {
            EwayBillAttemptOutcome outcome = switch (kind) {
                case UNKNOWN -> EwayBillAttemptOutcome.UNKNOWN;
                case UNAVAILABLE -> EwayBillAttemptOutcome.UNAVAILABLE;
                case ACCOUNT -> EwayBillAttemptOutcome.ACCOUNT;
                case REJECTED -> EwayBillAttemptOutcome.REJECTED;
            };
            return new Outcome(outcome, response, providerName, message, null, null, null, null, false);
        }

        /** Not known whether it went through, and no way to find out by itself. */
        static Outcome forAPerson(String message) {
            return new Outcome(EwayBillAttemptOutcome.UNKNOWN, null, null, message, null, null, null, null, true);
        }

        static Outcome error(Object response, String message) {
            return new Outcome(EwayBillAttemptOutcome.ERROR, response, null, message, null, null, null, null, false);
        }
    }

    // ------------------------------------------------------------------ helpers

    private EwayBill load(UUID companyId, UUID billId) {
        return repository.findByIdWithinCompany(billId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, billId));
    }

    /** From the bill's own snapshot, so a retry sends exactly what was prepared. */
    EwayBillProvider.PartARequest toPartARequest(EwayBill bill, UUID companyId) {
        List<EwayBillProvider.Line> lines = itemRepository.findAllByEwayBillIdWithinCompany(bill.getId(), companyId)
                .stream()
                .map(i -> new EwayBillProvider.Line(i.getProductName(), i.getHsnCode(), i.getQuantity(),
                        i.getQuantityUnit() == null ? null : i.getQuantityUnit().name(), i.getTaxableValue(),
                        i.getCgstRate(), i.getSgstRate(), i.getIgstRate(), i.getCessRate()))
                .toList();
        return new EwayBillProvider.PartARequest(bill.getInvoiceNumber(), bill.getInvoiceDate(),
                bill.getInvoiceValue(), bill.getDocumentType() == null ? null : bill.getDocumentType().name(),
                bill.getDocumentNumber(), bill.getDocumentDate(),
                bill.getConsignorGstin(), bill.getConsignorName(), bill.getConsignorAddress(), bill.getConsignorPincode(),
                bill.getConsigneeGstin(), bill.getConsigneeName(), bill.getConsigneeAddress(), bill.getConsigneePincode(),
                bill.getProductDescription(),
                nameOf(bill.getSupplyType()), nameOf(bill.getSubSupplyType()), nameOf(bill.getTransactionType()),
                bill.getConsignorTradeName(), bill.getConsignorPlace(), bill.getConsignorStateCode(),
                bill.getConsigneeTradeName(), bill.getConsigneePlace(), bill.getConsigneeStateCode(),
                bill.getTaxableValue(), bill.getCgstAmount(), bill.getSgstAmount(),
                bill.getIgstAmount(), bill.getCessAmount(),
                bill.getDistance(), lines);
    }

    private static String nameOf(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String firstNonBlank(String a, String b) {
        return !isBlank(a) ? a : (isBlank(b) ? null : b);
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
