package com.svshsingh.ledger.reconciliation;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One line of the bank's file: {@code payment_id,amount,currency}. Unreadable lines are kept, not dropped. */
record BankLine(int number, String paymentId, Long amount, String currency, String raw) {

  static final String HEADER = "payment_id,amount,currency";
  static final int RAW_LENGTH = 200;

  private static final Pattern FORMAT = Pattern.compile(
      "([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}),([1-9][0-9]{0,17}),([A-Z]{3})");

  static BankLine parse(String line, int number) {
    Matcher m = FORMAT.matcher(line);
    return m.matches()
        ? new BankLine(number, m.group(1), Long.valueOf(m.group(2)), m.group(3), line)
        : new BankLine(number, null, null, null, line.substring(0, Math.min(line.length(), RAW_LENGTH)));
  }
}
