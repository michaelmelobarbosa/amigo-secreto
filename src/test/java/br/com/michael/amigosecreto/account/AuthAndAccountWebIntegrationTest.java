package br.com.michael.amigosecreto.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import br.com.michael.amigosecreto.email.EmailMessage;
import br.com.michael.amigosecreto.email.EmailSendResult;
import br.com.michael.amigosecreto.email.EmailSender;
import br.com.michael.amigosecreto.event.Event;
import br.com.michael.amigosecreto.event.EventRepository;
import br.com.michael.amigosecreto.participant.Participant;
import br.com.michael.amigosecreto.participant.ParticipantRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "app.email.enabled=true",
    "app.email.auth-daily-limit=50"
})
@Transactional
class AuthAndAccountWebIntegrationTest {

    private static final Pattern VERIFY_TOKEN_PATTERN =
            Pattern.compile("/verify-email\\?token=([^\"\\s<]+)");
    private static final Pattern RESET_TOKEN_PATTERN =
            Pattern.compile("/reset-password\\?token=([^\"\\s<]+)");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountTokenRepository accountTokenRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private ParticipantRepository participantRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @MockitoBean
    private EmailSender emailSender;

    @BeforeEach
    void setUp() {
        when(emailSender.send(any())).thenReturn(EmailSendResult.accepted("msg-auth-1"));
    }

    @Test
    void fullRegistrationVerificationLoginRotationAndSingleUseTokenFlow() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String registerCsrf = csrfFromGet(session, "/register");

        mockMvc.perform(post("/register")
                        .session(session)
                        .param("_csrf", registerCsrf)
                        .param("name", "Maria Silva")
                        .param("email", "  MARIA@Example.com ")
                        .param("password", "SenhaForte123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?registered"));

        Account created = accountRepository.findByEmail("maria@example.com").orElseThrow();
        assertThat(created.getName()).isEqualTo("Maria Silva");
        assertThat(created.isEmailVerified()).isFalse();

