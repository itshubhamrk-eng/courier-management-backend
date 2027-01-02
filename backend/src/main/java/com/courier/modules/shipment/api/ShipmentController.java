package com.courier.modules.shipment.api;

import com.courier.modules.shipment.api.dto.AddShipmentDocumentRequest;
import com.courier.modules.shipment.api.dto.BulkTrackRequest;
import com.courier.modules.shipment.api.dto.BulkTrackResponse;
import com.courier.modules.shipment.api.dto.BulkTrackRowResponse;
import com.courier.modules.shipment.api.dto.CreateShipmentRequest;
import com.courier.modules.shipment.api.dto.ShipmentChargeResponse;
import com.courier.modules.shipment.api.dto.ShipmentDocumentResponse;
import com.courier.modules.shipment.api.dto.ShipmentImageUploadResponse;
import com.courier.modules.shipment.api.dto.ShipmentItemResponse;
import com.courier.modules.shipment.api.dto.ShipmentResponse;
import com.courier.modules.shipment.api.dto.ShipmentSearchRequest;
import com.courier.modules.shipment.api.dto.ShipmentStatusHistoryResponse;
import com.courier.modules.shipment.api.dto.ShipmentSummaryResponse;
import com.courier.modules.shipment.api.dto.ShipmentSummaryStatsResponse;
import com.courier.modules.shipment.api.dto.UpdateShipmentRequest;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Shipment Booking: the core transaction of the platform. Enforced on
 * {@link ShipmentService}: {@code COMPANY_ADMIN}, {@code BRANCH_MANAGER} and
 * {@code OPERATOR} book, update, cancel and upload documents; every other authenticated
 * user of the company reads. The company is always the caller's, from the JWT.
 *
 * <p>The brief's {@code GET /shipments/{trackingNumber}} is exposed at
 * {@code GET /shipments/track/{trackingNumber}} instead — a bare second
 * {@code /shipments/{x}} route is ambiguous with {@code GET /shipments/{id}} at the Spring
 * MVC routing layer, the same "honest deviation from a literal path" every other module in
 * this project has made when the spec's literal shape did not fit (see, e.g., Branch
 * Wallet's singular path or Master Data's {@code new} before {@code :id}).
 */
@RestController
@RequestMapping("/api/v1/shipments")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Shipment Booking", description = "Book, price, track and cancel shipments")
public class ShipmentController {

    private static final Map<String, String> SORTABLE = Map.ofEntries(
            Map.entry("shipmentNumber", "shipmentNumber"),
            Map.entry("trackingNumber", "trackingNumber"),
            Map.entry("bookingDate", "bookingDate"),
            Map.entry("status", "status"),
            Map.entry("chargeableWeight", "chargeableWeight"),
            Map.entry("createdDate", "createdAt"),
            Map.entry("createdAt", "createdAt"));

    private static final int MAX_PAGE_SIZE = 100;

    private final ShipmentService shipmentService;
    private final com.courier.modules.shipment.application.ShipmentActivityService activityService;
    private final ShipmentMapper mapper;
    private final com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort pincodeCoverage;
    /** Owner's rule 2026-12-31: a TBB shipment's money is shown to Company Admin only. */
    private final com.courier.modules.master.application.TbbChargeVisibility tbbVisibility;

    @PostMapping
    @Operation(summary = "Book a shipment",
            description = "`COMPANY_ADMIN`, `BRANCH_MANAGER` or `OPERATOR`. Validates the "
                    + "sender/receiver/addresses, prices the booking through the Pricing "
                    + "Engine (route, serviceability, rate and weight-slab validation all "
                    + "happen inside that one call), generates the AWB and shipment number, "
                    + "and — for a payment mode that collects at booking — checks the "
                    + "branch wallet can afford it before committing, then debits it once "
                    + "the booking has committed.")
    public ResponseEntity<ApiResponse<ShipmentResponse>> create(
            @Valid @RequestBody CreateShipmentRequest request) {
        Shipment created = shipmentService.create(mapper.toCommand(request));
        return ResponseEntity
                .created(UriComponentsBuilder.fromPath("/api/v1/shipments/{id}")
                        .buildAndExpand(created.getId()).toUri())
                .body(ApiResponse.success(
                        mapper.toResponse(created, shipmentService.getItems(created.getId()),
                                shipmentService.getEwayBill(created.getId()).orElse(null)),
                        "Shipment booked"));
    }

