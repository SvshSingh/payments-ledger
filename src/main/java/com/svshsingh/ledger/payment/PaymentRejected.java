package com.svshsingh.ledger.payment;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Nothing was written. The caller can correct the request, or try again later with the same key. */
public class PaymentRejected extends ResponseStatusException {

  PaymentRejected(HttpStatus status, String reason) {
    super(status, reason);
  }
}
