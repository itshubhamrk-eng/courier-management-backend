package com.courier.modules.ewaybill.api;

import com.courier.modules.ewaybill.api.dto.EnterEwayBillNumberRequest;
import com.courier.modules.ewaybill.api.dto.CreateEwayBillRequest;
import com.courier.modules.ewaybill.api.dto.EwayBillResponse;
import com.courier.modules.ewaybill.api.dto.EwayBillUploadResponse;
import com.courier.modules.ewaybill.api.dto.CorrectEwayBillRequest;
import com.courier.modules.ewaybill.api.dto.EwayBillDetailResponse;
import com.courier.modules.ewaybill.api.dto.ExtendEwayBillRequest;
import com.courier.modules.ewaybill.api.dto.UpdateEwayBillRequest;
import com.courier.modules.ewaybill.application.EwayBillService;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillStatus;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import com.courier.shared.exception.BusinessRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.UUID;

/**
 * E-Way Bill Management. Standalone CRUD + lifecycle for amending, retrying,
 * documenting and cancelling an E-Way Bill against an already-booked shipment.
 *
 * <p>Auto-generation itself — Part-A at booking, Part-B at Manifest dispatch — happens
 * inside {@code POST}/{@code PUT /shipments} and {@code ManifestServiceImpl.dispatch},
 * not here (see {@code ShipmentController}/{@code ManifestController}); these endpoints
 * are for inspecting an E-Way Bill afterward, retrying a failed generation, or manually
 * attaching/amending one (e.g. a number already obtained outside this application).
 */
@RestController
@RequestMapping("/api/v1/eway-bills")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "E-Way Bill", description = "E-Way Bill Management for booked shipments")
public class EwayBillController {

    private final EwayBillService service;
    private final EwayBillMapper mapper;

    @PostMapping
    @Operation(summary = "Attach an E-Way Bill to a shipment")
    public ResponseEntity<ApiResponse<EwayBillResponse>> create(
            @Valid @RequestBody CreateEwayBillRequest request) {
        EwayBill created = service.create(mapper.toCommand(request));
        return ResponseEntity
                .created(UriComponentsBuilder.fromPath("/api/v1/eway-bills/{id}")
                        .buildAndExpand(created.getId()).toUri())
                .body(ApiResponse.success(mapper.toResponse(created), "E-Way Bill created"));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update an E-Way Bill", description = "Refused once CANCELLED. "
            + "`version` required; a stale value returns 409.")
    public ApiResponse<EwayBillResponse> update(@PathVariable UUID id,
                                                @Valid @RequestBody UpdateEwayBillRequest request) {
        return ApiResponse.success(
                mapper.toResponse(service.update(id, mapper.toCommand(request))), "E-Way Bill updated");
    }

    @GetMapping("/{id}")
    @Operation(summary = "Fetch an E-Way Bill")
    public ApiResponse<EwayBillResponse> get(@PathVariable UUID id) {
        return ApiResponse.success(mapper.toResponse(service.getById(id)));
    }

    @GetMapping
    @Operation(summary = "List E-Way Bills", description = "Filterable by `shipmentId` and/or `status`.")
    public ApiResponse<PageResponse<EwayBillResponse>> search(
            @RequestParam(required = false) UUID shipmentId,
            @RequestParam(required = false) String status,
            @PageableDefault(size = 20) Pageable pageable) {
        EwayBillStatus parsedStatus = parseStatus(status);
        Page<EwayBill> page = service.search(shipmentId, parsedStatus, pageable);
        return ApiResponse.success(PageResponse.from(page, mapper::toResponse));
    }

    @PostMapping("/{id}/retry")
    @Operation(summary = "Retry a failed/expired E-Way Bill",
            description = "Re-attempts whichever stage last failed — Part-A when no "
                    + "E-Way Bill number was ever issued, Part-B otherwise (or a fresh "
                    + "Part-A when `EXPIRED`). Refused unless the row is `FAILED`/`EXPIRED`; "
                    + "throws with the provider's own reason if the retry itself fails. After an unanswered "
                    + "attempt the bill is looked up first; `checkedOnPortal=true` says a person has looked and "
                    + "it does not exist.")
    public ApiResponse<EwayBillResponse> retry(@PathVariable UUID id,
                                               @RequestParam(defaultValue = "false") boolean checkedOnPortal) {
        return ApiResponse.success(mapper.toResponse(service.retry(id, checkedOnPortal)), "E-Way Bill retried");
    }

    @GetMapping("/{id}/detail")
    @Operation(summary = "A bill's Part-A data, goods lines and what is wrong with them")
    public ApiResponse<EwayBillDetailResponse> detail(@PathVariable UUID id) {
        return ApiResponse.success(mapper.toResponse(service.detail(id)));
    }

