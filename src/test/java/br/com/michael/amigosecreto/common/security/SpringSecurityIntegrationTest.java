package br.com.michael.amigosecreto.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import br.com.michael.amigosecreto.account.Account;
import br.com.michael.amigosecreto.account.AccountRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SpringSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountUserDetailsService userDetailsService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void userDetailsServiceNormalizesEmailReflectsVerificationAndDoesNotEchoMissingEmail() {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        String hash = passwordEncoder.encode("senha-forte-123");
        assertThat(hash).startsWith("{bcrypt}");
        assertThat(passwordEncoder.matches("senha-forte-123", hash)).isTrue();

        Account unverified = new Account("Ana", "ana@example.com", hash, now);
        accountRepository.saveAndFlush(unverified);

        UserDetails loadedUnverified = userDetailsService.loadUserByUsername("  ANA@Example.COM ");
        assertThat(loadedUnverified).isInstanceOf(AccountPrincipal.class);
        assertThat(loadedUnverified.isEnabled()).isFalse();

        unverified.markEmailVerified(now.plusSeconds(60));
        accountRepository.saveAndFlush(unverified);

        UserDetails loadedVerified = userDetailsService.loadUserByUsername("ana@example.com");
        assertThat(loadedVerified.isEnabled()).isTrue();
        assertThat(((AccountPrincipal) loadedVerified).getId()).isEqualTo(unverified.getId());

        assertThatThrownBy(() -> userDetailsService.loadUserByUsername("secreto@example.com"))
                .isInstanceOf(UsernameNotFoundException.class)
                .hasMessageNotContaining("secreto@example.com");
    }

    @Test
    void anonymousUserIsRedirectedToLoginForAppRoutesWhileTokenRoutesReturn404() throws Exception {
        mockMvc.perform(get("/app"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        mockMvc.perform(get("/app/events/{id}", UUID.randomUUID()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        mockMvc.perform(get("/admin/adm_inexistente"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/join/inv_inexistente"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/p/p_inexistente"))
                .andExpect(status().isNotFound());
    }

    @Test
    void authenticatedOrganizerPassesSecurityGateForAppRoutes() throws Exception {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        Account account = new Account("Maria", "maria@example.com", passwordEncoder.encode("segredo-123"), now);
        account.markEmailVerified(now);
        accountRepository.saveAndFlush(account);

        mockMvc.perform(get("/app").with(user(AccountPrincipal.from(account))))
                .andExpect(status().isOk())
                .andExpect(view().name("app/dashboard"));
    }

    @Test
    void sendsPrivacyAndNoindexHeadersWithoutDuplicatesOnAuthAndAppRoutes() throws Exception {
        String[] sensitiveRoutes = {
            "/app",
            "/app/events/" + UUID.randomUUID(),
            "/login",
            "/register",
            "/forgot-password",
            "/reset-password",
            "/verify-email"
        };

        for (String route : sensitiveRoutes) {
            MvcResult result = mockMvc.perform(get(route))
                    .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("Pragma", "no-cache"))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andReturn();

            assertThat(result.getResponse().getHeaders("Cache-Control")).hasSize(1);
            assertThat(result.getResponse().getHeaders("X-Frame-Options")).hasSize(1);
            assertThat(result.getResponse().getHeaders("X-Content-Type-Options")).hasSize(1);
        }
    }

    @Test
    void postWithCsrfInQueryStringIsRejectedEvenWithSecurityCsrf() throws Exception {
        mockMvc.perform(post("/logout?_csrf=qualquer").with(csrf()))
                .andExpect(status().isForbidden());
    }
}