    @PostMapping("/preview")
    @Operation(summary = "Preview a booking's charges",
            description = "Same body and same pricing as `POST /shipments`, but nothing is saved: no AWB, "
                    + "no shipment number, no wallet debit. Returns weights, the District Level Freight "
                    + "match and the full charge breakup with the net amount the booking would have. "
                    + "Booking validations still apply; the E-Way Bill data requirement does not "
                    + "(`ewayBillRequired` says whether it will be needed). `SHIPMENT_CREATE`.")
    public ApiResponse<com.courier.modules.shipment.api.dto.ShipmentPreviewResponse> preview(
            @Valid @RequestBody CreateShipmentRequest request) {
        // Priced exactly as before — the booking still stores this price — but a TBB booking
        // previewed by anyone but Company Admin is answered without the money.
        com.courier.modules.shipment.api.dto.ShipmentPreviewResponse preview =
                mapper.toResponse(shipmentService.preview(mapper.toCommand(request)));
        return ApiResponse.success(tbbVisibility.hides(request.paymentModeId()) ? preview.withChargesHidden() : preview);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.courier.shared.activity.application.EntityActivityRecorder activity;

    /** Who looked at this shipment — one entry per person per 10 minutes, so refreshes do not flood the timeline. */
    private void trackedBy(Shipment shipment, String action, String how) {
        if (activity != null) {
            activity.recordOncePer(java.time.Duration.ofMinutes(10),
                    com.courier.shared.activity.application.EntityActivityRecorder.SHIPMENT, shipment.getId(), action,
                    "Shipment " + shipment.getShipmentNumber() + " " + how, null, shipment.getCompanyId());
        }
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update a shipment",
            description = "Full replacement, only while the shipment is still `BOOKED`. "
                    + "`version` required; a stale value returns 409. Re-prices the "
                    + "booking; does not touch a wallet already debited at booking time.")
    public ApiResponse<ShipmentResponse> update(@PathVariable UUID id,
                                                @Valid @RequestBody UpdateShipmentRequest request) {
        Shipment updated = shipmentService.update(id, mapper.toCommand(request));
        return ApiResponse.success(
                mapper.toResponse(updated, shipmentService.getItems(id),
                        shipmentService.getEwayBill(id).orElse(null)), "Shipment updated");
    }

    @PatchMapping("/{id}/booked-at")
    @Operation(summary = "Change a shipment's Booked at (Hub / Customer)",
            description = "Only while `BOOKED` and on no manifest; Customer only for a hub booking, never MSRTC. "
                    + "Shipment editors and the staff of the booking branch/hub may call it. Same value = no change.")
    public ApiResponse<ShipmentResponse> changeBookedAt(@PathVariable UUID id,
            @Valid @RequestBody com.courier.modules.shipment.api.dto.ChangeBookedAtRequest request) {
        Shipment updated = shipmentService.changeBookedAt(id, request.bookedAt(), request.version());
        return ApiResponse.success(
                mapper.toResponse(updated, shipmentService.getItems(id),
                        shipmentService.getEwayBill(id).orElse(null)), "Booked at updated");
    }

    @GetMapping("/{id}/rate-per-kg/preview")
    @Operation(summary = "Preview a booked shipment's charges at a Rate/KG",
            description = "COMPANY_ADMIN only. Recalculates exactly like the update, saves nothing.")
    public ApiResponse<ShipmentChargeResponse> previewRatePerKg(@PathVariable UUID id,
            @RequestParam(required = false) java.math.BigDecimal ratePerKg,
            @RequestParam(required = false) java.math.BigDecimal actualWeight) {
        return ApiResponse.success(mapper.toResponse(shipmentService.previewRatePerKg(id, ratePerKg, actualWeight)));
    }

    @PutMapping("/{id}/rate-per-kg")
    @Operation(summary = "Set a booked shipment's Rate/KG",
            description = "COMPANY_ADMIN only, any status except CANCELLED. Optional `actualWeight` (kg) re-derives chargeable weight. Recomputes freight, GST, commissions "
                    + "and net amount from the new rate; nothing else changes. `version` required.")
    public ApiResponse<ShipmentChargeResponse> updateRatePerKg(@PathVariable UUID id,
            @Valid @RequestBody com.courier.modules.shipment.api.dto.UpdateRatePerKgRequest request) {
        shipmentService.updateRatePerKg(id, request.version(), request.ratePerKg(), request.actualWeight());
        return ApiResponse.success(mapper.toResponse(shipmentService.getCharges(id)), "Rate/KG updated");
    }

    @GetMapping("/{id}/payment-mode")
    @Operation(summary = "Payment-mode switch options for a shipment",
            description = "COMPANY_ADMIN only. The PAID/TO_PAY targets a BOOKED shipment can move to, "
                    + "the resulting amounts, the booking wallet's balance, and whether it was switched before.")
    public ApiResponse<com.courier.modules.shipment.api.dto.PaymentModeChangeResponse> paymentModeOptions(
            @PathVariable UUID id) {
        return ApiResponse.success(shipmentService.paymentModeChangeOptions(id));
    }

    @PutMapping("/{id}/payment-mode")
    @Operation(summary = "Switch a BOOKED shipment between PAID and TO_PAY",
            description = "COMPANY_ADMIN only, while `BOOKED`. To PAID debits the booking branch's wallet "
                    + "(refused if short); to TO_PAY credits it back. Charges are recalculated. `version` required.")
    public ApiResponse<com.courier.modules.shipment.api.dto.PaymentModeChangeResponse> changePaymentMode(
            @PathVariable UUID id,
            @Valid @RequestBody com.courier.modules.shipment.api.dto.ChangePaymentModeRequest request) {
        shipmentService.changePaymentMode(id, request.version(), request.paymentModeId());
        return ApiResponse.success(shipmentService.paymentModeChangeOptions(id), "Payment mode updated");
    }

    @GetMapping("/{id}")
    @Operation(summary = "Fetch a shipment", description = "Includes its item grid.")
    public ApiResponse<ShipmentResponse> get(@PathVariable UUID id) {
        Shipment shipment = shipmentService.getById(id);
        trackedBy(shipment, "SHIPMENT_VIEWED", "opened");
        return ApiResponse.success(mapper.toResponse(shipment, shipmentService.getItems(id),
                shipmentService.getDeliveryAssignment(id), shipmentService.getAssets(id),
                shipmentService.getEwayBill(id).orElse(null), shipmentService.minimumChargeableWeight(shipment),
                shipmentService.cft(shipment))
                .withToDistrict(toDistrict(shipment)));
    }

    /** The destination district, from the same lookup as the list row's {@code toDistrict}. */
    private String toDistrict(Shipment s) {
        if (s.getDeliveryPincode() == null || s.getDeliveryPincode().isBlank()) return null;
        var q = new com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort.DistrictQuery(
                s.getDeliveryPincode(), s.getDestinationAreaId());
        Map<String, String> names = pincodeCoverage.districtNames(List.of(q));
        return names == null ? null : names.get(com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort
                .districtKey(s.getDeliveryPincode(), s.getDestinationAreaId()));
    }

    @GetMapping("/{id}/invoices")
    @Operation(summary = "List a shipment's consignor invoices",
            description = "One row per invoice, in the order booked. Items link to these by `invoiceId`.")
    public ApiResponse<java.util.List<com.courier.modules.shipment.api.dto.ShipmentInvoiceResponse>> invoices(
            @PathVariable UUID id) {
        return ApiResponse.success(shipmentService.getInvoices(id).stream()
                .map(i -> new com.courier.modules.shipment.api.dto.ShipmentInvoiceResponse(i.getId(),
                        i.getInvoiceNumber(), i.getInvoiceDate(), i.getInvoiceValue(), i.getDocumentType(),
                        i.getEwayBillNumber()))
                .toList());
    }

    @GetMapping("/track/{trackingNumber}")
    @Operation(summary = "Fetch a shipment by AWB, label package id or shipment number",
            description = "See the class-level note on why this is not a second "
                    + "`/shipments/{x}` route.")
    public ApiResponse<ShipmentResponse> getByTrackingNumber(@PathVariable String trackingNumber) {
        Shipment shipment = shipmentService.getByTrackingNumber(trackingNumber);
        trackedBy(shipment, "SHIPMENT_TRACKED", "looked up by " + trackingNumber);
        return ApiResponse.success(mapper.toResponse(shipment, shipmentService.getItems(shipment.getId()),
                shipmentService.getDeliveryAssignment(shipment.getId()), shipmentService.getAssets(shipment.getId()),
                shipmentService.getEwayBill(shipment.getId()).orElse(null))
                .withToDistrict(toDistrict(shipment)));
    }

    @PostMapping("/track/bulk")
    @Operation(summary = "Bulk Shipment Tracking",
            description = "Look up many shipments at once by pasting their tracking or "
                    + "shipment numbers (up to 200). Each number is matched against either "
                    + "column and returned as its own row, in the order submitted "
                    + "(duplicates collapsed) — a number with no match comes back with "
                    + "`found: false` and no `shipment` rather than failing the whole call.")
    public ApiResponse<BulkTrackResponse> bulkTrack(@Valid @RequestBody BulkTrackRequest request) {
        List<String> numbers = new LinkedHashSet<>(request.numbers().stream().map(String::trim).toList())
                .stream().toList();
        List<Shipment> matches = shipmentService.bulkTrack(numbers, request.parentCustomerId());
        matches.forEach(m -> trackedBy(m, "SHIPMENT_TRACKED", "bulk tracking of " + numbers.size() + " number(s)"));
        List<UUID> ids = matches.stream().map(Shipment::getId).toList();
        Map<UUID, BigDecimal> netAmounts = shipmentService.netAmountsFor(ids);
        Map<UUID, com.courier.modules.shipment.domain.ShipmentCharge> charges = shipmentService.chargesFor(ids);
        Map<UUID, java.time.Instant> deliveredAt = shipmentService.deliveredAtFor(ids);
        Map<UUID, String> invoiceNumbers = shipmentService.invoiceNumbersFor(ids);
        Map<UUID, java.time.Instant> receivedAt = shipmentService.receivedAtFor(ids);
        Map<UUID, String> ewayBillNumbers = shipmentService.ewayBillNumbersFor(ids);

        java.util.function.Predicate<UUID> hidden = tbbVisibility.hiddenModes();
        Map<String, ShipmentSummaryResponse> byTrackingNumber = new LinkedHashMap<>();
        Map<String, ShipmentSummaryResponse> byShipmentNumber = new LinkedHashMap<>();
        for (Shipment s : matches) {
            ShipmentSummaryResponse row = maskTbb(mapper.toSummary(s, netAmounts.get(s.getId()),
                    charges.get(s.getId()), deliveredAt.get(s.getId()), invoiceNumbers.get(s.getId()),
                    receivedAt.get(s.getId()), ewayBillNumbers.get(s.getId())), hidden);
            byTrackingNumber.put(s.getTrackingNumber(), row);
            byShipmentNumber.put(s.getShipmentNumber(), row);
        }

        List<BulkTrackRowResponse> results = numbers.stream()
                .map(n -> {
                    ShipmentSummaryResponse row = byTrackingNumber.getOrDefault(n, byShipmentNumber.get(n));
                    return new BulkTrackRowResponse(n, row != null, row);
                })
                .toList();
        long foundCount = results.stream().filter(BulkTrackRowResponse::found).count();
        return ApiResponse.success(new BulkTrackResponse(results, foundCount, results.size() - foundCount));
    }

    @GetMapping
    @Operation(summary = "List shipments",
            description = """
                    Paged, sorted, filtered, searchable. Sort: `shipmentNumber`,
                    `trackingNumber`, `bookingDate`, `status`, `chargeableWeight`,
                    `createdDate`. `size` capped at 100.
                    """)
    public ApiResponse<PageResponse<ShipmentSummaryResponse>> list(
            @Valid @ParameterObject ShipmentSearchRequest search,
            @ParameterObject @PageableDefault(size = 20, sort = "createdDate", direction = Sort.Direction.DESC)
            Pageable pageable) {
        Page<Shipment> page = shipmentService.search(mapper.toCriteria(search), sanitise(pageable));
        List<UUID> ids = page.getContent().stream().map(Shipment::getId).toList();
        Map<UUID, BigDecimal> netAmounts = shipmentService.netAmountsFor(ids);
        Map<UUID, com.courier.modules.shipment.domain.ShipmentCharge> charges = shipmentService.chargesFor(ids);
        Map<UUID, java.time.Instant> deliveredAt = shipmentService.deliveredAtFor(ids);
        Map<UUID, String> invoiceNumbers = shipmentService.invoiceNumbersFor(ids);
        Map<UUID, java.time.Instant> receivedAt = shipmentService.receivedAtFor(ids);
        Map<UUID, String> ewayBillNumbers = shipmentService.ewayBillNumbersFor(ids);
        // Every row's destination district in two queries, not a lookup chain per pincode.
        Map<String, String> districts = pincodeCoverage.districtNames(page.getContent().stream()
                .filter(s -> s.getDeliveryPincode() != null && !s.getDeliveryPincode().isBlank())
                .map(s -> new com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort.DistrictQuery(
                        s.getDeliveryPincode(), s.getDestinationAreaId()))
                .distinct().toList());
        java.util.function.Predicate<UUID> hidden = tbbVisibility.hiddenModes();
        return ApiResponse.success(PageResponse.from(page,
                s -> maskTbb(mapper.toSummary(s, netAmounts.get(s.getId()), charges.get(s.getId()), deliveredAt.get(s.getId()),
                        invoiceNumbers.get(s.getId()), receivedAt.get(s.getId()), ewayBillNumbers.get(s.getId()),
                        s.getDeliveryPincode() == null || s.getDeliveryPincode().isBlank() ? null
                                : districts.get(com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort
                                        .districtKey(s.getDeliveryPincode(), s.getDestinationAreaId()))), hidden)));
    }

    @GetMapping("/summary")
    @Operation(summary = "Summary stats for a shipment search",
            description = "Same filters as the list endpoint (`ShipmentSearchRequest`), "
                    + "unpaged — total count, total chargeable weight, total net amount and "
                    + "a per-status breakdown over every matching shipment, not just one page. "
                    + "Powers the Booking/Delivery Report summary row.")
    public ApiResponse<ShipmentSummaryStatsResponse> summary(
            @Valid @ParameterObject ShipmentSearchRequest search) {
        return ApiResponse.success(mapper.toSummaryStats(
                shipmentService.summaryStats(mapper.toCriteria(search))));
    }

    @GetMapping("/commission-summary")
    @Operation(summary = "Commission totals grouped by booking branch",
            description = "Same filters as the list endpoint (`ShipmentSearchRequest`), "
                    + "unpaged — one row per booking branch with at least one matching, "
                    + "charged shipment, sorted by total commission descending. Powers the "
                    + "Commission Report's branch-wise summary table.")
    public ApiResponse<List<com.courier.modules.shipment.api.dto.BranchCommissionSummaryResponse>> commissionSummary(
            @Valid @ParameterObject ShipmentSearchRequest search) {
        return ApiResponse.success(shipmentService.commissionSummary(mapper.toCriteria(search)).stream()
                .map(mapper::toCommissionSummary).toList());
    }

    @GetMapping("/commission-ledger")
    @Operation(summary = "Booking-branch commission per shipment, credited vs pending",
            description = "Same filters as the list endpoint (`ShipmentSearchRequest`), unpaged. "
                    + "A shipment's commission is credited to its booking branch's wallet on first "
                    + "in-scan at a hub (or its final delivery branch) for collect-at-booking "
                    + "payment modes, or on delivery for TO_PAY/COD; until then it is pending. "
                    + "Powers the Commission Credit report.")
    public ApiResponse<List<com.courier.modules.shipment.api.dto.CommissionLedgerRowResponse>> commissionLedger(
            @Valid @ParameterObject ShipmentSearchRequest search) {
        return ApiResponse.success(shipmentService.commissionLedger(mapper.toCriteria(search)).stream()
                .map(r -> new com.courier.modules.shipment.api.dto.CommissionLedgerRowResponse(
                        r.shipmentId(), r.shipmentNumber(), r.bookingDate(), r.bookingBranchId(), r.status(), r.paymentModeName(),
                        r.commission(), r.credited(), r.creditedAt(), r.awaiting()))
                .toList());
    }

    @PostMapping("/{id}/credit-commission")
    @Operation(summary = "Credit a pending booking-branch commission now",
            description = "Company admin only. Posts the commission to the booking branch's wallet "
                    + "without waiting for the in-scan / delivery it is normally tied to. Refused "
                    + "when already credited, cancelled, or the branch earns no commission.")
    public ApiResponse<Void> creditCommission(@PathVariable UUID id) {
        shipmentService.creditPendingCommission(id);
        return ApiResponse.success(null, "Commission credited");
    }

    @GetMapping("/branch-performance")
    @Operation(summary = "Shipment volume/outcome totals grouped by booking branch",
            description = "Same filters as the list endpoint (`ShipmentSearchRequest`), "
                    + "unpaged — one row per booking branch with at least one matching "
                    + "shipment, sorted by shipment count descending. Powers the Branch "
                    + "Performance Report.")
    public ApiResponse<List<com.courier.modules.shipment.api.dto.BranchPerformanceSummaryResponse>> branchPerformance(
            @Valid @ParameterObject ShipmentSearchRequest search) {
        return ApiResponse.success(shipmentService.branchPerformance(mapper.toCriteria(search)).stream()
                .map(mapper::toBranchPerformance).toList());
    }

    @GetMapping("/vendor-audit")
    @Operation(summary = "Vendor Audit Report: per-branch paid/to-pay volumes, booking and "
                    + "delivery commission, ODA/other charges and cancellations",
            description = "Same filters as the list endpoint (`ShipmentSearchRequest`), "
                    + "unpaged — one row per company branch appearing as either a booking or "
                    + "a delivery branch in the search. See `VendorAuditRow` for the "
                    + "booking-vs-delivery grouping split and its one known limitation on "
                    + "the delivery-commission figures.")
    public ApiResponse<List<com.courier.modules.shipment.api.dto.VendorAuditRowResponse>> vendorAudit(
            @Valid @ParameterObject ShipmentSearchRequest search) {
        return ApiResponse.success(shipmentService.vendorAudit(mapper.toCriteria(search)).stream()
                .map(mapper::toVendorAuditRow).toList());
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel a shipment",
            description = "A reason is mandatory. Refused once the shipment has left the "
                    + "branch (DISPATCHED onward — i.e. once its Manifest Finalization has been "
                    + "created). Does not reverse a PREPAID debit already posted at booking.")
    public ApiResponse<ShipmentResponse> cancel(@PathVariable UUID id, @RequestParam String remarks) {
        Shipment cancelled = shipmentService.cancel(id, remarks);
        return ApiResponse.success(
                mapper.toResponse(cancelled, shipmentService.getItems(id),
                        shipmentService.getEwayBill(id).orElse(null)), "Shipment cancelled");
    }

    @PostMapping("/{id}/documents")
    @Operation(summary = "Attach a document to a shipment",
            description = "`documentType` one of `INVOICE`, `EWAY_BILL`, `PACKING_LIST`, "
                    + "`LR_COPY`, `POD`. There is no file-storage backend yet — "
                    + "`documentUrl` is supplied by the caller.")
    public ResponseEntity<ApiResponse<ShipmentDocumentResponse>> addDocument(
            @PathVariable UUID id, @Valid @RequestBody AddShipmentDocumentRequest request) {
        var created = shipmentService.addDocument(id, mapper.toCommand(request));
        return ResponseEntity
                .created(UriComponentsBuilder.fromPath("/api/v1/shipments/{id}/documents/{docId}")
                        .buildAndExpand(id, created.getId()).toUri())
                .body(ApiResponse.success(mapper.toResponse(created), "Document attached"));
    }

    @PostMapping(value = "/{id}/image-upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a shipment photo",
            description = "JPEG/PNG/WEBP/HEIC only. Stores the image in the configured object "
                    + "store and records it against the shipment immediately — unlike POD "
                    + "upload, there is no separate confirm step.")
    public ApiResponse<ShipmentImageUploadResponse> uploadImage(@PathVariable UUID id,
                                                                 @RequestParam("file") MultipartFile file) {
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new BusinessRuleException("The uploaded file could not be read. Please retry.");
        }
        String url = shipmentService.uploadShipmentImage(id, new ShipmentService.UploadShipmentImageCommand(
                content, file.getOriginalFilename(), file.getContentType()));
        return ApiResponse.success(new ShipmentImageUploadResponse(url), "Image uploaded");
    }

