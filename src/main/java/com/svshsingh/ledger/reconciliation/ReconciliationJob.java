package com.svshsingh.ledger.reconciliation;

import java.sql.Types;
import java.time.LocalDate;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ItemWriter;
import org.springframework.batch.item.file.FlatFileItemReader;
import org.springframework.batch.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.batch.item.support.SynchronizedItemStreamReader;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Compares one day of payments with the file the bank sends for that day.
 *
 * <p>Clear, load, compare. Every step runs again if a failed job is restarted, so a crash half-way through
 * never leaves half a file behind.
 */
@Configuration
class ReconciliationJob {

  private static final int THREADS = 4;

  @Bean
  Job reconciliation(JobRepository jobs, Step clear, Step load, Step compare) {
    return new JobBuilder("reconciliation", jobs).start(clear).next(load).next(compare).build();
  }

  @Bean
  Step clear(JobRepository jobs, PlatformTransactionManager tx, JdbcClient db) {
    return new StepBuilder("clear", jobs).allowStartIfComplete(true).tasklet((step, chunk) -> {
      LocalDate day = day(chunk.getStepContext().getJobParameters().get("day"));
      db.sql("DELETE FROM bank_line WHERE business_date = ?").param(day).update();
      return RepeatStatus.FINISHED;
    }, tx).build();
  }

  @Bean
  Step load(JobRepository jobs, PlatformTransactionManager tx, SynchronizedItemStreamReader<BankLine> bankFile,
      ItemWriter<BankLine> bankLines) {
    SimpleAsyncTaskExecutor threads = new SimpleAsyncTaskExecutor("load-");
    threads.setVirtualThreads(true);
    threads.setConcurrencyLimit(THREADS);
    return new StepBuilder("load", jobs).allowStartIfComplete(true)
        .<BankLine, BankLine>chunk(500, tx)
        .reader(bankFile)
        .writer(bankLines)
        .taskExecutor(threads)
        .build();
  }

  /** Reading a file is not thread-safe, so threads take turns to read and then write in parallel. */
  @Bean
  @StepScope
  SynchronizedItemStreamReader<BankLine> bankFile(@Value("#{jobParameters['file']}") String file) {
    FlatFileItemReader<BankLine> reader = new FlatFileItemReaderBuilder<BankLine>()
        .name("bankFile")
        .resource(new FileSystemResource(file))
        .linesToSkip(1)
        .comments() // no line is a comment: every one must be accounted for
        .lineMapper(BankLine::parse)
        .saveState(false) // several threads share the reader, so its position says nothing about what was written
        .build();
    SynchronizedItemStreamReader<BankLine> shared = new SynchronizedItemStreamReader<>();
    shared.setDelegate(reader);
    return shared;
  }

  @Bean
  @StepScope
  ItemWriter<BankLine> bankLines(@Value("#{jobParameters['day']}") String day, NamedParameterJdbcTemplate db) {
    LocalDate date = LocalDate.parse(day);
    return chunk -> db.batchUpdate("""
            INSERT INTO bank_line (business_date, line_no, payment_id, amount, currency, raw)
            VALUES (:day, :line, :payment, :amount, :currency, :raw)""",
        chunk.getItems().stream().map(line -> new MapSqlParameterSource()
            .addValue("day", date, Types.DATE)
            .addValue("line", line.number(), Types.INTEGER)
            .addValue("payment", line.paymentId(), Types.VARCHAR)
            .addValue("amount", line.amount(), Types.BIGINT)
            .addValue("currency", line.currency(), Types.VARCHAR)
            .addValue("raw", line.raw(), Types.NVARCHAR)).toArray(MapSqlParameterSource[]::new));
  }

  @Bean
  Step compare(JobRepository jobs, PlatformTransactionManager tx, JdbcClient db) {
    return new StepBuilder("compare", jobs).allowStartIfComplete(true).tasklet((step, chunk) -> {
      LocalDate day = day(chunk.getStepContext().getJobParameters().get("day"));
      // A corrected file may arrive later. What an operator has already resolved stays resolved.
      db.sql("DELETE FROM mismatch WHERE business_date = ? AND status = 'OPEN'").param(day).update();
      db.sql(COMPARE).param("day", day).param("next", day.plusDays(1)).update();
      return RepeatStatus.FINISHED;
    }, tx).build();
  }

  private static LocalDate day(Object parameter) {
    return LocalDate.parse((String) parameter);
  }

  // Only payments that touch a settlement account pass through the bank. Transfers between customers do not.
  private static final String COMPARE = """
      WITH ours AS (
        SELECT p.id, p.amount, p.currency FROM payment p
        WHERE p.created_at >= :day AND p.created_at < :next AND EXISTS (
          SELECT 1 FROM account a WHERE a.id IN (p.from_account, p.to_account) AND a.kind = 'SETTLEMENT')
      ), theirs AS (
        SELECT * FROM bank_line WHERE business_date = :day
      ), found (kind, detail) AS (
        SELECT 'MISSING_AT_BANK', CONCAT(o.id, ' ', o.amount, ' ', o.currency) FROM ours o
        WHERE NOT EXISTS (SELECT 1 FROM theirs t WHERE t.payment_id = o.id)
        UNION ALL
        SELECT 'MISSING_IN_LEDGER', CONCAT(t.payment_id, ' ', t.amount, ' ', t.currency, ' line ', t.line_no)
        FROM theirs t WHERE t.payment_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM ours o WHERE o.id = t.payment_id)
        UNION ALL
        SELECT 'DIFFERENT', CONCAT(o.id, ' ledger ', o.amount, ' ', o.currency,
                                   ', bank ', t.amount, ' ', t.currency, ' line ', t.line_no)
        FROM ours o JOIN theirs t ON t.payment_id = o.id WHERE t.amount <> o.amount OR t.currency <> o.currency
        UNION ALL
        SELECT 'REPEATED_AT_BANK', CONCAT(payment_id, ' ', COUNT(*), ' times')
        FROM theirs WHERE payment_id IS NOT NULL GROUP BY payment_id HAVING COUNT(*) > 1
        UNION ALL
        SELECT 'UNREADABLE', CONCAT('line ', line_no, ': ', raw) FROM theirs WHERE payment_id IS NULL
      )
      INSERT INTO mismatch (business_date, kind, detail)
      SELECT :day, f.kind, f.detail FROM found f
      WHERE NOT EXISTS (SELECT 1 FROM mismatch m
                        WHERE m.business_date = :day AND m.kind = f.kind AND m.detail = f.detail)
      """;
}
