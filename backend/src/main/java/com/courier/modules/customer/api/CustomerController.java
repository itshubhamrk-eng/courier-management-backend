package com.courier.modules.customer.api;

import com.courier.modules.customer.api.dto.CreateCustomerAddressRequest;
import com.courier.modules.customer.api.dto.CreateCustomerRequest;
import com.courier.modules.customer.api.dto.CustomerAddressResponse;
import com.courier.modules.customer.api.dto.CustomerResponse;
import com.courier.modules.customer.api.dto.CustomerSearchRequest;
import com.courier.modules.customer.api.dto.CustomerSummaryResponse;
import com.courier.modules.customer.api.dto.UpdateCustomerAddressRequest;
import com.courier.modules.customer.api.dto.UpdateCustomerRequest;
import com.courier.modules.customer.application.CustomerAddressService;
import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.application.CustomerExcelImportService;
import com.courier.modules.customer.application.command.CustomerImportOptions;
import com.courier.modules.customer.api.dto.CustomerImportSummaryResponse;
import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerAddress;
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
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Customers: reusable master data, independent of Shipment Order. Enforced on
 * {@link CustomerService} / {@link CustomerAddressService}: {@code COMPANY_ADMIN} full
 * control; {@code BRANCH_MANAGER} / {@code OPERATOR} create and update while booking, and
 * may add or edit an address but not delete one; every authenticated user of the company
 * reads. The company is always the caller's, from the JWT.
 */
@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Customers", description = "Customer master data and their addresses")
public class CustomerController {

    private static final Map<String, String> SORTABLE = Map.ofEntries(
            Map.entry("customerCode", "customerCode"),
            Map.entry("firstName", "firstName"),
            Map.entry("lastName", "lastName"),
            Map.entry("mobile", "mobile"),
            Map.entry("customerType", "customerType"),
            Map.entry("status", "status"),
            Map.entry("createdDate", "createdAt"),
            Map.entry("createdAt", "createdAt"),
            Map.entry("updatedDate", "updatedAt"));

    private static final int MAX_PAGE_SIZE = 100;

    private final CustomerService customerService;
    private final CustomerAddressService addressService;
    private final CustomerMapper mapper;
    private final CustomerExcelImportService importService;
    private final com.courier.modules.customer.application.CustomerBulkExcelImportService bulkImportService;

    @GetMapping("/import/template")
    @Operation(summary = "Download the TBB customer import template", description = "`COMPANY_ADMIN`. "
            + "An .xlsx with a 'Customers' sheet (one complete customer per row, required columns marked *, "
            + "drop-downs for Payment Mode and Billing Cycle) and an 'Instructions' sheet with an example row.")
    public org.springframework.http.ResponseEntity<byte[]> importTemplate() {
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"tbb-customers-template.xlsx\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bulkImportService.template());
    }

    @PostMapping(value = "/import/full/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Preview a full customer sheet", description = "`COMPANY_ADMIN`. The template's "
            + "'Customers' sheet, every row a complete TBB customer. Writes nothing: rows are WOULD_CREATE, "
            + "SKIPPED (code exists) or ERROR.")
    public ApiResponse<CustomerImportSummaryResponse> previewFullImport(@RequestParam("file") MultipartFile file) {
        return ApiResponse.success(bulkImportService.preview(file), "Import preview ready");
    }

