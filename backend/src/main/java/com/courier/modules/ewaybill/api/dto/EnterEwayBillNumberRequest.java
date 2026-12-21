package com.courier.modules.ewaybill.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/** @param validUntil optional: as the portal shows it */
public record EnterEwayBillNumberRequest(@NotBlank @Size(max = 30) String ewayBillNumber, Instant validUntil) {
}
