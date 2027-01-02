package com.courier.shared.exception;

import com.courier.shared.api.ApiResponse.FieldError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Error reasons shown to staff")
class ErrorReasonsTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("names the field and what is wrong with it")
    void validation() {
        assertThat(ErrorReasons.validation(List.of(
                new FieldError("bookingBranchId", "must not be null", null),
                new FieldError("items[1].invoiceNumber", "size must be between 0 and 50", null),
                new FieldError("driverMobile", "Driver contact number is not valid", null),
                new FieldError("fuelCost", "must be greater than or equal to 0", null))))
                .isEqualTo("Booking branch is required; Invoice number (row 2) is too long (most allowed: 50); "
                        + "Driver contact number is not valid; Fuel cost must be greater than or equal to 0");
        assertThat(ErrorReasons.validation(List.of())).isEqualTo("Request validation failed");
    }

    @Test
    @DisplayName("says what kind of database conflict it was, never the value")
    void dataConflict() {
        assertThat(conflict(1062)).isEqualTo("A record with the same details already exists.");
        assertThat(conflict(1451)).contains("used by other records");
        assertThat(conflict(1406)).contains("too long");
        assertThat(conflict(9999)).isEqualTo("The operation conflicts with existing data");
    }

    private static String conflict(int code) {
        return ErrorReasons.dataConflict(new DataIntegrityViolationException("x",
                new SQLException("Duplicate entry 'secret' for key 'uk'", "23000", code)));
    }

    @Test
    @DisplayName("passes on our own permission reason, hides Spring's generic one")
    void accessDenied() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/x");
        assertThat(handler.handleAccessDenied(new AccessDeniedException("Hub Out Scan permission is needed."), request)
                .getBody().message()).isEqualTo("Hub Out Scan permission is needed.");
        assertThat(handler.handleAccessDenied(new AccessDeniedException("Access Denied"), request)
                .getBody().message()).isEqualTo(ErrorCode.ACCESS_DENIED.getDefaultMessage());
    }

    record Vehicle(Integer wheels) {
    }

    @Test
    @DisplayName("names the field with a value of the wrong form, not the value")
    void unreadable() {
        Throwable cause = org.assertj.core.api.Assertions.catchThrowable(() ->
                new com.fasterxml.jackson.databind.ObjectMapper().readValue("{\"wheels\":\"secret\"}", Vehicle.class));
        assertThat(ErrorReasons.unreadable(cause)).isEqualTo("Wheels is not in the right form");
        assertThat(ErrorReasons.unreadable(null)).isEqualTo("Request body is missing or malformed");
    }
}