        ArgumentCaptor<EmailMessage> captor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender, times(1)).send(captor.capture());
        assertThat(captor.getValue().toEmail()).isEqualTo("maria@example.com");
        String verifyToken = extractToken(captor.getValue().text(), VERIFY_TOKEN_PATTERN);

        // Login antes da verificação falha e direciona para /login?unverified.
        String loginCsrf = csrfFromGet(session, "/login");
        mockMvc.perform(post("/login")
                        .session(session)
                        .param("_csrf", loginCsrf)
                        .param("email", "maria@example.com")
                        .param("password", "SenhaForte123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?unverified"));

        // Confirma e-mail na primeira chamada.
        mockMvc.perform(get("/verify-email").param("token", verifyToken))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/verify-email"))
                .andExpect(content().string(containsString("Conta ativada com sucesso")));

        entityManager.flush();
        entityManager.clear();
        assertThat(accountRepository.findByEmail("maria@example.com").orElseThrow().isEmailVerified())
                .isTrue();

        // Token é de uso único: segunda chamada falha.
        mockMvc.perform(get("/verify-email").param("token", verifyToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Não foi possível confirmar o e-mail")));

        // Cadastro repetido para conta já verificada mantém resposta neutra e não envia e-mail.
        clearInvocations(emailSender);
        String registerAgainCsrf = csrfFromGet(session, "/register");
        mockMvc.perform(post("/register")
                        .session(session)
                        .param("_csrf", registerAgainCsrf)
                        .param("name", "Outra")
                        .param("email", "maria@example.com")
                        .param("password", "OutraSenha123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?registered"));
        verifyNoInteractions(emailSender);

        // Login após verificação sucede e rotaciona o ID da sessão.
        String sessionIdBefore = session.getId();
        String loginCsrf2 = csrfFromGet(session, "/login");
        mockMvc.perform(post("/login")
                        .session(session)
                        .with(request -> {
                            request.setRequestedSessionIdValid(true);
                            return request;
                        })
                        .param("_csrf", loginCsrf2)
                        .param("email", "MARIA@example.com")
                        .param("password", "SenhaForte123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/app"));

        assertThat(session.getId()).isNotEqualTo(sessionIdBefore);

        // Usuário autenticado acessando /login é redirecionado para /app.
        mockMvc.perform(get("/login").session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/app"));

        // Senha errada retorna erro genérico sem enumeração.
        MockHttpSession badSession = new MockHttpSession();
        String badCsrf = csrfFromGet(badSession, "/login");
        mockMvc.perform(post("/login")
                        .session(badSession)
                        .param("_csrf", badCsrf)
                        .param("email", "maria@example.com")
                        .param("password", "SenhaErrada99"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void neutralResponsesOnResendAndForgotPasswordAndSingleUsePasswordReset() throws Exception {
        MockHttpSession session = new MockHttpSession();

        // Resend para e-mail inexistente mantém resposta neutra e não envia e-mail.
        String resendCsrf = csrfFromGet(session, "/login?unverified");
        mockMvc.perform(post("/verify-email/resend")
                        .session(session)
                        .param("_csrf", resendCsrf)
                        .param("email", "inexistente@example.com"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?resent"));
        verifyNoInteractions(emailSender);

        // Forgot-password para e-mail inexistente mantém resposta neutra.
        String forgotCsrf = csrfFromGet(session, "/forgot-password");
        mockMvc.perform(post("/forgot-password")
                        .session(session)
                        .param("_csrf", forgotCsrf)
                        .param("email", "inexistente@example.com"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/forgot-password?sent"));
        verifyNoInteractions(emailSender);

        mockMvc.perform(get("/forgot-password").param("sent", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Se o e-mail estiver cadastrado e elegível")));

        mockMvc.perform(get("/login").param("unverified", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Reenviar confirmação de e-mail")));

        // Cria e verifica uma conta via fluxo web.
        String registerCsrf = csrfFromGet(session, "/register");
        mockMvc.perform(post("/register")
                        .session(session)
                        .param("_csrf", registerCsrf)
                        .param("name", "Carlos")
                        .param("email", "carlos@example.com")
                        .param("password", "SenhaAntiga123"))
                .andExpect(status().is3xxRedirection());

        ArgumentCaptor<EmailMessage> verifyCaptor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender, times(1)).send(verifyCaptor.capture());
        String verifyToken = extractToken(verifyCaptor.getValue().text(), VERIFY_TOKEN_PATTERN);
        mockMvc.perform(get("/verify-email").param("token", verifyToken))
                .andExpect(status().isOk());

        clearInvocations(emailSender);

        // Solicita reset para conta verificada.
        String forgotCsrf2 = csrfFromGet(session, "/forgot-password");
        mockMvc.perform(post("/forgot-password")
                        .session(session)
                        .param("_csrf", forgotCsrf2)
                        .param("email", "carlos@example.com"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/forgot-password?sent"));

        ArgumentCaptor<EmailMessage> resetCaptor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender, times(1)).send(resetCaptor.capture());
        String resetToken = extractToken(resetCaptor.getValue().text(), RESET_TOKEN_PATTERN);

        mockMvc.perform(get("/reset-password").param("token", resetToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Definir nova senha")));

        String resetCsrf = csrfFromGet(session, "/reset-password?token=" + resetToken);
        mockMvc.perform(post("/reset-password")
                        .session(session)
                        .param("_csrf", resetCsrf)
                        .param("token", resetToken)
                        .param("password", "SenhaNova456"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?reset"));

        // Segunda tentativa com o mesmo token falha.
        mockMvc.perform(get("/reset-password").param("token", resetToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Link inválido ou expirado")));

        // Login funciona com a nova senha.
        String loginCsrf = csrfFromGet(session, "/login");
        mockMvc.perform(post("/login")
                        .session(session)
                        .param("_csrf", loginCsrf)
                        .param("email", "carlos@example.com")
                        .param("password", "SenhaNova456"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/app"));
    }

    @Test
    void accountSettingsUpdateNameChangePasswordAndCascadeDelete() throws Exception {
        MockHttpSession session = registerVerifyAndLogin("Julia", "julia@example.com", "SenhaInicial1");
        Account julia = accountRepository.findByEmail("julia@example.com").orElseThrow();

        Event managedEvent = Event.managed(
                julia, "Natal", null, null, "inv_julia_1", Instant.now());
        eventRepository.saveAndFlush(managedEvent);
        participantRepository.saveAndFlush(new Participant(managedEvent, "Julia", "p_julia_1", true));

        // Atualiza nome.
        String profileCsrf = csrfFromGet(session, "/app/account");
        mockMvc.perform(post("/app/account/profile")
                        .session(session)
                        .param("_csrf", profileCsrf)
                        .param("name", "Julia Costa"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/app/account"))
                .andExpect(flash().attribute("message", "Nome atualizado."));

        entityManager.flush();
        entityManager.clear();
        assertThat(accountRepository.findByEmail("julia@example.com").orElseThrow().getName())
                .isEqualTo("Julia Costa");

        // Troca de senha falha com senha atual incorreta.
        String pwdCsrf = csrfFromGet(session, "/app/account");
        mockMvc.perform(post("/app/account/password")
                        .session(session)
                        .param("_csrf", pwdCsrf)
                        .param("currentPassword", "Errada123")
                        .param("newPassword", "SenhaNova999"))
                .andExpect(status().isOk())
                .andExpect(view().name("app/account"))
                .andExpect(content().string(containsString("A senha atual está incorreta.")));

        // Troca de senha sucede com senha atual correta.
        String pwdCsrf2 = csrfFromGet(session, "/app/account");
        mockMvc.perform(post("/app/account/password")
                        .session(session)
                        .param("_csrf", pwdCsrf2)
                        .param("currentPassword", "SenhaInicial1")
                        .param("newPassword", "SenhaNova999"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/app/account"))
                .andExpect(flash().attribute("message", "Senha atualizada."));

        // Exclusão falha com senha incorreta.
        String deleteCsrfFail = csrfFromGet(session, "/app/account");
        mockMvc.perform(post("/app/account/delete")
                        .session(session)
                        .param("_csrf", deleteCsrfFail)
                        .param("currentPassword", "SenhaInicial1"))
                .andExpect(status().isOk())
                .andExpect(view().name("app/account"))
                .andExpect(content().string(containsString("A senha atual está incorreta.")));
        assertThat(accountRepository.existsByEmail("julia@example.com")).isTrue();

        // Exclusão com senha atual apaga conta, tokens, eventos e participantes em cascata e encerra sessão.
        String deleteCsrfOk = csrfFromGet(session, "/app/account");
        mockMvc.perform(post("/app/account/delete")
                        .session(session)
                        .param("_csrf", deleteCsrfOk)
                        .param("currentPassword", "SenhaNova999"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?deleted"));

        entityManager.flush();
        entityManager.clear();
        assertThat(accountRepository.existsByEmail("julia@example.com")).isFalse();
        assertThat(accountTokenRepository.count()).isZero();
        assertThat(eventRepository.count()).isZero();
        assertThat(participantRepository.count()).isZero();

        // Sessão encerrada não acessa mais /app/account.
        mockMvc.perform(get("/app/account").session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void cleanupJobRemovesOnlyUnverifiedAccountsOlderThanSevenDays() {
        Instant now = Instant.parse("2026-12-10T03:15:00Z");
        Account expiredUnverified = new Account(
                "Expirada", "exp@example.com", "h1", Instant.parse("2026-12-02T03:14:59Z"));
        Account recentUnverified = new Account(
                "Recente", "rec@example.com", "h2", Instant.parse("2026-12-05T03:15:00Z"));
        Account oldVerified = new Account(
                "Verificada", "ver@example.com", "h3", Instant.parse("2026-11-20T10:00:00Z"));
        oldVerified.markEmailVerified(Instant.parse("2026-11-20T10:05:00Z"));

        accountRepository.saveAllAndFlush(
                java.util.List.of(expiredUnverified, recentUnverified, oldVerified));

        AccountCleanupJob job = new AccountCleanupJob(
                accountRepository, Clock.fixed(now, ZoneOffset.UTC), true);
        int removed = job.purgeExpiredUnverifiedAccounts();

        assertThat(removed).isEqualTo(1);
        assertThat(accountRepository.existsByEmail("exp@example.com")).isFalse();
        assertThat(accountRepository.existsByEmail("rec@example.com")).isTrue();
        assertThat(accountRepository.existsByEmail("ver@example.com")).isTrue();
    }

    @Test
    void loginPageShowsGenericErrorWithoutLeakingEmailAndSupportsLogout() throws Exception {
        MockHttpSession session = registerVerifyAndLogin("Pedro", "pedro@example.com", "SenhaPedro1");

        String accountHtml = mockMvc.perform(get("/app/account").session(session))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(accountHtml).contains("pedro@example.com");

        String logoutCsrf = csrfFromGet(session, "/app/account");
        mockMvc.perform(post("/logout")
                        .session(session)
                        .param("_csrf", logoutCsrf))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/?logout"));

        mockMvc.perform(get("/login").param("error", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("E-mail ou senha inválidos.")))
                .andExpect(content().string(not(containsString("pedro@example.com"))));
    }

    private MockHttpSession registerVerifyAndLogin(String name, String email, String password)
            throws Exception {
        MockHttpSession session = new MockHttpSession();
        String regCsrf = csrfFromGet(session, "/register");
        mockMvc.perform(post("/register")
                        .session(session)
                        .param("_csrf", regCsrf)
                        .param("name", name)
                        .param("email", email)
                        .param("password", password))
                .andExpect(status().is3xxRedirection());

        ArgumentCaptor<EmailMessage> captor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender, times(1)).send(captor.capture());
        String verifyToken = extractToken(captor.getValue().text(), VERIFY_TOKEN_PATTERN);
        mockMvc.perform(get("/verify-email").param("token", verifyToken))
                .andExpect(status().isOk());

        clearInvocations(emailSender);

        String loginCsrf = csrfFromGet(session, "/login");
        mockMvc.perform(post("/login")
                        .session(session)
                        .param("_csrf", loginCsrf)
                        .param("email", email)
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/app"));

        return session;
    }

    private String csrfFromGet(MockHttpSession session, String url) throws Exception {
        MvcResult result = mockMvc.perform(get(url).session(session))
                .andExpect(status().isOk())
                .andReturn();
        CsrfToken token = (CsrfToken) result.getRequest().getAttribute(CsrfToken.class.getName());
        assertThat(token).isNotNull();
        return token.getToken();
    }

    private static String extractToken(String body, Pattern pattern) {
        Matcher matcher = pattern.matcher(body);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
