package com.svshsingh.ledger.payment;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** @param amount in minor units, for example pence */
public record PaymentRequest(
    @NotNull @Pattern(regexp = "[A-Z0-9]{8,34}") String from,
    @NotNull @Pattern(regexp = "[A-Z0-9]{8,34}") String to,
    @Positive @Max(1_000_000_000_000L) long amount,
    @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
    @NotNull @Size(max = 140) String reference) {}
