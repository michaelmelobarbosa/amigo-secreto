package br.com.michael.amigosecreto.common.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Configuração central do Spring Security para o modo Organizador ({@code /app/**}).
 *
 * <p>As rotas tokenizadas ({@code /admin/**}, {@code /join/**}, {@code /p/**})
 * permanecem públicas ({@code permitAll}) e continuam respondendo {@code 404}
 * para tokens inválidos. Headers de privacidade, bloqueio de matrix parameters e
 * rate limiting ficam nos filtros dedicados que executam antes do Spring Security.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .headers(headers -> headers.disable())
                .csrf(csrf -> csrf
                        .csrfTokenRequestHandler(new NoQueryStringCsrfTokenRequestHandler()))
                .sessionManagement(session -> session
                        .sessionFixation(fixation -> fixation.changeSessionId()))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/app", "/app/**").authenticated()
                        .anyRequest().permitAll())
                .formLogin(form -> form
                        .loginPage("/login")
                        .usernameParameter("email")
                        .passwordParameter("password")
                        .defaultSuccessUrl("/app", false)
                        .failureHandler((request, response, exception) -> {
                            String target = exception instanceof DisabledException
                                    ? "/login?unverified"
                                    : "/login?error";
                            response.sendRedirect(request.getContextPath() + target);
                        })
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/?logout")
                        .permitAll());

        return http.build();
    }
}