    @PostMapping(value = "/import/full", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import a full customer sheet", description = "`COMPANY_ADMIN`. Same as the preview, "
            + "but creates each customer; each row commits on its own.")
    public ApiResponse<CustomerImportSummaryResponse> commitFullImport(@RequestParam("file") MultipartFile file) {
        CustomerImportSummaryResponse result = bulkImportService.commit(file);
        return ApiResponse.success(result, "Import complete: %d created, %d skipped, %d failed"
                .formatted(result.succeeded(), result.skipped(), result.failed()));
    }

    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Preview a location import", description = "`COMPANY_ADMIN`. Reads a business's "
            + "location sheet (columns found by header: a code column such as 'Depot Code', Address and "
            + "Pin Code required; GSTIN, City, State, Mobile, Contact Person, Email optional), every "
            + "sheet in the workbook, a later sheet replacing an earlier one for the same code. Each "
            + "location would become a BUSINESS (TBB) customer '{companyName} - {code} {city}' with "
            + "code '{codePrefix}-{code}'. Writes nothing: rows are WOULD_CREATE, SKIPPED (code exists) or ERROR.")
    public ApiResponse<CustomerImportSummaryResponse> previewImport(
            @RequestParam("file") MultipartFile file,
            @RequestParam("companyName") String companyName,
            @RequestParam("codePrefix") String codePrefix,
            @RequestParam(value = "mobile", required = false) String mobile,
            @RequestParam(value = "paymentMode", required = false) CustomerPaymentMode paymentMode,
            @RequestParam(value = "billingFrequency", required = false) BillingFrequency billingFrequency) {
        return ApiResponse.success(importService.preview(file,
                new CustomerImportOptions(companyName, codePrefix, mobile, paymentMode, billingFrequency)),
                "Import preview ready");
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import locations as customers", description = "`COMPANY_ADMIN`. Same as the "
            + "preview, but creates each customer. The locations may share one mobile (same PAN). "
            + "Each row commits on its own; a code already on file is skipped, so a re-run only adds what is missing.")
    public ApiResponse<CustomerImportSummaryResponse> commitImport(
            @RequestParam("file") MultipartFile file,
            @RequestParam("companyName") String companyName,
            @RequestParam("codePrefix") String codePrefix,
            @RequestParam(value = "mobile", required = false) String mobile,
            @RequestParam(value = "paymentMode", required = false) CustomerPaymentMode paymentMode,
            @RequestParam(value = "billingFrequency", required = false) BillingFrequency billingFrequency) {
        CustomerImportSummaryResponse result = importService.commit(file,
                new CustomerImportOptions(companyName, codePrefix, mobile, paymentMode, billingFrequency));
        return ApiResponse.success(result, "Import complete: %d created, %d skipped, %d failed"
                .formatted(result.succeeded(), result.skipped(), result.failed()));
    }

    @PostMapping
    @Operation(summary = "Create a customer",
            description = "`COMPANY_ADMIN`, `BRANCH_MANAGER` or an operator booking at the "
                    + "counter. `customerCode` is optional — blank generates one. `mobile` "
                    + "is unique within the company. GST is mandatory when `customerType` "
                    + "is `BUSINESS`.")
    public ResponseEntity<ApiResponse<CustomerResponse>> create(
            @Valid @RequestBody CreateCustomerRequest request) {
        Customer created = customerService.create(mapper.toCommand(request));
        return ResponseEntity
                .created(UriComponentsBuilder.fromPath("/api/v1/customers/{id}")
                        .buildAndExpand(created.getId()).toUri())
                .body(ApiResponse.success(full(created, List.of()), "Customer created"));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update a customer",
            description = "Full replacement of the editable fields. `version` required; a "
                    + "stale value returns 409. `customerCode` is immutable; status has its "
                    + "own endpoints.")
    public ApiResponse<CustomerResponse> update(@PathVariable UUID id,
                                                @Valid @RequestBody UpdateCustomerRequest request) {
        Customer updated = customerService.update(id, mapper.toCommand(request));
        return ApiResponse.success(
                full(updated, addressService.listByCustomer(id)), "Customer updated");
    }

    @GetMapping("/{id}")
    @Operation(summary = "Fetch a customer", description = "Includes every address on file for it.")
    public ApiResponse<CustomerResponse> get(@PathVariable UUID id) {
        Customer customer = customerService.getById(id);
        return ApiResponse.success(full(customer, addressService.listByCustomer(id)));
    }

    @GetMapping("/parents")
    @Operation(summary = "List parent customers",
            description = "Every business customer that has at least one child customer, for the "
                    + "parent-customer pickers on the reports.")
    public ApiResponse<List<CustomerSummaryResponse>> parents() {
        return ApiResponse.success(customerService.parents().stream().map(mapper::toSummary).toList());
    }

    @GetMapping("/{id}/children")
    @Operation(summary = "List a parent's child customers")
    public ApiResponse<List<CustomerSummaryResponse>> children(@PathVariable UUID id) {
        Map<UUID, String> parentName = Map.of(id, customerService.getById(id).displayName());
        return ApiResponse.success(customerService.children(id).stream()
                .map(c -> mapper.toSummary(c, parentName)).toList());
    }

    /** Body of {@code POST /customers/{id}/children}. */
    public record AddChildCustomersRequest(
            @jakarta.validation.constraints.NotEmpty @jakarta.validation.constraints.Size(max = 500)
            List<UUID> childIds) {
    }

    @PostMapping("/{id}/children")
    @Operation(summary = "Add child customers",
            description = "Makes every listed business customer a child of this one, moving any that "
                    + "had another parent. All or none: one refused customer adds nobody.")
    public ApiResponse<List<CustomerSummaryResponse>> addChildren(
            @PathVariable UUID id, @Valid @RequestBody AddChildCustomersRequest request) {
        Map<UUID, String> parentName = Map.of(id, customerService.getById(id).displayName());
        List<Customer> added = customerService.addChildren(id, request.childIds());
        return ApiResponse.success(added.stream().map(c -> mapper.toSummary(c, parentName)).toList(),
                added.size() + " child customer(s) added");
    }

    @DeleteMapping("/{id}/children/{childId}")
    @Operation(summary = "Remove a child customer", description = "Unlinks it; the customer itself stays.")
    public ApiResponse<Void> removeChild(@PathVariable UUID id, @PathVariable UUID childId) {
        customerService.removeChild(id, childId);
        return ApiResponse.success(null, "Child customer removed");
    }

    /** The full response, with the parent's name and the child count. */
    private CustomerResponse full(Customer c, List<com.courier.modules.customer.domain.CustomerAddress> addresses) {
        String parentName = c.getParentCustomerId() == null ? null
                : customerService.getById(c.getParentCustomerId()).displayName();
        return mapper.toResponse(c, addresses, parentName, customerService.children(c.getId()).size());
    }

    @GetMapping
    @Operation(summary = "List customers",
            description = """
                    Paged, sorted, filtered, searchable. Sort: `customerCode`, `firstName`,
                    `lastName`, `mobile`, `customerType`, `status`, `createdDate`,
                    `updatedDate`. `size` capped at 100.
                    """)
    public ApiResponse<PageResponse<CustomerSummaryResponse>> list(
            @Valid @ParameterObject CustomerSearchRequest search,
            @ParameterObject @PageableDefault(size = 20, sort = "customerCode") Pageable pageable) {
        Page<Customer> page = customerService.search(mapper.toCriteria(search), sanitise(pageable));
        Map<UUID, String> parentNames = new java.util.HashMap<>();
        if (page.stream().anyMatch(c -> c.getParentCustomerId() != null)) {
            customerService.parents().forEach(p -> parentNames.put(p.getId(), p.displayName()));
        }
        return ApiResponse.success(PageResponse.from(page, c -> mapper.toSummary(c, parentNames)));
    }

    @PatchMapping("/{id}/activate")
    @Operation(summary = "Activate a customer", description = "`COMPANY_ADMIN` or `BRANCH_MANAGER`. Idempotent.")
    public ApiResponse<CustomerResponse> activate(@PathVariable UUID id) {
        Customer activated = customerService.activate(id);
        return ApiResponse.success(
                mapper.toResponse(activated, addressService.listByCustomer(id)), "Customer activated");
    }

    @PatchMapping("/{id}/deactivate")
    @Operation(summary = "Deactivate a customer",
            description = "`COMPANY_ADMIN` or `BRANCH_MANAGER`. Withdraws it from the booking "
                    + "pickers; past shipments referencing it are unaffected. Idempotent.")
    public ApiResponse<CustomerResponse> deactivate(@PathVariable UUID id) {
        Customer deactivated = customerService.deactivate(id);
        return ApiResponse.success(
                mapper.toResponse(deactivated, addressService.listByCustomer(id)), "Customer deactivated");
    }

    // -------------------------------------------------------------------- addresses

    @PostMapping("/{id}/addresses")
    @Operation(summary = "Add an address to a customer",
            description = "Each geography id, if given, must exist in the shared global "
                    + "masters. Setting `isDefaultPickup`/`isDefaultDelivery` clears that "
                    + "flag on the customer's other addresses. A duplicate of an existing "
                    + "address (same lines and pincode) is refused.")
    public ResponseEntity<ApiResponse<CustomerAddressResponse>> addAddress(
            @PathVariable UUID id, @Valid @RequestBody CreateCustomerAddressRequest request) {
        CustomerAddress created = addressService.create(id, mapper.toCommand(request));
        return ResponseEntity
                .created(UriComponentsBuilder.fromPath("/api/v1/customers/{id}/addresses/{addressId}")
                        .buildAndExpand(id, created.getId()).toUri())
                .body(ApiResponse.success(mapper.toResponse(created), "Address added"));
    }

    @PutMapping("/{id}/addresses/{addressId}")
    @Operation(summary = "Update a customer address",
            description = "Full replacement. `version` required; a stale value returns 409.")
    public ApiResponse<CustomerAddressResponse> updateAddress(
            @PathVariable UUID id, @PathVariable UUID addressId,
            @Valid @RequestBody UpdateCustomerAddressRequest request) {
        CustomerAddress updated = addressService.update(id, addressId, mapper.toCommand(request));
        return ApiResponse.success(mapper.toResponse(updated), "Address updated");
    }

    @DeleteMapping("/{id}/addresses/{addressId}")
    @Operation(summary = "Delete a customer address",
            description = "Soft delete. `COMPANY_ADMIN` only.")
    public ResponseEntity<ApiResponse<Void>> deleteAddress(
            @PathVariable UUID id, @PathVariable UUID addressId) {
        addressService.delete(id, addressId);
        return ResponseEntity.status(HttpStatus.OK).body(ApiResponse.success("Address deleted"));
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
        Sort sort = orders.isEmpty() ? Sort.by(Sort.Order.asc("customerCode")) : Sort.by(orders);
        // id last: rows that tie on the chosen sort must not move between pages.
        return PageRequest.of(pageable.getPageNumber(), size, sort.and(Sort.by("id")));
    }
}
