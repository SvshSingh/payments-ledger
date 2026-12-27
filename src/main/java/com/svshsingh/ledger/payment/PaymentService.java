package com.svshsingh.ledger.payment;

import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Moves money between two accounts.
 *
 * <p>Two things must hold however many requests arrive at once: a request sent twice pays once, and no
 * customer account goes below zero.
 */
@Service
public class PaymentService {

  public record Result(Payment payment, boolean repeated) {}

  private final PaymentStore store;
  private final TransactionOperations transaction;
  private final MeterRegistry metrics;

  PaymentService(PaymentStore store, TransactionOperations transaction, MeterRegistry metrics) {
    this.store = store;
    this.transaction = transaction;
    this.metrics = metrics;
  }

  public Result pay(Payer payer, String key, PaymentRequest request) {
    Result result;
    try {
      result = new Result(transaction.execute(status -> transfer(payer, key, request)), false);
    } catch (DuplicateKeyException e) {
      // The transaction above has been rolled back. The payment made earlier with this key is committed.
      Payment earlier = store.findByKey(payer.name(), key).orElseThrow(() -> e);
      if (!earlier.matches(request)) {
        throw new PaymentRejected(UNPROCESSABLE_ENTITY, "This Idempotency-Key was used for a different payment");
      }
      result = new Result(earlier, true);
    }
    metrics.counter("payments", "repeated", String.valueOf(result.repeated())).increment();
    return result;
  }

  private Payment transfer(Payer payer, String key, PaymentRequest r) {
    if (r.from().equals(r.to())) {
      throw new PaymentRejected(UNPROCESSABLE_ENTITY, "The two accounts are the same");
    }
    // Everyone locks in the same order. Otherwise A->B and B->A could each hold one account and wait for the other.
    Map<String, Account> locked = new HashMap<>();
    Stream.of(r.from(), r.to()).sorted().forEach(number -> locked.put(number, find(number)));
    Account from = locked.get(r.from());
    Account to = locked.get(r.to());

    if (!from.mayBeDebitedBy(payer)) {
      throw unknown(r.from()); // the same answer as for an account that does not exist
    }
    if (!from.currency().equals(r.currency()) || !to.currency().equals(r.currency())) {
      throw new PaymentRejected(UNPROCESSABLE_ENTITY, "Both accounts must be in " + r.currency());
    }
    // Before the balance check: a repeat of the payment that emptied the account must return that payment,
    // not "insufficient funds".
    UUID id = UUID.randomUUID();
    store.insertPayment(id, payer.name(), key, from, to, r);
    if (!from.canPay(r.amount())) {
      throw new PaymentRejected(UNPROCESSABLE_ENTITY, "Insufficient funds");
    }
    store.post(id, from, -r.amount());
    store.post(id, to, r.amount());
    return store.payment(id);
  }

  private Account find(String number) {
    return store.lock(number).orElseThrow(() -> unknown(number));
  }

  private static PaymentRejected unknown(String number) {
    return new PaymentRejected(NOT_FOUND, "No account " + number + " that you can use");
  }
}
