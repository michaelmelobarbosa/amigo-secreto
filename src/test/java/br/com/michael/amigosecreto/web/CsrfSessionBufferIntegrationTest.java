package br.com.michael.amigosecreto.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.michael.amigosecreto.event.CreateEventCommand;
import br.com.michael.amigosecreto.event.Event;
import br.com.michael.amigosecreto.event.EventRepository;
import br.com.michael.amigosecreto.event.EventService;
import br.com.michael.amigosecreto.participant.Participant;
import br.com.michael.amigosecreto.participant.ParticipantService;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

/**
 * Regressão do truncamento de página pública por causa do buffer do Tomcat.
 *
 * <p>As páginas tokenizadas com formulário passam dos 8 KB do buffer padrão de
 * resposta. Se o token CSRF (que aloca a sessão) só é lido no meio da renderização,
 * o Tomcat já commitou a resposta e a sessão não pode mais ser criada: a página
 * chega pela metade. O teste sobe um Tomcat real para que o buffer exista — o
 * {@code MockMvc} não reproduz o problema.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class CsrfSessionBufferIntegrationTest {

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    private final EventService eventService;
    private final ParticipantService participantService;
    private final EventRepository eventRepository;

    private Event event;
    private Participant participant;

    @Autowired
    CsrfSessionBufferIntegrationTest(
            EventService eventService, ParticipantService participantService, EventRepository eventRepository) {
        this.eventService = eventService;
        this.participantService = participantService;
        this.eventRepository = eventRepository;
    }

    @BeforeEach
    void setUp() {
        event = eventService.create(new CreateEventCommand(
                "Regressão buffer", LocalDate.of(2026, 12, 24), new BigDecimal("50.00"), "Michael"));
        participant = participantService.addByOrganizer(event, "Ana", "Um livro");
    }

    @AfterEach
    void tearDown() {
        eventRepository.deleteById(event.getId());
    }

    @Test
    void participantPageArrivesCompleteForAnonymousVisitor() throws Exception {
        HttpResponse<String> response = get("/p/" + participant.getAccessToken());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Set-Cookie")).hasValueSatisfying(
                cookie -> assertThat(cookie).contains("JSESSIONID"));
        assertThat(response.body()).hasSizeGreaterThan(8192).contains("Salvar lista").contains("</html>");
    }

    @Test
    void adminDashboardArrivesCompleteForAnonymousOrganizer() throws Exception {
        HttpResponse<String> response = get("/admin/" + event.getAdminToken());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).hasSizeGreaterThan(8192).contains("</html>");
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