    @GetMapping("/{id}/charges")
    @Operation(summary = "Fetch a shipment's charge breakup",
            description = "The Pricing Engine's own charge lines, persisted at booking time.")
    public ApiResponse<ShipmentChargeResponse> getCharges(@PathVariable UUID id) {
        ShipmentChargeResponse charges = mapper.toResponse(shipmentService.getCharges(id));
        return ApiResponse.success(tbbVisibility.hides(shipmentService.getById(id).getPaymentModeId())
                ? charges.hidden() : charges);
    }

    /** A list row with its money taken out when its payment mode is hidden from the caller. */
    private static ShipmentSummaryResponse maskTbb(ShipmentSummaryResponse row,
                                                   java.util.function.Predicate<UUID> hidden) {
        return hidden.test(row.paymentModeId()) ? row.withChargesHidden() : row;
    }

    @GetMapping("/{id}/history")
    @Operation(summary = "Fetch a shipment's status timeline", description = "Oldest first, append-only.")
    public ApiResponse<List<ShipmentStatusHistoryResponse>> getHistory(@PathVariable UUID id) {
        List<ShipmentStatusHistoryResponse> history = shipmentService.getHistory(id).stream()
                .map(mapper::toResponse).toList();
        return ApiResponse.success(history);
    }

    @GetMapping("/{id}/activity")
    @Operation(summary = "Fetch a shipment's full History",
            description = "Every action recorded against the shipment — booking, status steps, edits with "
                    + "old and new values, documents, POD, views — with who did it, their branch or hub, "
                    + "and when. Newest first. Staff only.")
    public ApiResponse<List<com.courier.modules.shipment.api.dto.ShipmentActivityEntryResponse>> getActivity(
            @PathVariable UUID id) {
        return ApiResponse.success(activityService.history(id));
    }

