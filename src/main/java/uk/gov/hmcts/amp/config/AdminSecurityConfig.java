package uk.gov.hmcts.amp.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import uk.gov.hmcts.amp.audit.AdminAccessDeniedHandler;

import java.time.Duration;
import java.util.Collection;

/** Admin callers need a token this service verified itself, carrying the admin app role. */
@Slf4j
@Configuration
@EnableConfigurationProperties(AdminAuthProperties.class)
public class AdminSecurityConfig {

    static final String ADMIN_PATHS = "/admin/**";
    static final String[] SIGNED_IN_PATHS = {
        "/session",
        "/applications", "/applications/**",
        "/production-requests", "/production-requests/**",
        "/apim/subscription-keys", "/apim/subscription-keys/**",
        "/notify-test"};
    // CSRF only: the open chain gets whatever the admin and signed-in chains (orders 1 and 2) don't
    // match. Who may call what is set by each chain's authorizeHttpRequests, not by this.
    static final String REMAINING_PATHS = "/**";
    // A slow key fetch refuses the call rather than holding it while Entra answers.
    private static final Duration KEY_FETCH_TIMEOUT = Duration.ofSeconds(3);

    @Bean
    @Order(1)
    @SuppressWarnings("java:S4502")
    public SecurityFilterChain adminFilterChain(final HttpSecurity http,
                                                final AdminAuthProperties admin,
                                                final EntraTokenDecoder tokens,
                                                final AdminAccessDeniedHandler accessDenied) throws Exception {
        http.securityMatcher(ADMIN_PATHS)
            // Stateless API: no cookie or session for a forged request to ride on.
            .csrf(csrf -> csrf.ignoringRequestMatchers(ADMIN_PATHS))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        if (!admin.usable()) {
            log.warn("No Entra tenant or audience for this environment; {} is closed here", ADMIN_PATHS);
            return http.authorizeHttpRequests(request -> request.anyRequest().denyAll()).build();
        }

        final String authority = "ROLE_" + admin.roleOrDefault();
        log.info("Admin endpoints require {} from issuer {}", authority, admin.issuer());
        return http
            .authorizeHttpRequests(request -> request.anyRequest().hasAuthority(authority))
            .exceptionHandling(handling -> handling.accessDeniedHandler(accessDenied))
            .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt
                .decoder(tokens.forThisApplication())
                .jwtAuthenticationConverter(roleConverter())))
            .build();
    }

    @Bean
    @Order(2)
    @SuppressWarnings("java:S4502")
    public SecurityFilterChain consumerFilterChain(final HttpSecurity http,
                                                   final AdminAuthProperties admin,
                                                   final EntraTokenDecoder tokens) throws Exception {
        http.securityMatcher(SIGNED_IN_PATHS)
            // Stateless API: no cookie or session for a forged request to ride on.
            .csrf(csrf -> csrf.ignoringRequestMatchers(SIGNED_IN_PATHS))
            // Already set on every response, error responses included.
            .headers(headers -> headers.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(request -> request.anyRequest().authenticated())
            .exceptionHandling(handling -> handling
                .authenticationEntryPoint(new BearerTokenAuthenticationEntryPoint()));

        if (admin.usable()) {
            http.oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt
                .decoder(tokens.forCallers(KEY_FETCH_TIMEOUT))));
        } else {
            log.warn("No Entra tenant or audience for this environment; signed-in endpoints refuse every token");
        }
        return http.build();
    }

    @Bean
    @Order(3)
    @SuppressWarnings("java:S4502")
    public SecurityFilterChain openFilterChain(final HttpSecurity http) {
        return http
            // Stateless API: no cookie or session for a forged request to ride on.
            .csrf(csrf -> csrf.ignoringRequestMatchers(REMAINING_PATHS))
            // Already set on every response, error responses included.
            .headers(headers -> headers.disable())
            .authorizeHttpRequests(request -> request.anyRequest().permitAll())
            .build();
    }

    // Entra puts app roles in roles; Spring reads scope unless told otherwise.
    private static JwtAuthenticationConverter roleConverter() {
        final JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        final JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            final Collection<GrantedAuthority> granted = authorities.convert(jwt);
            log.info("Admin token accepted  oid={}  roles={}", jwt.getClaimAsString("oid"),
                jwt.getClaimAsStringList("roles"));
            return granted;
        });
        return converter;
    }
}
