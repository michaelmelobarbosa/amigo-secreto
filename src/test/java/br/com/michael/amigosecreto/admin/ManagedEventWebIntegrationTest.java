package br.com.michael.amigosecreto.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import br.com.michael.amigosecreto.account.Account;
import br.com.michael.amigosecreto.account.AccountRepository;
import br.com.michael.amigosecreto.common.security.AccountPrincipal;
import br.com.michael.amigosecreto.draw.AssignmentRepository;
import br.com.michael.amigosecreto.event.CreateEventCommand;
import br.com.michael.amigosecreto.event.Event;
import br.com.michael.amigosecreto.event.EventRepository;
import br.com.michael.amigosecreto.event.EventService;
import br.com.michael.amigosecreto.event.EventStatus;
import br.com.michael.amigosecreto.participant.Participant;
import br.com.michael.amigosecreto.participant.ParticipantRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ManagedEventWebIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EventService eventService;

    @Autowired
    private ParticipantRepository participantRepository;

    @Autowired
    private AssignmentRepository assignmentRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void organizerCanCreateManagedEventWithoutParticipatingAndRunDraw() throws Exception {
        Account owner = saveVerifiedAccount("org1@example.com", "Maria");
        AccountPrincipal principal = AccountPrincipal.from(owner);

        String redirectUrl = mockMvc.perform(post("/app/events/new")
                        .with(user(principal))
                        .with(csrf())
                        .param("name", "Firma 2026")
                        .param("eventDate", "2026-12-20")
                        .param("suggestedValue", "80.00")
                        .param("organizerName", "Maria"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/app/events/*"))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();

        UUID eventId = UUID.fromString(redirectUrl.substring("/app/events/".length()));
        Event event = eventRepository.findById(eventId).orElseThrow();
        assertThat(event.isManaged()).isTrue();
        assertThat(event.getAdminToken()).isNull();
        assertThat(participantRepository.findByEvent_IdAndOrganizerTrue(eventId)).isEmpty();

        // Painel gerenciado não exibe "Cofre" nem card do organizador como participante.
        mockMvc.perform(get("/app/events/{id}", eventId).with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/dashboard"))
                .andExpect(content().string(not(containsString("Guarde o link do painel"))))
                .andExpect(content().string(not(containsString("Seu link como participante"))));

        // Adiciona 3 participantes comuns e sorteia sem organizador participante.
        for (String name : List.of("Ana", "Bruno", "Carla")) {
            mockMvc.perform(post("/app/events/{id}/participants", eventId)
                            .with(user(principal))
                            .with(csrf())
                            .param("name", name)
                            .param("wishlist", "Livro"))
                    .andExpect(status().is3xxRedirection());
        }

        mockMvc.perform(post("/app/events/{id}/draw", eventId)
                        .with(user(principal))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("message", "Sorteio realizado."));

        entityManager.flush();
        entityManager.clear();
        assertThat(eventRepository.findById(eventId).orElseThrow().getStatus())
                .isEqualTo(EventStatus.DRAWN);
        assertThat(assignmentRepository.countByEvent_Id(eventId)).isEqualTo(3);

        // Marca visualização de 1 participante e verifica progresso "1 de 3" em /app sem expor Assignment.
        Participant ana = participantRepository.findByEvent_Id(eventId).get(0);
        mockMvc.perform(get("/p/{token}", ana.getAccessToken())
                        .header("User-Agent", "Mozilla/5.0"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Você tirou")));

        String dashboardHtml = mockMvc.perform(get("/app").with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(view().name("app/dashboard"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(dashboardHtml).contains("Firma 2026");
        assertThat(dashboardHtml).contains("1 de 3");
        assertThat(dashboardHtml).doesNotContain("Você tirou");
    }

    @Test
    void organizerParticipatingShowsParticipantCardInManagedPanel() throws Exception {
        Account owner = saveVerifiedAccount("orgpart@example.com", "João");
        AccountPrincipal principal = AccountPrincipal.from(owner);

        String redirectUrl = mockMvc.perform(post("/app/events/new")
                        .with(user(principal))
                        .with(csrf())
                        .param("name", "Família Silva")
                        .param("organizerParticipates", "true")
                        .param("organizerName", "João"))
                .andExpect(status().is3xxRedirection())
                .andReturn()
                .getResponse()
                .getRedirectedUrl();

        UUID eventId = UUID.fromString(redirectUrl.substring("/app/events/".length()));
        assertThat(participantRepository.findByEvent_IdAndOrganizerTrue(eventId)).isPresent();

        mockMvc.perform(get("/app/events/{id}", eventId).with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Seu link como participante")))
                .andExpect(content().string(not(containsString("Guarde o link do painel"))));
    }

    @Test
    void enforcesAntiIdor404BetweenDifferentAccounts() throws Exception {
        Account ownerA = saveVerifiedAccount("ownerA@example.com", "A");
        Account ownerB = saveVerifiedAccount("ownerB@example.com", "B");

        Event eventA = eventRepository.saveAndFlush(Event.managed(
                ownerA, "Privado A", LocalDate.of(2026, 12, 24),
                null, "inv_idor_a", Instant.now()));

        AccountPrincipal principalB = AccountPrincipal.from(ownerB);
        mockMvc.perform(get("/app/events/{id}", eventA.getId()).with(user(principalB)))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"));

        mockMvc.perform(post("/app/events/{id}/edit", eventA.getId())
                        .with(user(principalB))
                        .with(csrf())
                        .param("name", "Sequestrado"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/app/events/{id}/delete", eventA.getId())
                        .with(user(principalB))
                        .with(csrf()))
                .andExpect(status().isNotFound());

        assertThat(eventRepository.findById(eventA.getId()).orElseThrow().getName())
                .isEqualTo("Privado A");
    }

    @Test
    void editArchiveReadOnlyAndUnarchiveKeepParticipantPageWorking() throws Exception {
        Account owner = saveVerifiedAccount("arch@example.com", "Clara");
        AccountPrincipal principal = AccountPrincipal.from(owner);

        Event event = eventRepository.saveAndFlush(Event.managed(
                owner, "Original", LocalDate.of(2026, 12, 24),
                new BigDecimal("50.00"), "inv_arch_1", Instant.now()));
        Participant p1 = participantRepository.saveAndFlush(new Participant(event, "P1", "p_arch_1", true));
        participantRepository.saveAndFlush(new Participant(event, "P2", "p_arch_2", false));
        participantRepository.saveAndFlush(new Participant(event, "P3", "p_arch_3", false));

        // Edita detalhes básicos.
        mockMvc.perform(post("/app/events/{id}/edit", event.getId())
                        .with(user(principal))
                        .with(csrf())
                        .param("name", "Atualizado")
                        .param("eventDate", "2026-12-25")
                        .param("suggestedValue", "120.00"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("message", "Dados do evento atualizados."));

        assertThat(eventRepository.findById(event.getId()).orElseThrow().getName())
                .isEqualTo("Atualizado");

        // Realiza sorteio.
        mockMvc.perform(post("/app/events/{id}/draw", event.getId())
                        .with(user(principal))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        // Arquiva o evento.
        mockMvc.perform(post("/app/events/{id}/archive", event.getId())
                        .with(user(principal))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        entityManager.flush();
        entityManager.clear();
        assertThat(eventRepository.findById(event.getId()).orElseThrow().isArchived()).isTrue();

        // Mutações no painel ficam bloqueadas enquanto arquivado.
        mockMvc.perform(post("/app/events/{id}/edit", event.getId())
                        .with(user(principal))
                        .with(csrf())
                        .param("name", "Bloqueado"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error",
                        "Eventos arquivados não podem ser alterados. Desarquive primeiro."));

        mockMvc.perform(post("/app/events/{id}/reopen", event.getId())
                        .with(user(principal))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error",
                        "Eventos arquivados não podem ser alterados. Desarquive primeiro."));

        // Convite fechado, mas participante continua vendo o resultado em /p/{accessToken}.
        mockMvc.perform(get("/join/{code}", event.getInviteCode()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Inscrições encerradas")));

        mockMvc.perform(get("/p/{token}", p1.getAccessToken()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Você tirou")));

        // /app separa evento na seção de arquivados.
        mockMvc.perform(get("/app").with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Eventos arquivados")))
                .andExpect(content().string(containsString("Atualizado")));

        // Desarquivar devolve aos ativos e libera mutações.
        mockMvc.perform(post("/app/events/{id}/unarchive", event.getId())
                        .with(user(principal))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("message", "Evento desarquivado."));

        assertThat(eventRepository.findById(event.getId()).orElseThrow().isArchived()).isFalse();
    }

    @Test
    void enforcesMax20ActiveEventsAndFreesSlotWhenArchived() throws Exception {
        Account owner = saveVerifiedAccount("limit20@example.com", "Limite");
        AccountPrincipal principal = AccountPrincipal.from(owner);

        Event first = null;
        for (int i = 0; i < 20; i++) {
            Event ev = eventRepository.saveAndFlush(Event.managed(
                    owner, "Evento " + i, null, null, "inv_lim_" + i, Instant.now()));
            if (first == null) {
                first = ev;
            }
        }

        mockMvc.perform(post("/app/events/new")
                        .with(user(principal))
                        .with(csrf())
                        .param("name", "Vigésimo Primeiro"))
                .andExpect(status().isOk())
                .andExpect(view().name("app/new-event"))
                .andExpect(content().string(containsString("limite de 20 eventos ativos")));

        // Arquivar 1 libera vaga para criar outro, mas impede desarquivar de volta acima do teto.
        mockMvc.perform(post("/app/events/{id}/archive", first.getId())
                        .with(user(principal))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(post("/app/events/new")
                        .with(user(principal))
                        .with(csrf())
                        .param("name", "Substituto"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/app/events/*"));

        mockMvc.perform(post("/app/events/{id}/unarchive", first.getId())
                        .with(user(principal))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", "Você atingiu o limite de 20 eventos ativos."));
    }

    @Test
    void claimQuickEventTransfersOwnershipInvalidatesOldAdminTokenAndSupportsDelete()
            throws Exception {
        Account owner = saveVerifiedAccount("claimer@example.com", "Claim");
        AccountPrincipal principal = AccountPrincipal.from(owner);

        Event quick = eventService.create(new CreateEventCommand(
                "Rápido Antigo", LocalDate.of(2026, 12, 24), null, "Org Rápido"));
        String oldAdminToken = quick.getAdminToken();

        String redirectUrl = mockMvc.perform(post("/app/events/claim")
                        .with(user(principal))
                        .with(csrf())
                        .param("tokenOrUrl", "https://amigo-secreto.barbosalabs.dev/admin/" + oldAdminToken))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/app/events/" + quick.getId()))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();

        assertThat(redirectUrl).isEqualTo("/app/events/" + quick.getId());

        entityManager.flush();
        entityManager.clear();

        Event claimed = eventRepository.findById(quick.getId()).orElseThrow();
        assertThat(claimed.isManaged()).isTrue();
        assertThat(claimed.getAdminToken()).isNull();

        // O link antigo /admin/{oldToken} agora responde 404.
        mockMvc.perform(get("/admin/{token}", oldAdminToken))
                .andExpect(status().isNotFound());

        // Segunda tentativa de claim do mesmo token falha.
        mockMvc.perform(post("/app/events/claim")
                        .with(user(principal))
                        .with(csrf())
                        .param("tokenOrUrl", oldAdminToken))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/app"))
                .andExpect(flash().attribute("error",
                        "Evento não encontrado ou já vinculado a uma conta."));

        // Excluir evento gerenciado redireciona para /app.
        mockMvc.perform(post("/app/events/{id}/delete", claimed.getId())
                        .with(user(principal))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/app"))
                .andExpect(flash().attribute("message", "Evento apagado."));
        assertThat(eventRepository.findById(claimed.getId())).isEmpty();
    }

    private Account saveVerifiedAccount(String email, String name) {
        Instant now = Instant.parse("2026-12-01T12:00:00Z");
        Account account = new Account(name, email, "{bcrypt}hash", now);
        account.markEmailVerified(now);
        return accountRepository.saveAndFlush(account);
    }
}
