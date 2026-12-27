package com.svshsingh.ledger.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.svshsingh.ledger.payment.Account.Kind;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionOperations;

/** The rules, without a database. LedgerIT checks that they hold when requests collide. */
class PaymentServiceTest {

  private static final Payer ASHA = new Payer("asha", false);
  private static final Account A = new Account(1, "AAAA0001", "asha", Kind.CUSTOMER, "GBP", 500);
  private static final Account B = new Account(2, "BBBB0001", "ravi", Kind.CUSTOMER, "GBP", 0);
  private static final Account EUR = new Account(3, "CCCC0001", "asha", Kind.CUSTOMER, "EUR", 500);
  private static final Account BANK = new Account(4, "SETTLEMENT", "asha", Kind.SETTLEMENT, "GBP", -900);

  private final PaymentStore store = mock(PaymentStore.class);
  private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
  private final PaymentService service =
      new PaymentService(store, TransactionOperations.withoutTransaction(), metrics);

  @BeforeEach
  void accounts() {
    for (Account a : new Account[] {A, B, EUR, BANK}) {
      when(store.lock(a.number())).thenReturn(Optional.of(a));
    }
  }

  private static PaymentRequest request(Account from, Account to, long amount) {
    return new PaymentRequest(from.number(), to.number(), amount, "GBP", "rent");
  }

  private static Payment paid(PaymentRequest r) {
    return new Payment(UUID.randomUUID(), r.from(), r.to(), r.amount(), r.currency(), r.reference(), Instant.EPOCH);
  }

  @Test
  void takesFromOneAccountAndGivesToTheOther() {
    PaymentRequest whole = request(A, B, 500);
    Payment payment = paid(whole);
    when(store.payment(any())).thenReturn(payment);

    assertThat(service.pay(ASHA, "key-0001", whole)).isEqualTo(new PaymentService.Result(payment, false));
    verify(store).post(any(), eq(A), eq(-500L));
    verify(store).post(any(), eq(B), eq(500L));
    assertThat(metrics.counter("payments", "repeated", "false").count()).isEqualTo(1);
  }

  @Test
  void locksAccountsInTheSameOrderInBothDirections() {
    Account richB = new Account(2, B.number(), "ravi", Kind.CUSTOMER, "GBP", 10);
    when(store.lock(B.number())).thenReturn(Optional.of(richB));
    service.pay(ASHA, "key-0001", request(A, B, 1));
    service.pay(new Payer("ravi", false), "key-0002", request(B, A, 1));

    InOrder order = inOrder(store);
    for (int i = 0; i < 2; i++) {
      order.verify(store).lock(A.number());
      order.verify(store).lock(B.number());
    }
    verify(store).post(any(), eq(richB), eq(-1L));
  }

  @Test
  void refusesMoreThanTheBalance() {
    assertRejected(ASHA, request(A, B, 501), "Insufficient funds");
  }

  @Test
  void refusesTheSameAccountTwice() {
    assertRejected(ASHA, request(A, A, 1), "the same");
  }

  @Test
  void refusesAnotherCurrency() {
    assertRejected(ASHA, request(A, EUR, 1), "must be in GBP");
    assertRejected(ASHA, request(EUR, A, 1), "must be in GBP");
  }

  @Test
  void doesNotRevealAccountsOfOthers() {
    assertRejected(new Payer("ravi", false), request(A, B, 1), "No account AAAA0001");
    when(store.lock("AAAA0001")).thenReturn(Optional.empty());
    assertRejected(ASHA, request(A, B, 1), "No account AAAA0001");
  }

  @Test
  void onlyATellerPaysFromTheSettlementAccount() {
    assertRejected(ASHA, request(BANK, A, 1), "No account SETTLEMENT");
    service.pay(new Payer("tina", true), "key-0001", request(BANK, A, 1));
    verify(store).post(any(), eq(BANK), eq(-1L));
  }

  @Test
  void aRepeatReturnsTheFirstPayment() {
    PaymentRequest r = request(A, B, 100);
    Payment first = paid(r);
    keyIsUsed(first);

    assertThat(service.pay(ASHA, "key-0001", r)).isEqualTo(new PaymentService.Result(first, true));
    verify(store, never()).post(any(), any(), anyLong());
    assertThat(metrics.counter("payments", "repeated", "true").count()).isEqualTo(1);
  }

  @Test
  void aKeyCannotBeReusedForAnotherPayment() {
    keyIsUsed(paid(request(A, B, 100)));
    assertRejected(ASHA, request(A, B, 101), "different payment");
  }

  private void keyIsUsed(Payment first) {
    doThrow(new DuplicateKeyException("uq_payment_key"))
        .when(store).insertPayment(any(), any(), any(), any(), any(), any());
    when(store.findByKey("asha", "key-0001")).thenReturn(Optional.of(first));
  }

  private void assertRejected(Payer payer, PaymentRequest r, String reason) {
    assertThatThrownBy(() -> service.pay(payer, "key-0001", r))
        .isInstanceOf(PaymentRejected.class).hasMessageContaining(reason);
    verify(store, never()).post(any(), any(), anyLong());
  }
}
