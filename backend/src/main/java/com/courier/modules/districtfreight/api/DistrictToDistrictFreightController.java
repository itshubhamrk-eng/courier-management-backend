package com.courier.modules.districtfreight.api;

import com.courier.modules.districtfreight.api.dto.DistrictToDistrictFreightResponse;
import com.courier.modules.districtfreight.api.dto.DistrictToDistrictFreightSearchRequest;
import com.courier.modules.districtfreight.api.dto.ImportSummaryResponse;
import com.courier.modules.districtfreight.api.dto.SaveDistrictToDistrictFreightRequest;
import com.courier.modules.districtfreight.application.DistrictToDistrictFreightExcelImportService;
import com.courier.modules.districtfreight.application.DistrictToDistrictFreightService;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreight;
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
import org.springframework.web.bind.annotation.DeleteMapping;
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

import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * District to District Freight rate setup. Roles are enforced on
 * {@link DistrictToDistrictFreightService} and the import service.
 */
@RestController
@RequestMapping("/api/v1/district-to-district-freight")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "District to District Freight",
        description = "Rate setup: From District + District or State + six weight-slab rates + ODA")
public class DistrictToDistrictFreightController {

    private static final Map<String, String> SORTABLE = Map.ofEntries(
            Map.entry("status", "status"),
            Map.entry("createdDate", "createdAt"),
            Map.entry("createdAt", "createdAt"),
            Map.entry("updatedDate", "updatedAt"),
            Map.entry("updatedAt", "updatedAt"));

    private static final int MAX_PAGE_SIZE = 100;

    private final DistrictToDistrictFreightService service;
    private final DistrictToDistrictFreightExcelImportService importService;
    private final DistrictLookupPort districtLookup;

    @PostMapping
    @Operation(summary = "Create a District to District Freight rate", description = "`COMPANY_ADMIN`.")
    public ResponseEntity<ApiResponse<DistrictToDistrictFreightResponse>> create(
            @Valid @RequestBody SaveDistrictToDistrictFreightRequest request) {
        DistrictToDistrictFreight created = service.create(request);
        return ResponseEntity
                .created(UriComponentsBuilder.fromPath("/api/v1/district-to-district-freight/{id}")
                        .buildAndExpand(created.getId()).toUri())
                .body(ApiResponse.success(toResponse(created), "District to District Freight rate created"));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update a District to District Freight rate", description = "`COMPANY_ADMIN`.")
    public ApiResponse<DistrictToDistrictFreightResponse> update(@PathVariable UUID id,
            @Valid @RequestBody SaveDistrictToDistrictFreightRequest request) {
        return ApiResponse.success(toResponse(service.update(id, request)),
                "District to District Freight rate updated");
    }

    @GetMapping("/{id}")
    @Operation(summary = "Fetch a District to District Freight rate")
    public ApiResponse<DistrictToDistrictFreightResponse> get(@PathVariable UUID id) {
        return ApiResponse.success(toResponse(service.getById(id)));
    }

    @GetMapping
    @Operation(summary = "List District to District Freight rates", description = """
            Paged. Filters: `fromDistrictId`, `toDistrictId`, `toStateId`, `status`, `q`. Sort:
            `status`, `createdDate`, `updatedDate`. `size` capped at 100.
            """)
    public ApiResponse<PageResponse<DistrictToDistrictFreightResponse>> list(
            @ParameterObject DistrictToDistrictFreightSearchRequest search,
            @ParameterObject @PageableDefault(size = 20, sort = "createdDate", direction = Sort.Direction.DESC)
            Pageable pageable) {
        return ApiResponse.success(toPage(service.search(search, sanitise(pageable))));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a District to District Freight rate", description = "Soft delete, `COMPANY_ADMIN`.")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ApiResponse.success("District to District Freight rate deleted");
    }

    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Preview an Excel import", description = "`COMPANY_ADMIN`. Columns: From "
            + "District, To District (or State), then the six weight-slab rates and optionally ODA. "
            + "Writes nothing.")
    public ApiResponse<ImportSummaryResponse> previewImport(@RequestParam("file") MultipartFile file) {
        return ApiResponse.success(importService.preview(file), "Import preview ready");
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import an Excel file",
            description = "`COMPANY_ADMIN`. Upserts each valid row in its own transaction.")
    public ApiResponse<ImportSummaryResponse> commitImport(@RequestParam("file") MultipartFile file) {
        ImportSummaryResponse result = importService.commit(file);
        return ApiResponse.success(result, "Import complete: %d succeeded, %d failed"
                .formatted(result.succeeded(), result.failed()));
    }

