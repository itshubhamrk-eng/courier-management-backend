package com.courier.modules.customerpricing.api;

import com.courier.modules.customerpricing.api.CustomerBoxRateDtos.BoxRateResponse;
import com.courier.modules.customerpricing.api.CustomerBoxRateDtos.SaveRequest;
import com.courier.modules.customerpricing.application.CustomerBoxRateExcelImportService;
import com.courier.modules.customerpricing.application.CustomerBoxRateExcelImportService.ImportResult;
import com.courier.modules.customerpricing.application.CustomerBoxRateService;
import com.courier.modules.customerpricing.application.CustomerBoxRateService.SaveCommand;
import com.courier.modules.customerpricing.application.CustomerBoxRateService.View;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

/** Per-box customer rate lists. Permissions are enforced on the service; reads are any authenticated user. */
@RestController
@RequestMapping("/api/v1/customer-box-rates")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Customer Box Rates", description = "Per-box rate from a district to a destination district of TBB customers")
public class CustomerBoxRateController {

    private final CustomerBoxRateService service;
    private final CustomerBoxRateExcelImportService importService;

    @GetMapping
    @Operation(summary = "List a customer's box rates", description = "Only the rates from fromDistrictId when "
            + "given; otherwise all of them, including rows with no From district.")
    public ApiResponse<List<BoxRateResponse>> list(@RequestParam UUID customerId,
                                                   @RequestParam(required = false) UUID fromDistrictId) {
        return ApiResponse.success(service.list(customerId, fromDistrictId).stream().map(this::toResponse).toList());
    }

    @PostMapping
    @Operation(summary = "Add a box rate", description = "One live row per customer, From and To district. ODA defaults "
            + "to applicable at 250.")
    public ResponseEntity<ApiResponse<BoxRateResponse>> create(@Valid @RequestBody SaveRequest request) {
        View created = service.create(toCommand(request));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(toResponse(created), "Box rate added"));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update a box rate")
    public ApiResponse<BoxRateResponse> update(@PathVariable UUID id, @Valid @RequestBody SaveRequest request) {
        return ApiResponse.success(toResponse(service.update(id, toCommand(request))), "Box rate saved");
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a box rate")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ApiResponse.success("Box rate deleted");
    }

    @PatchMapping("/{id}/activate")
    @Operation(summary = "Activate a box rate")
    public ApiResponse<BoxRateResponse> activate(@PathVariable UUID id) {
        return ApiResponse.success(toResponse(service.activate(id)), "Box rate activated");
    }

    @PatchMapping("/{id}/deactivate")
    @Operation(summary = "Deactivate a box rate")
    public ApiResponse<BoxRateResponse> deactivate(@PathVariable UUID id) {
        return ApiResponse.success(toResponse(service.deactivate(id)), "Box rate deactivated");
    }

    @GetMapping("/template")
    @Operation(summary = "Download the box rate import template")
    public ResponseEntity<byte[]> template() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"customer-box-rates-template.xlsx\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(importService.template());
    }

    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Preview a box rate Excel import", description = "Validates every row against the "
            + "customer's rate list without writing anything.")
    public ApiResponse<ImportResult> previewImport(@RequestParam("file") MultipartFile file,
                                                   @RequestParam UUID customerId,
                                                   @RequestParam UUID fromDistrictId) {
        return ApiResponse.success(importService.preview(customerId, fromDistrictId, file), "Import preview ready");
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import box rates from Excel", description = "Creates or updates one rate per To district, from the chosen From district. "
            + "Never deletes; a district that fails does not block the others.")
    public ApiResponse<ImportResult> commitImport(@RequestParam("file") MultipartFile file,
                                                  @RequestParam UUID customerId,
                                                  @RequestParam UUID fromDistrictId) {
        ImportResult result = importService.importRates(customerId, fromDistrictId, file);
        return ApiResponse.success(result, "Import complete: %d district(s) saved, %d row(s) failed"
                .formatted(result.okDistricts(), result.failedRows()));
    }

    private static SaveCommand toCommand(SaveRequest r) {
        return new SaveCommand(r.customerId(), r.fromDistrictId(), r.districtId(), r.ratePerBox(),
                r.odaApplicable(), r.odaCharge(), r.version());
    }

    private BoxRateResponse toResponse(View v) {
        return new BoxRateResponse(v.id(), v.customerId(), v.fromDistrictId(), v.fromDistrictName(), v.districtId(),
                v.districtName(), v.stateName(), v.ratePerBox(), v.odaApplicable(), v.odaCharge(), v.status(),
                v.version());
    }
}
