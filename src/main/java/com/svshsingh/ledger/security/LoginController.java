package com.svshsingh.ledger.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class LoginController {

  record Login(@NotBlank String username, @NotBlank String password) {}

  record Token(String token) {}

  private static final Duration LIFETIME = Duration.ofMinutes(30);

  private final AuthenticationManager logins;
  private final JwtEncoder encoder;
  private final Clock clock;

  LoginController(AuthenticationManager logins, JwtEncoder encoder, Clock clock) {
    this.logins = logins;
    this.encoder = encoder;
    this.clock = clock;
  }

  @PostMapping("/api/login")
  Token login(@Valid @RequestBody Login login) {
    Authentication user;
    try {
      user = logins.authenticate(
          UsernamePasswordAuthenticationToken.unauthenticated(login.username(), login.password()));
    } catch (AuthenticationException e) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong username or password");
    }
    List<String> roles = user.getAuthorities().stream().map(a -> a.getAuthority().substring("ROLE_".length())).toList();
    Instant now = clock.instant();
    JwtClaimsSet claims = JwtClaimsSet.builder().issuer(SecurityConfig.ISSUER).subject(user.getName())
        .issuedAt(now).expiresAt(now.plus(LIFETIME)).claim("roles", roles).build();
    JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
    return new Token(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue());
  }
}
