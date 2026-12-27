package com.svshsingh.ledger.reconciliation;

import com.svshsingh.ledger.LedgerProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionException;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.repository.JobInstanceAlreadyCompleteException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class ReconciliationService {

  private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

  private final JobLauncher launcher;
  private final Job job;
  private final Path files;
  private final Clock clock;

  ReconciliationService(JobLauncher launcher, Job reconciliation, LedgerProperties properties, Clock clock) {
    this.launcher = launcher;
    this.job = reconciliation;
    this.files = properties.bankFiles();
    this.clock = clock;
  }

  @Scheduled(cron = "${ledger.reconcile-at}", zone = "UTC")
  void reconcileYesterday() {
    LocalDate day = LocalDate.now(clock).minusDays(1);
    try {
      reconcile(day);
    } catch (ResponseStatusException e) {
      log.error("Reconciliation of {} did not run: {}", day, e.getReason());
    }
  }

  /**
   * The day and the file's fingerprint identify a run. The same file is not processed twice, also not when two
   * copies of this service wake up at the same time, but a corrected file is a new run.
   */
  void reconcile(LocalDate day) {
    if (!day.isBefore(LocalDate.now(clock))) {
      throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "That day has not finished yet");
    }
    Path file = files.resolve(day + ".csv");
    if (!Files.isRegularFile(file)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "The bank's file for " + day + " has not arrived");
    }
    var parameters = new JobParametersBuilder()
        .addString("day", day.toString())
        .addString("sha256", fingerprint(file))
        .addString("file", file.toAbsolutePath().toString(), false)
        .toJobParameters();
    try {
      JobExecution run = launcher.run(job, parameters);
      if (run.getStatus() != BatchStatus.COMPLETED) {
        log.error("Reconciliation of {} failed", day);
        throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "The run failed and can be repeated");
      }
      log.info("Reconciled {}", day);
    } catch (JobInstanceAlreadyCompleteException e) {
      log.info("{} was already reconciled with this file", day);
    } catch (JobExecutionAlreadyRunningException | ConcurrencyFailureException | DuplicateKeyException e) {
      // The last two: another copy registered this run at the same moment.
      throw new ResponseStatusException(HttpStatus.CONFLICT, "This run is already in progress");
    } catch (JobExecutionException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String fingerprint(Path file) {
    try (InputStream in = Files.newInputStream(file)) {
      DigestInputStream digest = new DigestInputStream(in, MessageDigest.getInstance("SHA-256"));
      String firstLine = new String(digest.readNBytes(BankLine.HEADER.length()), StandardCharsets.UTF_8);
      if (!firstLine.equals(BankLine.HEADER)) {
        throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "The file must start with " + BankLine.HEADER);
      }
      digest.transferTo(OutputStream.nullOutputStream());
      return HexFormat.of().formatHex(digest.getMessageDigest().digest());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
