package com.securebank.transaction.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Inbound REST body for POST /api/transactions/transfer.
 *
 * <p>DTO ≠ entity. Validated with Jakarta Bean Validation so malformed requests are
 * rejected at the edge before any gRPC call is made.
 */
public record TransferRequestDto(

        @NotBlank
        String fromAccountId,

        @NotBlank
        String toAccountId,

        @NotNull
        @DecimalMin(value = "0.0001", message = "amount must be positive")
        BigDecimal amount,

        @NotBlank
        @Size(min = 3, max = 3, message = "currency must be a 3-letter ISO-4217 code")
        String currency,

        // Optional free-text shown on statements / passed to account-service.
        String description
) {
}