    @PutMapping("/{id}/part-a")
    @Operation(summary = "Correct a bill that has no number yet and send it again",
            description = "The correction is saved even when the bill is refused once more: see `status`, "
                    + "`lastError` and `errors` in the answer.")
    public ApiResponse<EwayBillDetailResponse> correct(@PathVariable UUID id,
                                                       @Valid @RequestBody CorrectEwayBillRequest request) {
        service.correct(id, mapper.toCommand(request));
        return ApiResponse.success(mapper.toResponse(service.detail(id)));
    }

    @PostMapping("/{id}/number")
    @Operation(summary = "Enter the number of a bill made on the portal",
            description = "For a bill that has no number yet. Refused when another shipment has the number.")
    public ApiResponse<EwayBillResponse> enterNumber(@PathVariable UUID id,
                                                     @Valid @RequestBody EnterEwayBillNumberRequest request) {
        return ApiResponse.success(mapper.toResponse(
                service.enterNumber(id, request.ewayBillNumber(), request.validUntil())), "E-Way Bill number saved");
    }

    @PostMapping("/{id}/vehicle-on-portal")
    @Operation(summary = "Say that the vehicle was put on the bill on the portal",
            description = "For a bill whose Part-B failed here. Nothing is sent.")
    public ApiResponse<EwayBillResponse> vehicleOnPortal(@PathVariable UUID id) {
        return ApiResponse.success(mapper.toResponse(service.vehicleUpdatedOnPortal(id)), "E-Way Bill updated");
    }

    @PostMapping("/{id}/extend")
    @Operation(summary = "Extend an E-Way Bill's validity",
            description = "Allowed from 8 hours before to 8 hours after the validity ends.")
    public ApiResponse<EwayBillResponse> extend(@PathVariable UUID id,
                                                @Valid @RequestBody ExtendEwayBillRequest request) {
        return ApiResponse.success(mapper.toResponse(service.extend(id, new EwayBillService.ExtendCommand(
                request.reason(), request.remarks(), request.place(), request.pincode(), request.remainingKm()))),
                "E-Way Bill extended");
    }

    @PostMapping("/{id}/upload")
    @Operation(summary = "Upload the E-Way Bill document", description = "PDF, JPG or PNG only.")
    public ApiResponse<EwayBillUploadResponse> upload(@PathVariable UUID id,
                                                       @RequestParam("file") MultipartFile file) {
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new BusinessRuleException("The uploaded file could not be read. Please retry.");
        }
        String url = service.upload(id, new EwayBillService.UploadCommand(
                content, file.getOriginalFilename(), file.getContentType()));
        return ApiResponse.success(new EwayBillUploadResponse(url), "Document uploaded");
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel an E-Way Bill", description = "Terminal — a cancelled row "
            + "may not be edited, validated or documented again. A bill that has an E-Way Bill number is "
            + "cancelled with the provider first and needs `reasonCode` (DUPLICATE, ORDER_CANCELLED, "
            + "DATA_ENTRY_MISTAKE, OTHERS; OTHERS needs remarks). After an unanswered attempt the bill is looked "
            + "up first; `checkedOnPortal=true` says a person has looked and it does not exist.")
    public ApiResponse<EwayBillResponse> cancel(@PathVariable UUID id,
                                                @RequestParam(required = false) String reasonCode,
                                                @RequestParam(required = false) String remarks,
                                                @RequestParam(defaultValue = "false") boolean checkedOnPortal) {
        return ApiResponse.success(mapper.toResponse(service.cancel(id, reasonCode, remarks, checkedOnPortal)),
                "E-Way Bill cancelled");
    }

    @GetMapping("/{id}/events")
    @Operation(summary = "List the provider calls made for an E-Way Bill",
            description = "Newest first. Payloads are masked: credential-like values read ***.")
    public ApiResponse<java.util.List<com.courier.modules.ewaybill.api.dto.EwayBillEventResponse>> events(
            @PathVariable UUID id) {
        return ApiResponse.success(service.events(id).stream()
                .map(e -> new com.courier.modules.ewaybill.api.dto.EwayBillEventResponse(e.getId(),
                        e.getOperation().name(), e.getRequestId(), e.getProviderName(), e.getGstin(),
                        e.getOutcome().name(), e.getMessage(), e.getRequestPayload(), e.getResponsePayload(),
                        e.getDurationMs(), e.getAttemptedAt()))
                .toList());
    }

    private EwayBillStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return EwayBillStatus.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("No such E-Way Bill status: " + raw);
        }
    }
}
