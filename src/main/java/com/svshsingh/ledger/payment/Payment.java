package com.svshsingh.ledger.payment;

import java.time.Instant;
import java.util.UUID;

public record Payment(
    UUID id, String from, String to, long amount, String currency, String reference, Instant createdAt) {

  boolean matches(PaymentRequest r) {
    return new PaymentRequest(from, to, amount, currency, reference).equals(r);
  }
}
