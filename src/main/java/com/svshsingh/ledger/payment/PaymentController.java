package com.svshsingh.ledger.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class PaymentController {

  private final PaymentService payments;
  private final PaymentStore store;

  PaymentController(PaymentService payments, PaymentStore store) {
    this.payments = payments;
    this.store = store;
  }

  /** 201 for a new payment, 200 with the original payment when the same request is sent again. */
  @PostMapping("/payments")
  ResponseEntity<Payment> pay(
      @RequestHeader("Idempotency-Key") @Pattern(regexp = "[A-Za-z0-9_-]{8,64}") String key,
      @Valid @RequestBody PaymentRequest request,
      Authentication user) {
    boolean teller = user.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_TELLER"));
    PaymentService.Result result = payments.pay(new Payer(user.getName(), teller), key, request);
    return ResponseEntity.status(result.repeated() ? HttpStatus.OK : HttpStatus.CREATED).body(result.payment());
  }

  @GetMapping("/accounts")
  List<Account> accounts(Authentication user) {
    return store.accountsOf(user.getName());
  }

  @GetMapping("/accounts/{number}/entries")
  List<PaymentStore.Entry> entries(
      @PathVariable String number,
      @RequestParam(defaultValue = "" + Long.MAX_VALUE) long before,
      Authentication user) {
    return store.entries(user.getName(), number, before);
  }
}
