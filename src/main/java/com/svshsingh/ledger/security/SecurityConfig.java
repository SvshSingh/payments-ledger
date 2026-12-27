package com.svshsingh.ledger.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.svshsingh.ledger.LedgerProperties;
import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class SecurityConfig {

  static final String ISSUER = "ledger";

  @Bean
  SecurityFilterChain security(HttpSecurity http) throws Exception {
    JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
    roles.setAuthoritiesClaimName("roles");
    roles.setAuthorityPrefix("ROLE_");
    JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(roles);

    return http
        // A browser never attaches a bearer token by itself, so another site cannot make it send a payment.
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(r -> r
            .requestMatchers(HttpMethod.POST, "/api/login").permitAll()
            .requestMatchers(HttpMethod.POST, "/api/payments").hasAnyRole("CUSTOMER", "TELLER")
            .requestMatchers("/api/accounts/**").hasRole("CUSTOMER")
            .requestMatchers("/api/reconciliations/**", "/api/mismatches/**", "/actuator/metrics/**")
                .hasRole("OPERATIONS")
            .requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**", "/actuator/health").permitAll()
            .requestMatchers("/error").permitAll()
            .anyRequest().denyAll())
        .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter)))
        .build();
  }

  @Bean
  AuthenticationManager logins(LedgerProperties properties) {
    UserDetails[] users = properties.users().stream()
        .map(u -> User.withUsername(u.name()).password(u.password()).roles(u.roles().toArray(String[]::new)).build())
        .toArray(UserDetails[]::new);
    DaoAuthenticationProvider provider = new DaoAuthenticationProvider(new InMemoryUserDetailsManager(users));
    provider.setPasswordEncoder(PasswordEncoderFactories.createDelegatingPasswordEncoder());
    return new ProviderManager(provider);
  }

  @Bean
  JwtEncoder encoder(LedgerProperties properties) {
    return new NimbusJwtEncoder(new ImmutableSecret<>(key(properties)));
  }

  @Bean
  JwtDecoder decoder(LedgerProperties properties) {
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key(properties)).build();
    decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
    return decoder;
  }

  private static SecretKey key(LedgerProperties properties) {
    return new SecretKeySpec(properties.jwtKey().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }
}