    @GetMapping("/{id}/documents")
    @Operation(summary = "List a shipment's documents", description = "Newest first.")
    public ApiResponse<List<ShipmentDocumentResponse>> getDocuments(@PathVariable UUID id) {
        List<ShipmentDocumentResponse> documents = shipmentService.getDocuments(id).stream()
                .map(mapper::toResponse).toList();
        return ApiResponse.success(documents);
    }

    @GetMapping("/{id}/timeline")
    @Operation(summary = "Fetch a shipment's movement timeline",
            description = "Booked -> Manifest Created -> Dispatched -> Received -> "
                    + "Out For Delivery -> Delivered, each step flagged completed/pending with "
                    + "when and who — built from the same append-only log as `/history`, but one "
                    + "row per named step rather than the raw sequence of transitions.")
    public ApiResponse<List<com.courier.modules.shipment.api.dto.TimelineStepResponse>> getTimeline(
            @PathVariable UUID id) {
        List<com.courier.modules.shipment.api.dto.TimelineStepResponse> steps =
                shipmentService.timeline(id).stream().map(mapper::toResponse).toList();
        return ApiResponse.success(steps);
    }

    @GetMapping("/{id}/delivery-attempts")
    @Operation(summary = "Failed delivery attempts of a shipment", description = "Oldest first. Empty when none.")
    public ApiResponse<List<com.courier.modules.shipment.api.dto.DeliveryAttemptResponse>> deliveryAttempts(
            @PathVariable UUID id) {
        return ApiResponse.success(shipmentService.listDeliveryAttempts(id).stream()
                .map(a -> mapper.toResponse(a, ShipmentService.MAX_DELIVERY_ATTEMPTS)).toList());
    }

