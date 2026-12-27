package com.svshsingh.ledger.payment;

public record Account(long id, String number, String owner, Kind kind, String currency, long balance) {

  public enum Kind { CUSTOMER, SETTLEMENT }

  boolean canPay(long amount) {
    return kind == Kind.SETTLEMENT || balance >= amount;
  }

  /** Customers pay from their own accounts. Only a teller moves money in from the settlement account. */
  boolean mayBeDebitedBy(Payer payer) {
    return kind == Kind.SETTLEMENT ? payer.teller() : owner.equals(payer.name());
  }
}
