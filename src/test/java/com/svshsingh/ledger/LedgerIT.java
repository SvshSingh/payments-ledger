package com.svshsingh.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The whole service over HTTP, against a real SQL Server. */
@Testcontainers
@ActiveProfiles("demo")
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class LedgerIT {

  private static final String BANK = "SETTLEMENTGBP";
  private static final String ASHA = "GB00ASHA0001";
  private static final String RAVI = "GB00RAVI0001";
  private static final LocalDate YESTERDAY = LocalDate.now(ZoneOffset.UTC).minusDays(1);

  @Container
  @ServiceConnection
  static final MSSQLServerContainer<?> SQL_SERVER =
      new MSSQLServerContainer<>("mcr.microsoft.com/mssql/server:2022-latest").acceptLicense();

  @TempDir
  static Path files;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("ledger.bank-files", () -> files.toString());
  }

  @Autowired TestRestTemplate http;
  @Autowired JdbcClient db;

  @BeforeEach
  void emptyLedger() {
    for (String table : List.of("mismatch", "bank_line", "ledger_entry", "payment")) {
      db.sql("DELETE FROM " + table).update();
    }
    db.sql("UPDATE account SET balance = 0").update();
  }

  // --- payments

  @Test
  void moneyMovesAndBothSidesAreRecorded() {
    deposit(ASHA, 1000);
    assertThat(pay("asha", key(), ASHA, RAVI, 300).getStatusCode().value()).isEqualTo(201);

    assertThat(balance(ASHA)).isEqualTo(700);
    assertThat(balance(RAVI)).isEqualTo(300);
    String entries = call("asha", HttpMethod.GET, "/api/accounts/" + ASHA + "/entries", null, String.class).getBody();
    assertThat(entries).contains("\"amount\":-300", "\"amount\":1000");
    booksBalance();
  }

  @Test
  void tenCopiesOfOneRequestPayOnce() throws Exception {
    deposit(ASHA, 1000);
    String key = key();
    List<ResponseEntity<Map>> answers = together(10, i -> pay("asha", key, ASHA, RAVI, 1000));

    assertThat(answers).extracting(a -> a.getStatusCode().value()).containsOnlyOnce(201).containsOnly(200, 201);
    assertThat(answers).extracting(a -> a.getBody().get("id")).containsOnly(answers.get(0).getBody().get("id"));
    assertThat(balance(RAVI)).isEqualTo(1000);
    booksBalance();
  }

  @Test
  void aKeyBelongsToOnePayment() {
    deposit(ASHA, 1000);
    String key = key();
    pay("asha", key, ASHA, RAVI, 100);
    assertThat(pay("asha", key, ASHA, RAVI, 200).getStatusCode().value()).isEqualTo(422);
    assertThat(balance(RAVI)).isEqualTo(100);
  }

  @Test
  void tenPaymentsCannotSpendTheSameMoney() throws Exception {
    deposit(ASHA, 100);
    List<ResponseEntity<Map>> answers = together(10, i -> pay("asha", key(), ASHA, RAVI, 100));

    assertThat(answers).extracting(a -> a.getStatusCode().value()).containsOnlyOnce(201).containsOnly(201, 422);
    assertThat(balance(ASHA)).isZero();
    booksBalance();
  }

  @Test
  void paymentsInBothDirectionsDoNotDeadlock() throws Exception {
    deposit(ASHA, 100_000);
    deposit(RAVI, 100_000);
    Random random = new Random(7);
    int[] amounts = random.ints(300, 1, 200).toArray();
    List<ResponseEntity<Map>> answers = together(300, i -> i % 2 == 0
        ? pay("asha", key(), ASHA, RAVI, amounts[i]) : pay("ravi", key(), RAVI, ASHA, amounts[i]));

    assertThat(answers).extracting(a -> a.getStatusCode().value()).containsOnly(201);
    assertThat(balance(ASHA) + balance(RAVI)).isEqualTo(200_000);
    booksBalance();
  }

  // --- who may do what

  @Test
  void accessFollowsTheRole() {
    deposit(ASHA, 100);
    assertThat(http.getForEntity("/api/accounts", String.class).getStatusCode().value()).isEqualTo(401);
    assertThat(http.postForEntity("/api/login", Map.of("username", "asha", "password", "wrong"), String.class)
        .getStatusCode().value()).isEqualTo(401);
    assertThat(pay("ravi", key(), ASHA, RAVI, 50).getStatusCode().value()).isEqualTo(404);
    assertThat(pay("asha", key(), BANK, ASHA, 50).getStatusCode().value()).isEqualTo(404);
    assertThat(pay("omar", key(), ASHA, RAVI, 50).getStatusCode().value()).isEqualTo(403);
    assertThat(call("asha", HttpMethod.GET, "/api/mismatches", null, String.class).getStatusCode().value())
        .isEqualTo(403);
    assertThat(call("ravi", HttpMethod.GET, "/api/accounts/" + ASHA + "/entries", null, String.class).getBody())
        .isEqualTo("[]");
  }

  @Test
  void badRequestsAreRefused() {
    assertThat(pay("asha", "short", ASHA, RAVI, 1).getStatusCode().value()).isEqualTo(400);
    assertThat(pay("asha", key(), ASHA, RAVI, -1).getStatusCode().value()).isEqualTo(400);
    assertThat(pay("asha", key(), ASHA, "x' OR 1=1", 1).getStatusCode().value()).isEqualTo(400);
  }

  // --- reconciliation

  @Test
  void findsEveryKindOfMismatch() throws IOException {
    String same = deposit(ASHA, 100);
    String different = deposit(ASHA, 200);
    String missing = deposit(ASHA, 300);
    String twice = deposit(ASHA, 400);
    pay("asha", key(), ASHA, RAVI, 50); // stays inside the bank, so it is not expected in the file
    db.sql("UPDATE payment SET created_at = ?").param(YESTERDAY.atTime(23, 59)).update();
    String unknown = UUID.randomUUID().toString();
    bankFile(same + ",100,GBP", different + ",201,GBP", twice + ",400,GBP", twice + ",400,GBP",
        unknown + ",5,GBP", "#broken");

    assertThat(reconcile()).isEqualTo(204);
    List<Map> found = mismatches();
    assertThat(found).extracting(m -> m.get("kind")).containsExactlyInAnyOrder(
        "DIFFERENT", "MISSING_AT_BANK", "REPEATED_AT_BANK", "MISSING_IN_LEDGER", "UNREADABLE");
    assertThat(detail(found, "MISSING_AT_BANK")).containsIgnoringCase(missing);
    assertThat(detail(found, "DIFFERENT")).contains("ledger 200 GBP, bank 201 GBP");
    assertThat(detail(found, "UNREADABLE")).isEqualTo("line 7: #broken");

    // The same file changes nothing. A corrected file runs again and keeps what an operator resolved.
    int id = (int) found.stream().filter(m -> m.get("kind").equals("UNREADABLE")).findFirst().orElseThrow().get("id");
    assertThat(resolve(id)).isEqualTo(204);
    assertThat(resolve(id)).isEqualTo(409);
    assertThat(reconcile()).isEqualTo(204);
    assertThat(mismatches()).hasSize(4);
    bankFile(same + ",100,GBP", different + ",200,GBP", missing + ",300,GBP", twice + ",400,GBP", "", "#broken");
    assertThat(reconcile()).isEqualTo(204);
    assertThat(mismatches()).extracting(m -> m.get("detail")).containsExactly("line 6: ");
  }

  @Test
  void loadsALargeFileCompletely() throws IOException {
    int lines = 20_000;
    List<String> file = new ArrayList<>();
    for (int i = 0; i < lines; i++) {
      file.add(UUID.randomUUID() + "," + (i + 1) + ",GBP");
    }
    bankFile(file.toArray(String[]::new));
    assertThat(reconcile()).isEqualTo(204);
    assertThat(db.sql("SELECT COUNT(*) FROM bank_line").query(Integer.class).single()).isEqualTo(lines);
    assertThat(db.sql("SELECT SUM(amount) FROM bank_line").query(Long.class).single())
        .isEqualTo(lines * (lines + 1L) / 2);
  }

  @Test
  void aFailedRunCanBeRepeated() throws IOException {
    bankFile(UUID.randomUUID() + ",5,GBP", UUID.randomUUID() + ",6,GBP");
    db.sql("EXEC sp_rename 'mismatch', 'mismatch_away'").update();
    try {
      assertThat(reconcile()).isEqualTo(500); // the file is loaded, the comparison fails
    } finally {
      db.sql("EXEC sp_rename 'mismatch_away', 'mismatch'").update();
    }
    assertThat(reconcile()).isEqualTo(204);
    assertThat(db.sql("SELECT COUNT(*) FROM bank_line").query(Integer.class).single()).isEqualTo(2);
    assertThat(mismatches()).hasSize(2);
  }

  @Test
  void runsStartedTogetherDoTheWorkOnce() throws Exception {
    bankFile(UUID.randomUUID() + ",5,GBP", UUID.randomUUID() + ",6,GBP");
    assertThat(together(6, i -> reconcile())).contains(204).containsOnly(204, 409);
    assertThat(mismatches()).hasSize(2);
  }

  @Test
  void saysWhyItCannotReconcile() throws IOException {
    Files.deleteIfExists(files.resolve(YESTERDAY + ".csv"));
    assertThat(reconcile()).isEqualTo(404);
    Files.writeString(files.resolve(YESTERDAY + ".csv"), "id;amount\n");
    assertThat(reconcile()).isEqualTo(422);
    assertThat(call("omar", HttpMethod.POST, "/api/reconciliations/" + YESTERDAY.plusDays(1), null, String.class)
        .getStatusCode().value()).isEqualTo(422);
  }

  // --- helpers

  private interface Numbered<T> {
    T call(int i);
  }

  private static <T> List<T> together(int n, Numbered<T> request) throws Exception {
    try (ExecutorService threads = Executors.newFixedThreadPool(10)) {
      List<Callable<T>> calls = new ArrayList<>();
      for (int i = 0; i < n; i++) {
        int number = i;
        calls.add(() -> request.call(number));
      }
      List<T> answers = new ArrayList<>();
      for (Future<T> f : threads.invokeAll(calls)) {
        answers.add(f.get());
      }
      return answers;
    }
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }

  private <T> ResponseEntity<T> call(String user, HttpMethod method, String path, Object body, Class<T> type) {
    return call(user, method, path, body, type, new HttpHeaders());
  }

  private <T> ResponseEntity<T> call(
      String user, HttpMethod method, String path, Object body, Class<T> type, HttpHeaders headers) {
    Map<?, ?> login = http.postForObject(
        "/api/login", Map.of("username", user, "password", user + "-demo"), Map.class);
    headers.setBearerAuth((String) login.get("token"));
    return http.exchange(path, method, new HttpEntity<>(body, headers), type);
  }

  private ResponseEntity<Map> pay(String user, String key, String from, String to, long amount) {
    HttpHeaders headers = new HttpHeaders();
    headers.set("Idempotency-Key", key);
    return call(user, HttpMethod.POST, "/api/payments",
        Map.of("from", from, "to", to, "amount", amount, "currency", "GBP", "reference", "test"), Map.class, headers);
  }

  private String deposit(String to, long amount) {
    ResponseEntity<Map> answer = pay("tina", key(), BANK, to, amount);
    assertThat(answer.getStatusCode().value()).isEqualTo(201);
    return (String) answer.getBody().get("id");
  }

  private long balance(String number) {
    return db.sql("SELECT balance FROM account WHERE number = ?").param(number).query(Long.class).single();
  }

  /** Every balance equals the sum of its entries, and all entries together add up to nothing. */
  private void booksBalance() {
    assertThat(db.sql("""
            SELECT COUNT(*) FROM account a
            WHERE a.balance <> (SELECT COALESCE(SUM(e.amount), 0) FROM ledger_entry e WHERE e.account_id = a.id)""")
        .query(Integer.class).single()).isZero();
    assertThat(db.sql("SELECT COALESCE(SUM(amount), 0) FROM ledger_entry").query(Long.class).single()).isZero();
  }

  private void bankFile(String... lines) throws IOException {
    Files.writeString(files.resolve(YESTERDAY + ".csv"),
        "payment_id,amount,currency\n" + String.join("\n", lines) + "\n");
  }

  private int reconcile() {
    return call("omar", HttpMethod.POST, "/api/reconciliations/" + YESTERDAY, null, String.class)
        .getStatusCode().value();
  }

  private int resolve(int id) {
    return call("omar", HttpMethod.POST, "/api/mismatches/" + id + "/resolve", Map.of("note", "Asked the bank"),
        String.class).getStatusCode().value();
  }

  private List<Map> mismatches() {
    return List.of(call("omar", HttpMethod.GET, "/api/mismatches", null, Map[].class).getBody());
  }

  private static String detail(List<Map> found, String kind) {
    return (String) found.stream().filter(m -> m.get("kind").equals(kind)).findFirst().orElseThrow().get("detail");
  }
}
