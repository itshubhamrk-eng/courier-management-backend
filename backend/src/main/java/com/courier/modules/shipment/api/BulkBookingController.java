package com.courier.modules.shipment.api;

import com.courier.modules.shipment.api.dto.BulkBookingDtos.BulkBookingRequest;
import com.courier.modules.shipment.api.dto.BulkBookingDtos.BulkParseResponse;
import com.courier.modules.shipment.api.dto.BulkBookingDtos.BulkRowDto;
import com.courier.modules.shipment.application.bulk.BulkBookingExcel;
import com.courier.modules.shipment.application.bulk.BulkBookingService;
import com.courier.modules.shipment.application.bulk.BulkMode;
import com.courier.modules.shipment.application.bulk.BulkParseResult;
import com.courier.modules.shipment.application.bulk.BulkRowCheck;
import com.courier.modules.shipment.application.bulk.BulkRowResult;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.exception.BusinessRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Bulk Booking: book many shipments from one Excel file. The screen uploads the file
 * ({@code parse}), shows the rows for editing, checks them ({@code validate}) and books
 * the ready ones ({@code book}) — each row on its own, through the single-booking code.
 */
@RestController
@RequestMapping("/api/v1/shipments/bulk")
@Tag(name = "Bulk Booking", description = "Book many shipments from one Excel file")
public class BulkBookingController {

    private static final String CAN_BULK_BOOK = "@ticks.can('quick-booking', 'CREATE')";
    private static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final BulkBookingExcel excel;
    private final BulkBookingService service;

    public BulkBookingController(BulkBookingExcel excel, BulkBookingService service) {
        this.excel = excel;
        this.service = service;
    }

    @GetMapping("/template")
    @PreAuthorize(CAN_BULK_BOOK)
    @Operation(summary = "Download the Bulk Booking Excel template",
            description = "TBB files have no sender columns: the picked customer is the sender of every row.")
    public ResponseEntity<byte[]> template(@RequestParam BulkMode mode) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"bulk-booking-" + mode.name().toLowerCase(Locale.ROOT) + ".xlsx\"")
                .contentType(XLSX)
                .body(excel.template(mode));
    }

    @PostMapping(value = "/parse", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(CAN_BULK_BOOK)
    @Operation(summary = "Read a Bulk Booking file into rows",
            description = "Nothing is checked or saved: the rows come back as text for the screen to show. "
                    + "At most 500 rows and 5 MB.")
    public ApiResponse<BulkParseResponse> parse(@RequestParam("file") MultipartFile file,
                                                @RequestParam BulkMode mode) {
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new BusinessRuleException("The file is larger than 5 MB.");
        }
        BulkParseResult result;
        try (InputStream in = file.getInputStream()) {
            result = excel.parse(in, mode);
        } catch (IOException e) {
            throw new BusinessRuleException("The uploaded file could not be read. Please retry.");
        }
        return ApiResponse.success(new BulkParseResponse(
                result.rows().stream().map(BulkRowDto::of).toList(), result.fileErrors()));
    }

    @PostMapping("/validate")
    @Operation(summary = "Check Bulk Booking rows",
            description = "Each row is priced and checked exactly as a single booking would be; nothing is saved.")
    public ApiResponse<List<BulkRowCheck>> validate(@Valid @RequestBody BulkBookingRequest request) {
        return ApiResponse.success(service.validate(request.mode(), request.branchId(), request.customerId(), request.bookedAt(),
                request.onBehalfOfBranchId(), request.toRows()));
    }

    @PostMapping("/book")
    @Operation(summary = "Book Bulk Booking rows",
            description = "At most 50 rows per call. Each row is booked on its own: one failing row does not "
                    + "undo the others. Returns each row's shipment number or why it was not booked.")
    public ApiResponse<List<BulkRowResult>> book(@Valid @RequestBody BulkBookingRequest request) {
        return ApiResponse.success(service.book(request.mode(), request.branchId(), request.customerId(), request.bookedAt(),
                request.onBehalfOfBranchId(), request.toRows()));
    }
}
