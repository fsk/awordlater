package life.awordlater.shared.security;

import life.awordlater.shared.configuration.properties.SecurityProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class SecurityConfig {

  @Bean
  PasswordEncoder passwordEncoder(SecurityProperties securityProperties) {
    return new BCryptPasswordEncoder(securityProperties.bcryptStrength());
  }

  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      BearerTokenFilter bearerTokenFilter,
      @Qualifier("deviceAccessFilter") OncePerRequestFilter deviceAccessFilter,
      EmptyAuthenticationEntryPoint authenticationEntryPoint,
      EmptyAccessDeniedHandler accessDeniedHandler)
      throws Exception {
    return http.csrf(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            auth ->
                auth.requestMatchers("/error")
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.POST,
                        "/v1/register",
                        "/v1/login",
                        "/v1/logout",
                        "/v2/register",
                        "/v2/login",
                        "/v2/login/replace")
                    .permitAll()
                    .requestMatchers("/v1/**", "/v2/**")
                    .authenticated()
                    .anyRequest()
                    .denyAll())
        .exceptionHandling(
            handling ->
                handling
                    .authenticationEntryPoint(authenticationEntryPoint)
                    .accessDeniedHandler(accessDeniedHandler))
        .addFilterBefore(bearerTokenFilter, UsernamePasswordAuthenticationFilter.class)
        .addFilterAfter(deviceAccessFilter, BearerTokenFilter.class)
        .cors(Customizer.withDefaults())
        .build();
  }
}
