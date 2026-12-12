package com.luxeretail.inventory.config;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Inbound authorization for stock and reservations. Reservation writes are
 * limited to service identities (Order) or employees; stock administration is
 * employee-only. Reads still require a valid token.
 */
@Configuration
public class SecurityConfig {

    /**
     * Cognito machine-to-machine tokens carry scopes, not roles, so the Order
     * service authorizes reservations with this scope in production.
     */
    public static final String SCOPE_RESERVATIONS_WRITE =
            "SCOPE_luxeretail-inventory/reservations.write";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/inventory/reservations",
                                "/api/inventory/reservations/**", "/api/inventory/reserve",
                                "/api/inventory/confirm", "/api/inventory/release")
                        .hasAnyAuthority("ROLE_SERVICE", "ROLE_ADMIN", "ROLE_STAFF", SCOPE_RESERVATIONS_WRITE)
                        .requestMatchers(HttpMethod.POST, "/api/inventory/**").hasAnyRole("ADMIN", "STAFF")
                        .requestMatchers(HttpMethod.PUT, "/api/inventory/**").hasAnyRole("ADMIN", "STAFF")
                        .requestMatchers(HttpMethod.GET, "/api/inventory/**").authenticated()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt ->
                        jwt.jwtAuthenticationConverter(jwtAuthenticationConverter())))
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "app.security.mode", havingValue = "cognito", matchIfMissing = true)
    public JwtDecoder cognitoJwtDecoder(@Value("${app.security.cognito.issuer-uri}") String issuerUri) {
        return JwtDecoders.fromIssuerLocation(issuerUri);
    }

    @Bean
    @ConditionalOnProperty(name = "app.security.mode", havingValue = "local")
    public JwtDecoder localJwtDecoder(@Value("${app.security.local-jwt.secret}") String secret) {
        SecretKey key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        return NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    }

    static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(SecurityConfig::authorities);
        return converter;
    }

    private static Collection<GrantedAuthority> authorities(Jwt jwt) {
        Set<GrantedAuthority> result = new LinkedHashSet<>();
        for (String claimName : List.of("roles", "cognito:groups")) {
            Object claim = jwt.getClaims().get(claimName);
            if (claim instanceof Collection<?> values) {
                for (Object value : values) {
                    if (value != null && !value.toString().isBlank()) {
                        String role = value.toString().trim().toUpperCase(java.util.Locale.ROOT);
                        result.add(new SimpleGrantedAuthority(
                                role.startsWith("ROLE_") ? role : "ROLE_" + role));
                    }
                }
            }
        }
        String scope = jwt.getClaimAsString("scope");
        if (scope != null && !scope.isBlank()) {
            for (String item : scope.trim().split("\\s+")) {
                if (!item.isBlank()) {
                    result.add(new SimpleGrantedAuthority("SCOPE_" + item));
                }
            }
        }
        return result;
    }
}
