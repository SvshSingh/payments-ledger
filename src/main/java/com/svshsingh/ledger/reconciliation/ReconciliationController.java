package com.svshsingh.ledger.reconciliation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class ReconciliationController {

  record Mismatch(long id, LocalDate businessDate, String kind, String detail) {}

  record Resolution(@NotBlank @Size(max = 500) String note) {}

  private final ReconciliationService service;
  private final JdbcClient db;

  ReconciliationController(ReconciliationService service, JdbcClient db) {
    this.service = service;
    this.db = db;
  }

  @PostMapping("/reconciliations/{day}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void reconcile(@PathVariable LocalDate day) {
    service.reconcile(day);
  }

  /** The oldest open mismatches first, at most 200. */
  @GetMapping("/mismatches")
  List<Mismatch> open() {
    return db.sql("""
            SELECT TOP 200 id, business_date, kind, detail FROM mismatch
            WHERE status = 'OPEN' ORDER BY business_date, id""")
        .query(Mismatch.class).list();
  }

  @PostMapping("/mismatches/{id}/resolve")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void resolve(@PathVariable long id, @Valid @RequestBody Resolution resolution, Authentication user) {
    // Checking and changing the status in one statement: of two operators, only one can succeed.
    int changed = db.sql("""
            UPDATE mismatch SET status = 'RESOLVED', note = ?, resolved_by = ?, resolved_at = SYSUTCDATETIME()
            WHERE id = ? AND status = 'OPEN'""")
        .params(resolution.note(), user.getName(), id).update();
    if (changed == 0) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "This mismatch is not open");
    }
  }
}
