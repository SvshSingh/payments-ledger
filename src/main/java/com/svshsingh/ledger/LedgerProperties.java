package com.svshsingh.ledger;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.file.Path;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** The service refuses to start without a signing key of at least 32 characters. */
@Validated
@ConfigurationProperties("ledger")
public record LedgerProperties(
    @NotNull @Size(min = 32) String jwtKey, @NotNull Path bankFiles, @NotNull String reconcileAt, List<User> users) {

  public LedgerProperties {
    users = users == null ? List.of() : List.copyOf(users);
  }

  /** The password is stored encoded, for example {@code {bcrypt}$2a$10$...}. */
  public record User(String name, String password, List<String> roles) {

    @Override
    public String toString() {
      return "User[" + name + "]";
    }
  }
}
