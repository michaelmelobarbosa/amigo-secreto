package br.com.michael.amigosecreto.common.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "app.rate-limit.enabled=true",
    "app.rate-limit.auth-login-per-window=1"
})
class SpringSecurityLoginRateLimitIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void rateLimitFilterBlocksLoginBeforeSpringSecurity() throws Exception {
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "inexistente@example.com")
                        .param("password", "errada"))
                .andExpect(status().is3xxRedirection());

        // Segunda tentativa no mesmo IP deve cair no RateLimitFilter (429) antes do Spring Security.
        mockMvc.perform(post("/login")
                        .param("email", "inexistente@example.com")
                        .param("password", "errada"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"));
    }
}
