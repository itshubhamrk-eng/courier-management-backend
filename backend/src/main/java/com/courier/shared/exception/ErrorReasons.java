package com.courier.shared.exception;

import com.courier.shared.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonMappingException;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Turns framework and database failures into a reason staff can act on. */
final class ErrorReasons {

    private ErrorReasons() {
    }

    /** "Invoice number is required; Driver mobile is not valid". */
    static String validation(List<ApiResponse.FieldError> errors) {
        if (errors == null || errors.isEmpty()) {
            return ErrorCode.VALIDATION_FAILED.getDefaultMessage();
        }
        return errors.stream().map(e -> sentence(e.field(), e.message())).distinct().collect(Collectors.joining("; "));
    }

    private static String sentence(String field, String message) {
        String label = label(field);
        if (message == null || message.isBlank()) {
            return label + " is not valid";
        }
        String text = switch (message) {
            case "must not be null", "must not be blank", "must not be empty" -> "is required";
            default -> message;
        };
        if (text.startsWith("size must be between 0 and ")) {
            text = "is too long (most allowed: " + text.substring("size must be between 0 and ".length()) + ")";
        }
        // A rule written as a whole sentence already names what is wrong.
        return Character.isUpperCase(text.charAt(0)) ? text : label + " " + text;
    }

    /** {@code items[2].invoiceNumber} gives "Invoice number (row 3)"; {@code bookingBranchId} gives "Booking branch". */
    static String label(String path) {
        if (path == null || path.isBlank()) {
            return "A field";
        }
        String[] parts = path.split("\\.");
        String last = parts[parts.length - 1];
        java.util.regex.Matcher row = java.util.regex.Pattern.compile("\\[(\\d+)]").matcher(path);
        String suffix = row.find() ? " (row " + (Long.parseLong(row.group(1)) + 1) + ")" : "";
        String words = last.replaceAll("\\[\\d*]", "").replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                .replaceAll("(?i) ids?$", "").toLowerCase(Locale.ROOT).trim();
        if (words.isEmpty()) {
            return "A field" + suffix;
        }
        return Character.toUpperCase(words.charAt(0)) + words.substring(1) + suffix;
    }

    /** Names the field whose value has the wrong form; the value itself is never repeated. */
    static String unreadable(Throwable cause) {
        if (cause instanceof JsonMappingException mapping && !mapping.getPath().isEmpty()) {
            String field = mapping.getPath().stream().map(JsonMappingException.Reference::getFieldName)
                    .filter(java.util.Objects::nonNull).reduce((a, b) -> b).orElse(null);
            return label(field) + " is not in the right form";
        }
        return "Request body is missing or malformed";
    }

    /** Names the kind of conflict from the MySQL error code, never the value or the constraint. */
    static String dataConflict(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                return switch (sql.getErrorCode()) {
                    case 1062 -> "A record with the same details already exists.";
                    case 1451 -> "This record is used by other records, so it cannot be deleted or changed.";
                    case 1452 -> "Something selected here no longer exists. Reload the page and select it again.";
                    case 1406 -> "One of the values is too long. Shorten it and try again.";
                    case 1048, 1364 -> "A required value is missing. Fill every required field and try again.";
                    case 1264 -> "One of the numbers is too large.";
                    default -> "The operation conflicts with existing data";
                };
            }
        }
        return "The operation conflicts with existing data";
    }
}