    // -------------------------------------------------------------------- helpers

    private DistrictToDistrictFreightResponse toResponse(DistrictToDistrictFreight f) {
        return toResponse(f, districts(Stream.of(f)), states(Stream.of(f)));
    }

    /** One lookup call per master for the whole page, not one per row. */
    private PageResponse<DistrictToDistrictFreightResponse> toPage(Page<DistrictToDistrictFreight> page) {
        var districts = districts(page.getContent().stream());
        var states = states(page.getContent().stream());
        return PageResponse.from(page, f -> toResponse(f, districts, states));
    }

    private Map<UUID, DistrictLookupPort.DistrictRef> districts(Stream<DistrictToDistrictFreight> rows) {
        return districtLookup.findDistricts(rows
                .flatMap(f -> Stream.of(f.getFromDistrictId(), f.getToDistrictId()))
                .filter(Objects::nonNull).collect(Collectors.toSet()));
    }

    private Map<UUID, DistrictLookupPort.StateRef> states(Stream<DistrictToDistrictFreight> rows) {
        return districtLookup.findStates(rows.map(DistrictToDistrictFreight::getToStateId)
                .filter(Objects::nonNull).collect(Collectors.toSet()));
    }

    private static DistrictToDistrictFreightResponse toResponse(DistrictToDistrictFreight f,
            Map<UUID, DistrictLookupPort.DistrictRef> districts, Map<UUID, DistrictLookupPort.StateRef> states) {
        var from = districts.get(f.getFromDistrictId());
        var toDistrict = f.getToDistrictId() == null ? null : districts.get(f.getToDistrictId());
        var toState = f.getToStateId() == null ? null : states.get(f.getToStateId());
        return new DistrictToDistrictFreightResponse(
                f.getId(), f.getCompanyId(),
                f.getFromDistrictId(), from == null ? null : from.name(),
                f.getToDistrictId(), toDistrict == null ? null : toDistrict.name(),
                f.getToStateId(), toState == null ? null : toState.name(), f.level(),
                f.getRate1To15(), f.getRate16To50(), f.getRate51To100(),
                f.getRate101To1000(), f.getRate1001To1500(), f.getRate1501To2000(),
                f.isOdaApplicable(), f.getOdaCharge(),
                f.getStatus(),
                f.getCreatedBy(), f.getCreatedAt(), f.getUpdatedBy(), f.getUpdatedAt(), f.getVersion());
    }

    private Pageable sanitise(Pageable pageable) {
        int size = Math.min(pageable.getPageSize(), MAX_PAGE_SIZE);
        var orders = pageable.getSort().stream()
                .map(order -> {
                    String property = SORTABLE.get(order.getProperty());
                    if (property == null) {
                        throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED,
                                "Cannot sort by '%s'. Allowed: %s".formatted(order.getProperty(),
                                        String.join(", ", new TreeSet<>(SORTABLE.keySet()))));
                    }
                    return new Sort.Order(order.getDirection(), property);
                })
                .toList();
        Sort sort = orders.isEmpty() ? Sort.by(Sort.Order.desc("createdAt")) : Sort.by(orders);
        // id last: rows that tie on the chosen sort must not move between pages.
        return PageRequest.of(pageable.getPageNumber(), size, sort.and(Sort.by("id")));
    }
}
