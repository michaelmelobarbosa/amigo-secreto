package br.com.michael.amigosecreto.admin;

import br.com.michael.amigosecreto.admin.dto.AddParticipantForm;
import br.com.michael.amigosecreto.admin.dto.AdminDashboardView;
import br.com.michael.amigosecreto.admin.dto.EditEventForm;
import br.com.michael.amigosecreto.admin.dto.ExclusionGroupForm;
import br.com.michael.amigosecreto.admin.dto.ParticipantRowView;
import br.com.michael.amigosecreto.admin.dto.SendLinksForm;
import br.com.michael.amigosecreto.common.LinkBuilder;
import br.com.michael.amigosecreto.event.Event;
import br.com.michael.amigosecreto.event.EventService;
import br.com.michael.amigosecreto.event.EventStatus;
import br.com.michael.amigosecreto.exclusion.ExclusionGroupService;
import br.com.michael.amigosecreto.exclusion.dto.ExclusionGroupView;
import br.com.michael.amigosecreto.invite.InviteLinks;
import br.com.michael.amigosecreto.invite.InviteService;
import br.com.michael.amigosecreto.notification.NotificationService;
import br.com.michael.amigosecreto.notification.NotificationStatus;
import br.com.michael.amigosecreto.participant.Participant;
import br.com.michael.amigosecreto.participant.ParticipantService;
import br.com.michael.amigosecreto.participant.dto.ParticipantRow;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

/**
 * Monta o modelo de tela do painel do organizador para os dois modos
 * ({@code /admin/{adminToken}} e {@code /app/events/{id}}), sem nunca consultar
 * nem expor {@code Assignment}.
 */
@Component
public class AdminDashboardAssembler {

    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");
    private static final DateTimeFormatter DRAWN_AT_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final EventService eventService;
    private final ParticipantService participantService;
    private final InviteService inviteService;
    private final LinkBuilder linkBuilder;
    private final ExclusionGroupService exclusionGroupService;
    private final NotificationService notificationService;

    public AdminDashboardAssembler(
            EventService eventService,
            ParticipantService participantService,
            InviteService inviteService,
            LinkBuilder linkBuilder,
            ExclusionGroupService exclusionGroupService,
            NotificationService notificationService) {
        this.eventService = eventService;
        this.participantService = participantService;
        this.inviteService = inviteService;
        this.linkBuilder = linkBuilder;
        this.exclusionGroupService = exclusionGroupService;
        this.notificationService = notificationService;
    }

    public String populateAndRender(
            Event event, String actionBasePath, boolean managedMode, Model model) {
        Optional<Participant> organizer = eventService.findOrganizerOf(event);
        List<ParticipantRow> rows = participantService.rowsFor(event);
        List<ExclusionGroupView> exclusionGroups = exclusionGroupService.viewsFor(event);
        Map<UUID, NotificationStatus> statuses =
                notificationService.statusesFor(event, event.getDrawCount());

        Map<String, Long> nameCounts = rows.stream()
                .collect(Collectors.groupingBy(
                        row -> normalizedName(row.name()), Collectors.counting()));

        boolean archived = event.isArchived();
        boolean canEdit = event.isOpen() && !archived;
        boolean canManageExclusions = event.isOpen() && !archived;

        List<ParticipantRowView> participants = rows.stream()
                .map(row -> new ParticipantRowView(
                        row.id(),
                        row.name(),
                        linkBuilder.participant(row.accessToken()),
                        inviteService.participantWhatsappUrl(event, row.name(), row.accessToken()),
                        row.organizer(),
                        row.firstViewedAt(),
                        nameCounts.getOrDefault(normalizedName(row.name()), 0L) > 1,
                        canEdit && !row.organizer(),
                        row.email(),
                        emailStatusLabel(row.email(), event.getDrawCount(), statuses.get(row.id())),
                        !archived && event.getDrawCount() > 0 && hasEmail(row.email())))
                .toList();

        InviteLinks links = inviteService.linksFor(event, organizer);
        boolean drawn = event.getStatus() == EventStatus.DRAWN;
        boolean hasExclusionGroups = !exclusionGroups.isEmpty();
        int minParticipantsToDraw = hasExclusionGroups ? 4 : 3;
        boolean canDraw = canEdit && participants.size() >= minParticipantsToDraw;
        String drawDisabledReason = canEdit && !canDraw
                ? (hasExclusionGroups
                        ? "Com restrições, são necessários pelo menos 4 participantes."
                        : "São necessários pelo menos 3 participantes.")
                : null;
        String drawnAtLabel = drawn && event.getDrawnAt() != null
                ? DRAWN_AT_FORMAT.format(event.getDrawnAt().atZone(SAO_PAULO))
                : null;
        String statusLabel = archived
                ? "Arquivado"
                : (event.isOpen()
                        ? (event.isRegistrationOpen()
                                ? "Inscrições abertas"
                                : "Inscrições encerradas")
                        : "Sorteio realizado");

        AdminDashboardView view = new AdminDashboardView(
                event.getName(),
                event.getEventDate(),
                event.getSuggestedValue(),
                statusLabel,
                event.isRegistrationOpen(),
                archived,
                managedMode,
                organizer.isPresent(),
                event.getDrawCount(),
                event.getDrawnAt(),
                links.inviteUrl(),
                links.inviteWhatsappUrl(),
                links.organizerUrl(),
                links.organizerWhatsappUrl(),
                participants.size(),
                participants.stream().anyMatch(ParticipantRowView::duplicateName),
                participants,
                canEdit,
                canEdit && participants.size() < ParticipantService.MAX_PARTICIPANTS,
                ParticipantService.MAX_PARTICIPANTS,
                exclusionGroups,
                canManageExclusions,
                canDraw,
                drawDisabledReason,
                drawn,
                event.getDrawCount() > 1,
                drawn && !archived,
                !drawn && !archived,
                drawnAtLabel);

        model.addAttribute("event", view);
        model.addAttribute("links", links);
        model.addAttribute("actionBasePath", actionBasePath);
        model.addAttribute("managedMode", managedMode);
        model.addAttribute("adminToken", event.getAdminToken());
        model.addAttribute("eventId", event.getId());
        if (!model.containsAttribute("addParticipantForm")) {
            model.addAttribute("addParticipantForm", new AddParticipantForm("", "", ""));
        }
        if (!model.containsAttribute("sendLinksForm")) {
            model.addAttribute("sendLinksForm", new SendLinksForm(""));
        }
        if (!model.containsAttribute("exclusionGroupForm")) {
            model.addAttribute("exclusionGroupForm", new ExclusionGroupForm("", List.of()));
        }
        if (!model.containsAttribute("editEventForm")) {
            model.addAttribute(
                    "editEventForm",
                    new EditEventForm(
                            event.getName(), event.getEventDate(), event.getSuggestedValue()));
        }
        return "admin/dashboard";
    }

    private static String normalizedName(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean hasEmail(String email) {
        return email != null && !email.isBlank();
    }

    private static String emailStatusLabel(
            String email, int drawCount, NotificationStatus status) {
        if (!hasEmail(email)) {
            return "Sem e-mail";
        }
        if (drawCount == 0) {
            return "Aguardando sorteio";
        }
        if (status == null) {
            return "Não enfileirado";
        }
        return switch (status) {
            case PENDING -> "Pendente";
            case SENT -> "Enviado";
            case FAILED -> "Falhou";
            case SKIPPED -> "Ignorado";
        };
    }
}
