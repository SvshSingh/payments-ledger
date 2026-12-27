package com.svshsingh.ledger.payment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PaymentStore {

  public record Entry(long id, UUID paymentId, long amount) {}

  private static final String PAYMENT = """
      SELECT p.id, f.number AS from_number, t.number AS to_number, p.amount, p.currency, p.reference, p.created_at
      FROM payment p JOIN account f ON f.id = p.from_account JOIN account t ON t.id = p.to_account
      """;

  private final JdbcClient db;

  PaymentStore(JdbcClient db) {
    this.db = db;
  }

  /** Reads an account and keeps it locked until the transaction ends, so its balance cannot change meanwhile. */
  Optional<Account> lock(String number) {
    return db.sql("SELECT * FROM account WITH (UPDLOCK, ROWLOCK) WHERE number = ?")
        .param(number).query(PaymentStore::account).optional();
  }

  List<Account> accountsOf(String owner) {
    return db.sql("SELECT * FROM account WHERE owner = ? ORDER BY number")
        .param(owner).query(PaymentStore::account).list();
  }

  /** @throws org.springframework.dao.DuplicateKeyException if this user has already used the key */
  void insertPayment(UUID id, String user, String key, Account from, Account to, PaymentRequest r) {
    db.sql("""
            INSERT INTO payment
              (id, submitted_by, idempotency_key, from_account, to_account, amount, currency, reference)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id.toString(), user, key, from.id(), to.id(), r.amount(), r.currency(), r.reference()).update();
  }

  /** Changes a balance and records why, always together. */
  void post(UUID payment, Account account, long amount) {
    db.sql("UPDATE account SET balance = balance + ? WHERE id = ?").params(amount, account.id()).update();
    db.sql("INSERT INTO ledger_entry (payment_id, account_id, amount) VALUES (?, ?, ?)")
        .params(payment.toString(), account.id(), amount).update();
  }

  Payment payment(UUID id) {
    return db.sql(PAYMENT + "WHERE p.id = ?").param(id.toString()).query(PaymentStore::payment).single();
  }

  Optional<Payment> findByKey(String user, String key) {
    return db.sql(PAYMENT + "WHERE p.submitted_by = ? AND p.idempotency_key = ?")
        .params(user, key).query(PaymentStore::payment).optional();
  }

  /** The newest 50 entries older than {@code before}. Paging by id stays fast and stable as entries are added. */
  List<Entry> entries(String owner, String number, long before) {
    return db.sql("""
            SELECT TOP 50 e.id, e.payment_id, e.amount
            FROM ledger_entry e JOIN account a ON a.id = e.account_id
            WHERE a.owner = ? AND a.number = ? AND e.id < ? ORDER BY e.id DESC""")
        .params(owner, number, before)
        .query((r, n) -> new Entry(r.getLong("id"), UUID.fromString(r.getString("payment_id")), r.getLong("amount")))
        .list();
  }

  private static Account account(ResultSet r, int n) throws SQLException {
    return new Account(r.getLong("id"), r.getString("number"), r.getString("owner"),
        Account.Kind.valueOf(r.getString("kind")), r.getString("currency"), r.getLong("balance"));
  }

  private static Payment payment(ResultSet r, int n) throws SQLException {
    return new Payment(UUID.fromString(r.getString("id")), r.getString("from_number"), r.getString("to_number"),
        r.getLong("amount"), r.getString("currency"), r.getString("reference"),
        r.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
  }
}