    @GetMapping("/{id}/delivery-run")
    @Operation(summary = "Fetch the DRS this shipment is on",
            description = "Null data when the shipment has not been put Out For Delivery yet.")
    public ApiResponse<com.courier.modules.shipment.api.dto.ShipmentDrsResponse> getDeliveryRun(
            @PathVariable UUID id) {
        var d = shipmentService.getDeliveryAssignment(id);
        if (d == null) {
            return ApiResponse.<com.courier.modules.shipment.api.dto.ShipmentDrsResponse>success(null, null);
        }
        return ApiResponse.success(new com.courier.modules.shipment.api.dto.ShipmentDrsResponse(
                d.getDrsNumber(), d.getDeliveryBranchId(), d.getDeliveryUserId(),
                d.getDeliveryPersonName(), d.getDeliveryPersonMobile(), d.getVehicleId(),
                d.getFuelCost(), d.getDeliveryCharge(), d.getStatus().name(),
                d.getAssignedAt(), d.getDeliveredAt(), d.getReceiverName(), d.getDeliveryRemarks()));
    }

    @GetMapping("/{id}/items")
    @Operation(summary = "Fetch a shipment's item grid")
    public ApiResponse<List<ShipmentItemResponse>> getItems(@PathVariable UUID id) {
        List<ShipmentItemResponse> items = shipmentService.getItems(id).stream()
                .map(mapper::toResponse).toList();
        return ApiResponse.success(items);
    }

    // -------------------------------------------------------------------- helpers

    private Pageable sanitise(Pageable pageable) {
        int size = Math.min(pageable.getPageSize(), MAX_PAGE_SIZE);
        List<Sort.Order> orders = pageable.getSort().stream()
                .map(order -> {
                    String property = SORTABLE.get(order.getProperty());
                    if (property == null) {
                        throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED,
                                "Cannot sort by '%s'. Allowed: %s"
                                        .formatted(order.getProperty(),
                                                String.join(", ", new TreeSet<>(SORTABLE.keySet()))));
                    }
                    return new Sort.Order(order.getDirection(), property);
                })
                .toList();
        Sort sort = orders.isEmpty()
                ? Sort.by(Sort.Order.desc("createdAt"))
                : Sort.by(orders);
        // id last: rows that tie on the chosen sort must not move between pages.
        return PageRequest.of(pageable.getPageNumber(), size, sort.and(Sort.by("id")));
    }
}
