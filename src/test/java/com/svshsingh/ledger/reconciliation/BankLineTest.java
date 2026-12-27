package com.svshsingh.ledger.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BankLineTest {

  private static final String ID = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";

  @Test
  void readsALine() {
    String line = ID + ",1250,GBP";
    assertThat(BankLine.parse(line, 7)).isEqualTo(new BankLine(7, ID, 1250L, "GBP", line));
  }

  @ParameterizedTest
  @ValueSource(strings = {
    "", "# note", ID, ID + ",12.50,GBP", ID + ",0,GBP", ID + ",-5,GBP", ID + ",1250,gbp", ID + ",1250,GBP,extra",
    "1-1-1-1-1,1250,GBP", ID + ",9999999999999999999,GBP"
  })
  void keepsWhatItCannotRead(String line) {
    assertThat(BankLine.parse(line, 3)).isEqualTo(new BankLine(3, null, null, null, line));
  }

  @Test
  void cutsVeryLongUnreadableLines() {
    assertThat(BankLine.parse("x".repeat(5000), 1).raw()).hasSize(BankLine.RAW_LENGTH);
  }
}
