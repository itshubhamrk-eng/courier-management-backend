package com.courier.modules.shipment.api.dto;

import java.time.Instant;
import java.util.List;

/**
 * One line of a shipment's History: something that happened to it, who did it (and from which
 * branch or hub), when, and — for edits — each field's old and new value.
 *
 * @param kind     BOOKED, STATUS, EDIT, FILE, VIEW or OTHER — for grouping and the "show views" toggle
 * @param title    short readable name of the action, e.g. "Shipment edited" or "Status: Dispatched"
 * @param location for status steps, the branch / hub where it happened
 * @param changes  field-level old → new; empty when the action carries no values
 */
public record ShipmentActivityEntryResponse(
        Instant occurredAt,
        String action,
        String kind,
        String title,
        String description,
        String userName,
        String userEmail,
        String userBranch,
        String location,
        String remarks,
        List<Change> changes,
        String ipAddress,
        String device) {

    public record Change(String field, Object oldValue, Object newValue) {
    }
}
