package com.courier.modules.manifest.application;

import com.courier.modules.communication.application.CommunicationConfigJson;
import com.courier.modules.communication.application.CommunicationSettingService;
import com.courier.modules.communication.application.provider.ProviderSendException;
import com.courier.modules.communication.application.provider.SmsProvider;
import com.courier.modules.communication.domain.CommunicationChannel;
import com.courier.modules.communication.domain.CommunicationSetting;
import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.User;
import com.courier.modules.ewaybill.application.EwayBillService;
import com.courier.modules.manifest.application.command.CreateManifestCommand;
import com.courier.modules.manifest.application.command.UpdateManifestCommand;
import com.courier.modules.manifest.domain.BranchDirectoryPort;
import com.courier.modules.manifest.domain.DeliveryMode;
import com.courier.modules.manifest.domain.HubOutScanRecordPort;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestCriteria;
import com.courier.modules.manifest.domain.ManifestNumberGenerator;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.manifest.domain.ManifestShipmentAggregate;
import com.courier.modules.manifest.domain.ManifestSpecifications;
import com.courier.modules.manifest.domain.ManifestStatus;
import com.courier.modules.manifest.domain.ManifestSummaryStats;
import com.courier.modules.manifest.domain.Vehicle;
import com.courier.shared.activity.application.ActivityContext;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.FlowType;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.SecurityUtils;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Orchestrates both directions Shipment Movement needs from a manifest: creating one
 * (attaching shipments, each of which only {@code modules.shipment} can validate and
 * mutate) and dispatching one (assigning the vehicle/driver, then moving the manifest's
 * own {@code MANIFEST_CREATED} shipments to {@code DISPATCHED}). Manifest is the only module that
 * calls the other — see {@code ShipmentService}'s own "Shipment Movement" section header
 * for why that one-directional arrow was chosen over the reverse: a two-way Spring bean
 * dependency between the two modules' services would be a circular-dependency startup
 * failure, not just an architectural smell.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ManifestServiceImpl implements ManifestService {

    private static final String ENTITY = "Manifest";
    private static final String WRITERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.OPERATOR + "')";
    private static final String READERS = "isAuthenticated()";

    private static final int NUMBER_ATTEMPTS = 5;
    private static final int DEFAULT_OTP_EXPIRY_MINUTES = 5;
    private static final SecureRandom OTP_RANDOM = new SecureRandom();

    private final ManifestRepository manifestRepository;
    private final ShipmentService shipmentService;
    private final VehicleService vehicleService;
    private final UserService userService;
    private final AuditService auditService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.courier.shared.activity.application.EntityActivityRecorder activity;

    private void trail(UUID manifestId, String action, String description, Map<String, Object> oldValue,
                       Map<String, Object> newValue) {
        if (activity != null) {
            activity.record(com.courier.shared.activity.application.EntityActivityRecorder.MANIFEST, manifestId,
                    action, description, oldValue, newValue);
        }
    }
    private final EwayBillService ewayBillService;
    private final CompanySettingsService companySettingsService;
    private final CommunicationSettingService communicationSettingService;
    private final SmsProvider smsProvider;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper;
    private final BranchDirectoryPort branchDirectory;
    private final HubOutScanRecordPort hubOutScanRecord;

    private void requireCpMayTransferDirect(UUID bookingBranchId, UUID deliveryBranchId, UUID companyId) {
        var source = branchDirectory.findBranch(bookingBranchId, companyId).orElse(null);
        if (source == null || !"CP".equals(source.branchType())) {
            return;
        }
        if (!source.directTransferAllowed()) {
            throw new BusinessRuleException(
                    "This channel partner can only send to a hub. Ask an admin to approve direct transfer.");
        }
        boolean toCp = deliveryBranchId != null
                && branchDirectory.findBranch(deliveryBranchId, companyId)
                        .map(b -> "CP".equals(b.branchType())).orElse(false);
        if (!toCp) {
            throw new BusinessRuleException("A channel partner with direct transfer can only send to another channel partner.");
        }
    }

    @Override
    @Transactional
    // Narrower than WRITERS: create/list/dispatch are the three methods the Menu +
    // Permission Management example names (Manifest -> Create Manifest/Manifest
    // List/Dispatch), retrofit onto the permission catalogue. removeShipment/
    // summaryStats stay on the class's coarser role-tier constants.
    @PreAuthorize("hasAuthority('MANIFEST_CREATE')")
    public Manifest create(CreateManifestCommand command) {
        UUID companyId = requireCompany();

        DeliveryMode deliveryMode = command.deliveryMode() == null ? DeliveryMode.BRANCH_DELIVERY : command.deliveryMode();
        if (command.bookingBranchId() == null) {
            throw new BusinessRuleException("A manifest needs a booking branch.");
        }
        if (command.pickupToHub()) {
            return createPickupToHub(command, companyId);
        }
        if (deliveryMode == DeliveryMode.BRANCH_DELIVERY && command.deliveryBranchId() == null) {
            throw new BusinessRuleException("A manifest needs both a booking branch and a delivery branch.");
        }
        if (deliveryMode == DeliveryMode.DIRECT_COMPANY_DELIVERY && command.deliveryBranchId() != null) {
            throw new BusinessRuleException("Direct Company Delivery does not use a delivery branch.");
        }
        if (command.shipmentIds() == null || command.shipmentIds().isEmpty()) {
            throw new BusinessRuleException("A manifest needs at least one shipment.");
        }
        List<UUID> outScanIds = command.outScannedShipmentIds() == null ? List.of()
                : command.outScannedShipmentIds().stream().distinct().toList();
        if (!outScanIds.isEmpty()) {
            if (!new HashSet<>(command.shipmentIds()).containsAll(outScanIds)) {
                throw new BusinessRuleException("Out-scanned shipments must be on this manifest.");
            }
            boolean mayOutScan = SecurityContextHolder.getContext()
                    .getAuthentication().getAuthorities().stream()
                    .anyMatch(a -> "HUB_OUT_SCAN".equals(a.getAuthority()));
            if (!mayOutScan) {
                throw new AccessDeniedException(
                        "Hub Out Scan permission is needed to out-scan while creating.");
            }
        }
        FlowType flowType = command.flowType() == null ? FlowType.STANDARD : command.flowType();
        if (flowType == FlowType.MSRTC) {
            // MSRTC only ever moves branch to branch: a real delivery branch, no hub stop,
            // no Direct Company Delivery.
            if (deliveryMode != DeliveryMode.BRANCH_DELIVERY || command.hubTransfer()) {
                throw new BusinessRuleException("An MSRTC manifest goes branch to branch only.");
            }
            if (command.bookingBranchId().equals(command.deliveryBranchId())) {
                throw new BusinessRuleException("The delivery branch must be a different branch from the booking branch.");
            }
        }
        // STANDARD and MSRTC shipments never share a manifest, in either direction.
        shipmentService.requireFlowType(command.shipmentIds(), flowType);
        if (command.hubTransfer()) {
            if (deliveryMode != DeliveryMode.BRANCH_DELIVERY) {
                throw new BusinessRuleException("A hub Manifest Creation cannot use Direct Company Delivery.");
            }
            boolean toHub = branchDirectory.findBranch(command.deliveryBranchId(), companyId)
                    .map(branch -> "HUB".equals(branch.branchType()))
                    .orElse(false);
            if (!toHub) {
                throw new BusinessRuleException("The selected branch is not a hub.");
            }
        }

        // A Channel Partner may only send to a hub; CP -> CP direct delivery needs the admin's
        // per-branch approval, and then only to another CP.
        if (flowType == FlowType.STANDARD && !command.hubTransfer()) {
            requireCpMayTransferDirect(command.bookingBranchId(), command.deliveryBranchId(), companyId);
        }
        requireActiveVehicle(command.vehicleId());

        Manifest manifest = Manifest.builder()
                .manifestNumber(nextManifestNumber(companyId))
                .bookingBranchId(command.bookingBranchId())
                .deliveryBranchId(command.deliveryBranchId())
                .deliveryMode(deliveryMode)
                .flowType(flowType)
                .destinationCity(command.destinationCity())
                .remarks(command.remarks())
                .driverName(trimToNull(command.driverName()))
                .driverMobile(trimToNull(command.driverMobile()))
                .vehicleId(command.vehicleId())
                .hireCharge(command.hireCharge())
                .build();
        Manifest saved = manifestRepository.save(manifest);

        Map<UUID, Integer> packagesByShipment = new LinkedHashMap<>();
        for (UUID shipmentId : command.shipmentIds()) {
            Shipment attached;
            if (command.hubTransfer()) {
                attached = shipmentService.attachToManifest(shipmentId, saved.getId(), command.bookingBranchId(),
                        command.deliveryBranchId(), command.destinationCity(), true);
            } else {
                attached = shipmentService.attachToManifest(shipmentId, saved.getId(),
                        command.bookingBranchId(), command.deliveryBranchId(), command.destinationCity());
            }
            packagesByShipment.put(shipmentId, attached == null ? null : attached.getNumberOfPackages());
        }

        if (!outScanIds.isEmpty()) {
            Map<UUID, Integer> outScanned = new LinkedHashMap<>();
            outScanIds.forEach(id -> outScanned.put(id, packagesByShipment.get(id)));
            hubOutScanRecord.record(saved.getId(), saved.getManifestNumber(), command.bookingBranchId(),
                    outScanned, SecurityUtils.requireCurrentUser().userId());
        }

        log.info("Manifest {} ({}) created in company {} with {} shipment(s) by {}",
                saved.getManifestNumber(), saved.getId(), companyId, command.shipmentIds().size(),
                currentActor());
        trail(saved.getId(), "MANIFEST_CREATED", "Manifest " + saved.getManifestNumber() + " created with "
                + command.shipmentIds().size() + " shipment(s)", null,
                Map.of("manifestNumber", saved.getManifestNumber(), "shipmentCount", command.shipmentIds().size(),
                        "bookingBranchId", String.valueOf(saved.getBookingBranchId()),
                        "deliveryBranchId", String.valueOf(saved.getDeliveryBranchId()),
                        "deliveryMode", String.valueOf(saved.getDeliveryMode()),
                        "hubTransfer", String.valueOf(command.hubTransfer())));
        auditService.record(AuditAction.MANIFEST_CREATED, ENTITY, saved.getId(),
                Map.of("manifestNumber", saved.getManifestNumber(),
                        "shipmentCount", command.shipmentIds().size()));

        return saved;
    }

    /**
     * "Pickup to my hub": the hub's own customer-booked parcels, customer to that same hub. Always
     * branch delivery and STANDARD flow; vehicle and driver optional. Leaves at once — there is no
     * hub out-scan (the parcels were never at the hub) and no separate dispatch step.
     */
    private Manifest createPickupToHub(CreateManifestCommand command, UUID companyId) {
        UUID hubId = command.bookingBranchId();
        if (!hubId.equals(command.deliveryBranchId())) {
            throw new BusinessRuleException("A pickup manifest goes from a hub to the same hub.");
        }
        if (command.shipmentIds() == null || command.shipmentIds().isEmpty()) {
            throw new BusinessRuleException("A manifest needs at least one shipment.");
        }
        boolean isHub = branchDirectory.findBranch(hubId, companyId)
                .map(branch -> "HUB".equals(branch.branchType()))
                .orElse(false);
        if (!isHub) {
            throw new BusinessRuleException("Pickup to my hub needs a hub.");
        }
        if (command.flowType() != null && command.flowType() != FlowType.STANDARD) {
            throw new BusinessRuleException("A pickup manifest is for standard parcels only.");
        }
        requireCallerOwnHub(hubId);
        shipmentService.requireFlowType(command.shipmentIds(), FlowType.STANDARD);
        requireActiveVehicle(command.vehicleId());

        Manifest manifest = Manifest.builder()
                .manifestNumber(nextManifestNumber(companyId))
                .bookingBranchId(hubId)
                .deliveryBranchId(hubId)
                .deliveryMode(DeliveryMode.BRANCH_DELIVERY)
                .flowType(FlowType.STANDARD)
                .pickupToHub(true)
                .remarks(command.remarks())
                .driverName(trimToNull(command.driverName()))
                .driverMobile(trimToNull(command.driverMobile()))
                .vehicleId(command.vehicleId())
                .hireCharge(command.hireCharge())
                .build();
        Manifest saved = manifestRepository.save(manifest);

        List<UUID> shipmentIds = command.shipmentIds().stream().distinct().toList();
        Set<String> customers = new LinkedHashSet<>();
        for (UUID shipmentId : shipmentIds) {
            Shipment attached = shipmentService.attachToPickupManifest(shipmentId, saved.getId(), hubId,
                    saved.getManifestNumber());
            String customer = attached == null ? null : shipmentService.customerName(attached);
            if (customer != null && !customer.isBlank()) {
                customers.add(customer.trim());
            }
        }
        saved.setPickupFromName(cut(String.join(", ", customers), 500));

        saved.dispatchPickup(Instant.now());
        saved = manifestRepository.save(saved);
        shipmentService.transitionToDispatched(shipmentIds, saved.getId(), saved.getVehicleId(), hubId);

        log.info("Pickup manifest {} ({}) created and dispatched in company {} with {} shipment(s) by {}",
                saved.getManifestNumber(), saved.getId(), companyId, shipmentIds.size(), currentActor());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("manifestNumber", saved.getManifestNumber());
        details.put("shipmentCount", shipmentIds.size());
        details.put("hubId", String.valueOf(hubId));
        details.put("pickupToHub", "true");
        details.put("from", String.valueOf(saved.getPickupFromName()));
        trail(saved.getId(), "MANIFEST_CREATED", "Pickup manifest " + saved.getManifestNumber()
                + " created and dispatched with " + shipmentIds.size() + " shipment(s)", null, details);
        auditService.record(AuditAction.MANIFEST_CREATED, ENTITY, saved.getId(),
                Map.of("manifestNumber", saved.getManifestNumber(), "shipmentCount", shipmentIds.size(),
                        "pickupToHub", true));
        return saved;
    }

    /** A company/platform admin may act for any hub; everyone else only for the hub they work at. */
    private void requireCallerOwnHub(UUID hubId) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return;
        }
        var me = userService.getCurrent();
        // Some users are assigned a hub only, with no branch.
        UUID own = me.getBranchId() != null ? me.getBranchId() : me.getHubId();
        if (!hubId.equals(own)) {
            throw new BusinessRuleException("You can only make a pickup manifest for your own hub.");
        }
    }

    private static String cut(String value, int max) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('MANIFEST_READ') or hasAuthority('MANIFEST_DISPATCH')")
    public List<EwayBillWarning> ewayBillWarnings(UUID manifestId) {
        loadOrThrow(manifestId, requireCompany());
        List<Shipment> required = shipmentService.findManifestCreatedShipments(manifestId).stream()
                .filter(Shipment::isEwayBillRequired).toList();
        Map<UUID, EwayBillService.EwayBillSnapshot> bills = ewayBillService.findLatestForShipments(
                required.stream().map(Shipment::getId).toList());
        List<EwayBillWarning> warnings = new java.util.ArrayList<>();
        for (Shipment shipment : required) {
            String reason = whyNotValid(bills.get(shipment.getId()));
            if (reason != null) {
                warnings.add(new EwayBillWarning(shipment.getShipmentNumber(), reason));
            }
        }
        return warnings;
    }

    private static String whyNotValid(EwayBillService.EwayBillSnapshot bill) {
        if (bill == null || bill.ewayBillNumber() == null || bill.ewayBillNumber().isBlank()) {
            return "No E-Way Bill number";
        }
        if (bill.testBill()) {
            return "Only a test E-Way Bill";
        }
        if ("CANCELLED".equals(bill.status())) {
            return "E-Way Bill is cancelled";
        }
        boolean expired = "EXPIRED".equals(bill.status())
                || (bill.validUntil() != null && bill.validUntil().isBefore(Instant.now()));
        return expired ? "E-Way Bill has expired" : null;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('MANIFEST_READ') or hasAuthority('MANIFEST_CREATE')")
    public int outScannedCount(UUID manifestId) {
        return hubOutScanRecord.countScanned(requireCompany(), manifestId);
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('MANIFEST_CREATE')")
    public Manifest update(UUID id, UpdateManifestCommand command) {
        UUID companyId = requireCompany();
        Manifest manifest = loadOrThrow(id, companyId);
        if (manifest.getStatus() != ManifestStatus.CREATED) {
            throw new BusinessRuleException("Manifest %s is %s and can no longer be edited."
                    .formatted(manifest.getManifestNumber(), manifest.getStatus()));
        }
        if (command.expectedVersion() != null && !command.expectedVersion().equals(manifest.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Manifest.class, id);
        }
        if (manifest.getFlowType() != FlowType.STANDARD
                || manifest.getDeliveryMode() != DeliveryMode.BRANCH_DELIVERY) {
            throw new BusinessRuleException("Only a manifest to a branch, hub or vendor can be edited.");
        }
        UUID destination = command.deliveryBranchId();
        if (destination == null) {
            throw new BusinessRuleException("Choose a branch or a vendor.");
        }
        if (destination.equals(manifest.getBookingBranchId())) {
            throw new BusinessRuleException("A manifest cannot go to the branch it starts from.");
        }
        Set<UUID> wanted = new LinkedHashSet<>(command.shipmentIds() == null ? List.of() : command.shipmentIds());
        if (wanted.isEmpty()) {
            throw new BusinessRuleException("A manifest needs at least one shipment.");
        }
        var destinationBranch = branchDirectory.findBranch(destination, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Branch", destination));
        boolean toHub = "HUB".equals(destinationBranch.branchType());
        boolean rerouted = !destination.equals(manifest.getDeliveryBranchId());
        if (rerouted && !toHub) {
            requireCpMayTransferDirect(manifest.getBookingBranchId(), destination, companyId);
        }
        requireActiveVehicle(command.vehicleId());

        Set<UUID> current = shipmentService.findManifestCreatedShipments(id).stream()
                .map(Shipment::getId).collect(Collectors.toCollection(LinkedHashSet::new));
        // A new destination takes every shipment off and puts it back on, so each one passes the
        // same lane check a new manifest applies.
        List<UUID> detach = current.stream().filter(s -> rerouted || !wanted.contains(s)).toList();
        List<UUID> attach = wanted.stream().filter(s -> rerouted || !current.contains(s)).toList();
        shipmentService.requireFlowType(attach, FlowType.STANDARD);
        detach.forEach(s -> shipmentService.detachFromManifest(s, id));

        Map<String, Object> before = editableState(manifest, current.size());
        if (rerouted) {
            manifest.setDeliveryBranchId(destination);
            // The city a manifest was made for belongs to its old destination.
            manifest.setDestinationCity(null);
        }
        manifest.setDriverName(trimToNull(command.driverName()));
        manifest.setDriverMobile(trimToNull(command.driverMobile()));
        manifest.setVehicleId(command.vehicleId());
        manifest.setHireCharge(command.hireCharge());
        if (command.bagCount() != null) {
            manifest.setBagCount(command.bagCount());
        }
        attach.forEach(s -> shipmentService.attachToManifest(s, id, manifest.getBookingBranchId(), destination,
                manifest.getDestinationCity(), toHub));
        // Moves the version on even when only the shipments changed: the request carries the whole
        // list, so a second person saving an older copy would otherwise undo this edit.
        manifest.setUpdatedAt(Instant.now());
        Manifest saved = manifestRepository.save(manifest);

        Map<String, Object> after = editableState(saved, wanted.size());
        log.info("Manifest {} ({}) edited in company {} by {}", saved.getManifestNumber(), id, companyId,
                currentActor());
        trail(id, "MANIFEST_UPDATED", "Manifest " + saved.getManifestNumber() + " edited", before, after);
        auditService.record(AuditAction.MANIFEST_UPDATED, ENTITY, id, after);
        return saved;
    }

    private static Map<String, Object> editableState(Manifest m, int shipmentCount) {
        Map<String, Object> state = new java.util.LinkedHashMap<>();
        state.put("deliveryBranchId", String.valueOf(m.getDeliveryBranchId()));
        state.put("driverName", String.valueOf(m.getDriverName()));
        state.put("driverMobile", String.valueOf(m.getDriverMobile()));
        state.put("vehicleId", String.valueOf(m.getVehicleId()));
        state.put("hireCharge", String.valueOf(m.getHireCharge()));
        state.put("bagCount", String.valueOf(m.getBagCount()));
        state.put("shipmentCount", shipmentCount);
        return state;
    }

    /** The vehicle, or null when none was named; refuses one that is not active. */
    private Vehicle requireActiveVehicle(UUID vehicleId) {
        if (vehicleId == null) {
            return null;
        }
        Vehicle vehicle = vehicleService.getById(vehicleId);
        if (!vehicle.isActive()) {
            throw new BusinessRuleException(
                    "Vehicle %s is not active.".formatted(vehicle.getVehicleNumber()));
        }
        return vehicle;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('MANIFEST_READ')")
    public Manifest getById(UUID id) {
        return loadOrThrow(id, requireCompany());
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('MANIFEST_READ') or hasAuthority('REPORT_READ')")
    public Page<Manifest> search(ManifestCriteria criteria, Pageable pageable) {
        return manifestRepository.findAll(ManifestSpecifications.matching(criteria).and(ownBranchScope()), pageable);
    }

    /** A branch-bound caller (not a company/platform admin) only sees manifests their own
     *  branch books, or dispatched ones addressed to it — never another branch's manifest creations. */
    private Specification<Manifest> ownBranchScope() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return (root, query, cb) -> cb.conjunction();
        }
        UUID ownBranchId = userService.getCurrent().getBranchId();
        if (ownBranchId == null) {
            return (root, query, cb) -> cb.conjunction();
        }
        // Until dispatch a manifest creation belongs to the branch that created it alone; the
        // receiving branch only gets it once it is on the road (In Scan).
        return (root, query, cb) -> cb.or(cb.equal(root.get("bookingBranchId"), ownBranchId),
                cb.and(cb.equal(root.get("deliveryBranchId"), ownBranchId),
                        cb.notEqual(root.get("status"), ManifestStatus.CREATED)));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public ManifestSummaryStats summaryStats(ManifestCriteria criteria) {
        List<Manifest> matches = manifestRepository.findAll(ManifestSpecifications.matching(criteria));
        // A cancelled manifest carried nothing: its shipments count on the one that replaced it.
        List<Manifest> live = matches.stream().filter(m -> !m.isCancelled()).toList();
        List<UUID> ids = live.stream().map(Manifest::getId).toList();
        ManifestShipmentAggregate aggregate = ManifestShipmentAggregate.of(
                shipmentService.findCarriedByManifestIds(ids).values().stream().flatMap(List::stream).toList());
        BigDecimal totalTripExpenses = live.stream()
                .map(ManifestServiceImpl::tripExpenseTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new ManifestSummaryStats(matches.size(), aggregate.shipmentCount(),
                aggregate.totalWeight(), aggregate.totalPackages(), totalTripExpenses);
    }

    /** Fuel/advance/toll/other are each independently optional — nulls contribute 0
     *  rather than making the whole manifest's total null. */
    private static BigDecimal tripExpenseTotal(Manifest m) {
        return nz(m.getFuelCost()).add(nz(m.getDriverAdvance()))
                .add(nz(m.getTollAmount())).add(nz(m.getOtherAmount()));
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('MANIFEST_DISPATCH')")
    public Manifest dispatch(UUID id, UUID vehicleId, UUID driverUserId, String driverName, String driverMobile,
            Instant departureTime, BigDecimal fuelCost, BigDecimal driverAdvance, BigDecimal tollAmount, BigDecimal otherAmount,
            BigDecimal hireCharge) {
        UUID companyId = requireCompany();
        Manifest manifest = loadOrThrow(id, companyId);

        if (manifest.isDispatched()) {
            throw new BusinessRuleException(
                    "Manifest %s has already been dispatched.".formatted(manifest.getManifestNumber()));
        }

        List<Shipment> readyShipments = shipmentService.findManifestCreatedShipments(manifest.getId());
        if (readyShipments.isEmpty()) {
            throw new BusinessRuleException(
                    "Manifest %s has no shipment to dispatch.".formatted(manifest.getManifestNumber()));
        }

        // Hub Operations: a hub manifest used to need every package out-scanned before it could
        // leave. Dropped 2027-01-02 on the owner's request (hub Create & Dispatch): hubs dispatch
        // like any branch. Out-scans are still recorded when made, just no longer required.

        if (vehicleId == null) {
            throw new BusinessRuleException("Vehicle is required.");
        }
        Vehicle vehicle = requireActiveVehicle(vehicleId);
        // A driver is any real user of this company — see the module doc for why no
        // company role currently models "driver" cleanly enough to restrict further.
        String name = driverName == null ? null : driverName.trim();
        String mobile = driverMobile == null ? null : driverMobile.trim();
        if (driverUserId != null) {
            userService.getById(driverUserId);
        } else if (name == null || name.isEmpty()) {
            throw new BusinessRuleException("Driver name is required.");
        }

        String statusBefore = manifest.getStatus().name();
        manifest.dispatch(vehicleId, driverUserId, name, mobile, departureTime, fuelCost, driverAdvance, tollAmount, otherAmount, hireCharge);
        Manifest saved = manifestRepository.save(manifest);

        ActivityContext.recordChange("Manifest", "Dispatch",
                "Dispatched manifest %s with vehicle %s".formatted(saved.getManifestNumber(), vehicleId),
                "Manifest", saved.getId().toString(),
                Map.of("status", statusBefore),
                Map.of("status", saved.getStatus().name(), "vehicleId", String.valueOf(vehicleId),
                        "driverUserId", String.valueOf(driverUserId),
                        "driverName", String.valueOf(name), "driverMobile", String.valueOf(mobile)));

        Map<String, Object> dispatchDetails = new java.util.LinkedHashMap<>();
        dispatchDetails.put("status", saved.getStatus().name());
        dispatchDetails.put("vehicleId", String.valueOf(vehicleId));
        dispatchDetails.put("driverName", String.valueOf(name));
        dispatchDetails.put("driverMobile", String.valueOf(mobile));
        dispatchDetails.put("departureTime", String.valueOf(departureTime));
        dispatchDetails.put("fuelCost", fuelCost);
        dispatchDetails.put("driverAdvance", driverAdvance);
        dispatchDetails.put("tollAmount", tollAmount);
        dispatchDetails.put("hireCharge", hireCharge);
        dispatchDetails.put("otherAmount", otherAmount);
        dispatchDetails.put("shipmentCount", readyShipments.size());
        trail(saved.getId(), "MANIFEST_DISPATCHED", "Manifest " + saved.getManifestNumber() + " dispatched",
                Map.of("status", statusBefore), dispatchDetails);

        List<UUID> dispatchedShipmentIds = readyShipments.stream().map(Shipment::getId).toList();
        shipmentService.transitionToDispatched(
                dispatchedShipmentIds, saved.getId(), vehicleId, saved.getBookingBranchId());

        // Direct Company Delivery has no delivery branch to receive the shipment — the
        // company vehicle/driver just assigned above takes it the rest of the way itself,
        // so it goes straight from DISPATCHED to IN_SCAN (ready for Out For Delivery) here
        // rather than waiting for a real branch's own in-scan that will never happen. No
        // wallet/commission event fires from this — see ShipmentServiceImpl.deliver for
        // where a Direct Company Delivery shipment's own commission is credited instead.
        if (saved.getDeliveryMode() == DeliveryMode.DIRECT_COMPANY_DELIVERY) {
            shipmentService.markPickedUpForDirectDelivery(dispatchedShipmentIds);
        }

        // Part-B: vehicle details are now available, so every shipment on this manifest
        // that has an E-Way Bill gets its transport details completed, now or as soon as
        // the bill has its number. Defensively wrapped even though EwayBillServiceImpl itself never
        // throws for a provider-side reason — a manifest dispatch must never fail
        // because of an E-Way Bill provider outage.
        try {
            ewayBillService.triggerPartBForShipments(dispatchedShipmentIds, new EwayBillService.DispatchDetails(
                    vehicle.getVehicleNumber(), "ROAD", saved.getBookingBranchId()));
        } catch (Exception e) {
            log.error("E-Way Bill Part-B trigger failed for manifest {} ({}) in company {}: {}",
                    saved.getManifestNumber(), saved.getId(), companyId, e.getMessage());
        }

        log.info("Manifest {} ({}) dispatched in company {} with vehicle {} by {}",
                saved.getManifestNumber(), saved.getId(), companyId, vehicleId, currentActor());

        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('MANIFEST_DISPATCH')")
    public DispatchOtpIssued requestDispatchOtp(UUID manifestId, UUID driverUserId) {
        UUID companyId = requireCompany();
        Manifest manifest = loadOrThrow(manifestId, companyId);
        // Same "any real user of this company" driver check dispatch() itself uses.
        User driver = userService.getById(driverUserId);
        String mobile = driver.getMobile();
        if (mobile == null || mobile.isBlank()) {
            throw new BusinessRuleException(
                    "%s has no mobile number on file — add one before requesting an OTP."
                            .formatted(driver.effectiveDisplayName()));
        }

        int expiryMinutes = Optional.ofNullable(companySettingsService.get().getOtpExpiryMinutes())
                .orElse(DEFAULT_OTP_EXPIRY_MINUTES);
        String otp = generateOtp();
        manifest.issueDispatchOtp(driverUserId, passwordEncoder.encode(otp),
                Instant.now().plus(expiryMinutes, ChronoUnit.MINUTES));
        manifestRepository.save(manifest);

        sendOtpSms(companyId, mobile, otp, expiryMinutes);

        log.info("Dispatch OTP issued for manifest {} ({}) driver {} in company {} by {}",
                manifest.getManifestNumber(), manifestId, driverUserId, companyId, currentActor());

        return new DispatchOtpIssued(maskMobile(mobile), expiryMinutes);
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('MANIFEST_DISPATCH')")
    public void verifyDispatchOtp(UUID manifestId, UUID driverUserId, String otp) {
        UUID companyId = requireCompany();
        Manifest manifest = loadOrThrow(manifestId, companyId);
        boolean codeMatched = manifest.getDispatchOtpHash() != null
                && otp != null && passwordEncoder.matches(otp.trim(), manifest.getDispatchOtpHash());
        manifest.registerOtpVerificationAttempt(driverUserId, codeMatched);
        manifestRepository.save(manifest);

        log.info("Dispatch OTP verified for manifest {} ({}) driver {} in company {} by {}",
                manifest.getManifestNumber(), manifestId, driverUserId, companyId, currentActor());
    }

    /** Sends the raw OTP over the company's configured SMS channel (Communication
     *  Center) — the same {@code SmsProvider} bean {@code CommunicationSendServiceImpl}
     *  uses for shipment-event SMS, bypassing its template/log/retry machinery since an
     *  OTP must be generated, sent and confirmed synchronously within one request rather
     *  than queued. Falls back to log-only credentials (accepted by {@code
     *  LogOnlySmsProvider} regardless) when the company hasn't configured SMS at all —
     *  the same "log instead of a real send" gap every other unwired notification in this
     *  project already has. */
    private void sendOtpSms(UUID companyId, String mobile, String otp, int expiryMinutes) {
        Optional<CommunicationSetting> setting =
                communicationSettingService.findEnabled(companyId, CommunicationChannel.SMS);
        SmsProvider.SmsCredentials credentials = setting.map(s -> {
            Map<String, String> config = CommunicationConfigJson.read(objectMapper, s.getConfigJson());
            return new SmsProvider.SmsCredentials(s.getProvider(), config.get("apiUrl"), s.getSecret(),
                    config.get("senderId"));
        }).orElseGet(() -> new SmsProvider.SmsCredentials(null, null, null, null));

        String body = "Your OTP to dispatch this trip is %s. Valid for %d minute(s). Do not share it with anyone."
                .formatted(otp, expiryMinutes);
        try {
            smsProvider.send(new SmsProvider.SmsMessage(mobile, body), credentials);
        } catch (ProviderSendException e) {
            throw new BusinessRuleException("Could not send the OTP SMS: " + e.getMessage());
        }
    }

    private static String generateOtp() {
        return String.valueOf(1000 + OTP_RANDOM.nextInt(9000));
    }

    private static String maskMobile(String mobile) {
        return mobile.length() < 4 ? "****" : "*".repeat(mobile.length() - 4) + mobile.substring(mobile.length() - 4);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_CREATE')")
    public void removeShipment(UUID manifestId, UUID shipmentId) {
        UUID companyId = requireCompany();
        Manifest manifest = loadOrThrow(manifestId, companyId);

        if (manifest.isDispatched()) {
            throw new BusinessRuleException(
                    "Manifest %s has already been dispatched.".formatted(manifest.getManifestNumber()));
        }

        shipmentService.detachFromManifest(shipmentId, manifestId);

        log.info("Shipment {} removed from manifest {} ({}) in company {} by {}",
                shipmentId, manifest.getManifestNumber(), manifestId, companyId, currentActor());
        trail(manifestId, "MANIFEST_SHIPMENT_REMOVED", "Shipment removed from manifest " + manifest.getManifestNumber(),
                Map.of("shipmentId", shipmentId.toString()), null);
        auditService.record(AuditAction.MANIFEST_SHIPMENT_REMOVED, ENTITY, manifestId,
                Map.of("shipmentId", shipmentId.toString()));
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('MANIFEST_CREATE')")
    public void delete(UUID manifestId) {
        UUID companyId = requireCompany();
        Manifest manifest = loadOrThrow(manifestId, companyId);
        if (manifest.getStatus() != ManifestStatus.CREATED) {
            throw new BusinessRuleException(
                    "Manifest %s can no longer be deleted: it is %s.".formatted(manifest.getManifestNumber(),
                            manifest.getStatus().name().toLowerCase()));
        }
        List<Shipment> onIt = shipmentService.findManifestCreatedShipments(manifestId);
        onIt.forEach(s -> shipmentService.detachFromManifest(s.getId(), manifestId));
        manifest.cancel();
        manifestRepository.save(manifest);
        log.info("Manifest {} ({}) deleted in company {} by {}: {} shipment(s) taken off",
                manifest.getManifestNumber(), manifestId, companyId, currentActor(), onIt.size());
        trail(manifestId, "MANIFEST_CANCELLED", "Manifest " + manifest.getManifestNumber() + " deleted",
                Map.of("status", "ACTIVE"), Map.of("status", "CANCELLED"));
        auditService.record(AuditAction.MANIFEST_CANCELLED, ENTITY, manifestId,
                Map.of("reason", "Deleted before dispatch", "shipments", onIt.size()));
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public Manifest cancelDispatched(UUID manifestId, String reason) {
        UUID companyId = requireCompany();
        if (reason == null || reason.isBlank()) {
            throw new BusinessRuleException("A reason is required to cancel a dispatched manifest.");
        }
        String why = reason.trim();
        // Locked against an in-scan completing it at the same moment; each shipment's own version
        // check stops one that is being received right now.
        Manifest manifest = manifestRepository.findByIdForUpdate(manifestId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, manifestId));
        List<Shipment> carried = shipmentService.findCarriedByManifestIds(List.of(manifestId))
                .getOrDefault(manifestId, List.of());
        if (manifest.getStatus() == ManifestStatus.DISPATCHED) {
            requireAllInTransit(manifest, carried);
            List<String> partly = shipmentService.partlyReceivedOn(manifestId);
            if (!partly.isEmpty()) {
                throw new BusinessRuleException("Manifest %s can no longer be cancelled: some packages already received — %s."
                        .formatted(manifest.getManifestNumber(), String.join(", ", partly)));
            }
        }
        manifest.cancelDispatched();

        carried.forEach(s -> shipmentService.undoDispatch(s.getId(), manifestId, why));
        Manifest saved = manifestRepository.save(manifest);
        log.info("Dispatched manifest {} ({}) cancelled in company {} by {}: {} shipment(s) taken back",
                saved.getManifestNumber(), manifestId, companyId, currentActor(), carried.size());
        trail(manifestId, "MANIFEST_CANCELLED", "Manifest " + saved.getManifestNumber()
                + " cancelled after dispatch: " + why, Map.of("status", "DISPATCHED"),
                Map.of("status", "CANCELLED", "reason", why, "shipments", carried.size()));
        auditService.record(AuditAction.MANIFEST_CANCELLED, ENTITY, manifestId,
                Map.of("reason", why, "afterDispatch", true, "shipments", carried.size()));
        return saved;
    }

    private static void requireAllInTransit(Manifest manifest, List<Shipment> carried) {
        List<String> gone = carried.stream()
                .filter(s -> s.getStatus() != com.courier.modules.shipment.domain.ShipmentStatus.DISPATCHED
                        || !manifest.getId().equals(s.getManifestId()))
                .map(Shipment::getShipmentNumber).toList();
        if (!gone.isEmpty()) {
            throw new BusinessRuleException("Manifest %s can no longer be cancelled: already received or moved on — %s."
                    .formatted(manifest.getManifestNumber(), String.join(", ", gone)));
        }
    }

    @Override
    @Transactional
    public void cancelIfEmpty(UUID manifestId) {
        UUID companyId = requireCompany();
        Manifest manifest = loadOrThrow(manifestId, companyId);
        if (manifest.getStatus() != ManifestStatus.CREATED) {
            return;
        }
        boolean hasLiveShipment = shipmentService.findByManifestIds(List.of(manifestId)).stream()
                .anyMatch(s -> s.getStatus() != com.courier.modules.shipment.domain.ShipmentStatus.CANCELLED);
        if (hasLiveShipment) {
            return;
        }
        manifest.cancel();
        manifestRepository.save(manifest);
        log.info("Manifest {} ({}) cancelled in company {}: its last shipment was cancelled",
                manifest.getManifestNumber(), manifestId, companyId);
        trail(manifestId, "MANIFEST_CANCELLED", "Manifest " + manifest.getManifestNumber()
                + " cancelled: its last shipment was cancelled", Map.of("status", "ACTIVE"), Map.of("status", "CANCELLED"));
        auditService.record(AuditAction.MANIFEST_CANCELLED, ENTITY, manifestId,
                Map.of("reason", "Last shipment on the manifest creation was cancelled"));
    }

    @Override
    @Transactional
    public void completeIfReceived(UUID manifestId, Instant receivedAt) {
        UUID companyId = requireCompany();
        // Locked: two in-scans finishing together must complete it once, not twice.
        Manifest manifest = manifestRepository.findByIdForUpdate(manifestId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, manifestId));
        if (manifest.getStatus() != ManifestStatus.DISPATCHED || shipmentService.hasShipmentInTransitOn(manifestId)) {
            return;
        }
        manifest.complete(receivedAt);
        manifestRepository.save(manifest);
        log.info("Manifest {} ({}) completed in company {}: every shipment on it was received",
                manifest.getManifestNumber(), manifestId, companyId);
        trail(manifestId, "MANIFEST_COMPLETED", "Manifest " + manifest.getManifestNumber()
                + " received: every shipment on it was in-scanned", Map.of("status", "DISPATCHED"), Map.of("status", "COMPLETED"));
        auditService.record(AuditAction.MANIFEST_COMPLETED, ENTITY, manifestId,
                Map.of("manifestNumber", manifest.getManifestNumber()));
    }

    private Manifest loadOrThrow(UUID id, UUID companyId) {
        return manifestRepository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    private String nextManifestNumber(UUID companyId) {
        for (int attempt = 0; attempt < NUMBER_ATTEMPTS; attempt++) {
            String candidate = ManifestNumberGenerator.generate();
            if (!manifestRepository.existsByCompanyIdAndManifestNumber(companyId, candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "Could not generate a unique manifest number in " + NUMBER_ATTEMPTS + " attempts");
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Manifests belong to a company."));
    }

    private String currentActor() {
        return com.courier.shared.security.SecurityUtils.getCurrentUser()
                .map(u -> u.email() == null ? u.userId().toString() : u.email())
                .orElse("system");
    }
}
