package br.com.michael.amigosecreto.event;

import br.com.michael.amigosecreto.account.Account;
import br.com.michael.amigosecreto.account.AccountRepository;
import br.com.michael.amigosecreto.common.NotFoundException;
import br.com.michael.amigosecreto.common.RuleViolationException;
import br.com.michael.amigosecreto.common.TokenGenerator;
import br.com.michael.amigosecreto.draw.AssignmentRepository;
import br.com.michael.amigosecreto.event.dto.EventSummary;
import br.com.michael.amigosecreto.notification.NotificationRepository;
import br.com.michael.amigosecreto.participant.Participant;
import br.com.michael.amigosecreto.participant.ParticipantRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Regras de criação, vinculação, arquivamento e consulta de eventos.
 *
 * <p>No modo rápido, o acesso é exclusivo por {@code adminToken} e o
 * organizador sempre entra como participante. No modo gerenciado, o acesso é
 * escopado por {@code owner_id} e a participação do organizador no sorteio é
 * opcional.
 */
@Service
public class EventService {

    public static final int MAX_ACTIVE_EVENTS_PER_ACCOUNT = 20;

    private static final String EVENT_NOT_FOUND = "Evento não encontrado.";
    private static final String ARCHIVED_ERROR =
            "Eventos arquivados não podem ser alterados. Desarquive primeiro.";

    private final EventRepository eventRepository;
    private final AccountRepository accountRepository;
    private final ParticipantRepository participantRepository;
    private final AssignmentRepository assignmentRepository;
    private final NotificationRepository notificationRepository;
    private final TokenGenerator tokenGenerator;

    public EventService(
            EventRepository eventRepository,
            AccountRepository accountRepository,
            ParticipantRepository participantRepository,
            AssignmentRepository assignmentRepository,
            NotificationRepository notificationRepository,
            TokenGenerator tokenGenerator) {
        this.eventRepository = eventRepository;
        this.accountRepository = accountRepository;
        this.participantRepository = participantRepository;
        this.assignmentRepository = assignmentRepository;
        this.notificationRepository = notificationRepository;
        this.tokenGenerator = tokenGenerator;
    }

    /**
     * Cria um evento rápido (sem conta), sempre com o organizador como
     * participante.
     */
    @Transactional
    public Event create(CreateEventCommand command) {
        Event event = new Event(
                command.name(),
                command.eventDate(),
                command.suggestedValue(),
                tokenGenerator.adminToken(),
                tokenGenerator.inviteCode(),
                Instant.now());
        eventRepository.save(event);

        Participant organizer = new Participant(
                event,
                command.organizerName(),
                tokenGenerator.accessToken(),
                true);
        participantRepository.save(organizer);
        event.getParticipants().add(organizer);

        return event;
    }

    /**
     * Cria um evento gerenciado para a conta autenticada, respeitando o teto
     * de {@value #MAX_ACTIVE_EVENTS_PER_ACCOUNT} eventos ativos.
     */
    @Transactional
    public Event createManaged(UUID ownerId, CreateManagedEventCommand command) {
        Account owner = lockAccount(ownerId);
        ensureActiveEventLimit(ownerId);

        Event event = Event.managed(
                owner,
                command.name(),
                command.eventDate(),
                command.suggestedValue(),
                tokenGenerator.inviteCode(),
                Instant.now());
        eventRepository.save(event);

        if (command.organizerParticipates()) {
            String participantName =
                    command.organizerName() == null || command.organizerName().isBlank()
                            ? owner.getName()
                            : command.organizerName().trim();
            Participant organizer = new Participant(
                    event,
                    participantName,
                    tokenGenerator.accessToken(),
                    true);
            participantRepository.save(organizer);
            event.getParticipants().add(organizer);
        }

        return event;
    }

    /**
     * Transfere a posse de um evento rápido ({@code adm_...}) para a conta
     * autenticada e anula o {@code adminToken} antigo na mesma transação.
     */
    @Transactional
    public Event claimQuickEvent(UUID ownerId, String tokenOrUrl) {
        String adminToken = extractAdminToken(tokenOrUrl);
        Account owner = lockAccount(ownerId);
        ensureActiveEventLimit(ownerId);

        Event event = eventRepository.findByAdminTokenForUpdate(adminToken)
                .orElseThrow(() -> new RuleViolationException(
                        "Evento não encontrado ou já vinculado a uma conta."));
        if (event.isManaged()) {
            throw new RuleViolationException("Este evento já está vinculado a uma conta.");
        }
        event.claimBy(owner);
        return event;
    }

    @Transactional(readOnly = true)
    public Event byAdminToken(String adminToken) {
        return eventRepository.findByAdminToken(adminToken)
                .orElseThrow(() -> new NotFoundException(EVENT_NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public Event byIdAndOwner(UUID eventId, UUID ownerId) {
        return eventRepository.findByIdAndOwner_Id(eventId, ownerId)
                .orElseThrow(() -> new NotFoundException(EVENT_NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public List<EventSummary> summariesForOwner(UUID ownerId) {
        return eventRepository.findSummariesByOwnerId(ownerId);
    }

    @Transactional(readOnly = true)
    public Event byInviteCode(String inviteCode) {
        return eventRepository.findByInviteCode(inviteCode)
                .orElseThrow(() -> new NotFoundException(EVENT_NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public Optional<Participant> findOrganizerOf(Event event) {
        return participantRepository.findByEvent_IdAndOrganizerTrue(event.getId());
    }

    @Transactional(readOnly = true)
    public Participant organizerOf(Event event) {
        return findOrganizerOf(event)
                .orElseThrow(() -> new NotFoundException("Organizador não encontrado."));
    }

    @Transactional
    public Event updateManagedDetails(
            UUID eventId,
            UUID ownerId,
            String name,
            LocalDate eventDate,
            BigDecimal suggestedValue) {
        Event event = lockOwnedEvent(eventId, ownerId);
        ensureNotArchived(event);
        event.updateDetails(name, eventDate, suggestedValue);
        return event;
    }

    @Transactional
    public Event archiveManaged(UUID eventId, UUID ownerId) {
        Event event = lockOwnedEvent(eventId, ownerId);
        if (event.isArchived()) {
            throw new RuleViolationException("O evento já está arquivado.");
        }
        event.archive(Instant.now());
        return event;
    }

    @Transactional
    public Event unarchiveManaged(UUID eventId, UUID ownerId) {
        lockAccount(ownerId);
        Event event = lockOwnedEvent(eventId, ownerId);
        if (!event.isArchived()) {
            throw new RuleViolationException("O evento não está arquivado.");
        }
        ensureActiveEventLimit(ownerId);
        event.unarchive();
        return event;
    }

    @Transactional
    public Event setRegistrationByAdminToken(String adminToken, boolean open) {
        Event event = eventRepository.findByAdminTokenForUpdate(adminToken)
                .orElseThrow(() -> new NotFoundException(EVENT_NOT_FOUND));
        return applySetRegistration(event, open);
    }

    @Transactional
    public Event setRegistrationManaged(UUID eventId, UUID ownerId, boolean open) {
        Event event = lockOwnedEvent(eventId, ownerId);
        return applySetRegistration(event, open);
    }

    @Transactional
    public Event regenerateInviteCodeByAdminToken(String adminToken) {
        Event event = eventRepository.findByAdminTokenForUpdate(adminToken)
                .orElseThrow(() -> new NotFoundException(EVENT_NOT_FOUND));
        ensureNotArchived(event);
        event.regenerateInviteCode(tokenGenerator.inviteCode());
        return event;
    }

    @Transactional
    public Event regenerateInviteCodeManaged(UUID eventId, UUID ownerId) {
        Event event = lockOwnedEvent(eventId, ownerId);
        ensureNotArchived(event);
        event.regenerateInviteCode(tokenGenerator.inviteCode());
        return event;
    }

    @Transactional
    public Event reopenByAdminToken(String adminToken) {
        Event event = eventRepository.findByAdminTokenForUpdate(adminToken)
                .orElseThrow(() -> new NotFoundException(EVENT_NOT_FOUND));
        return applyReopen(event);
    }

    @Transactional
    public Event reopenManaged(UUID eventId, UUID ownerId) {
        Event event = lockOwnedEvent(eventId, ownerId);
        return applyReopen(event);
    }

    @Transactional
    public void deleteByAdminToken(String adminToken) {
        Event event = eventRepository.findByAdminTokenForUpdate(adminToken)
                .orElseThrow(() -> new NotFoundException(EVENT_NOT_FOUND));
        eventRepository.deleteByIdBulk(event.getId());
    }

    @Transactional
    public void deleteManaged(UUID eventId, UUID ownerId) {
        Event event = lockOwnedEvent(eventId, ownerId);
        eventRepository.deleteByIdBulk(event.getId());
    }

    private Event applySetRegistration(Event event, boolean open) {
        ensureNotArchived(event);
        if (!event.isOpen()) {
            throw new RuleViolationException(
                    "As inscrições só podem ser alteradas antes do sorteio.");
        }
        event.setRegistrationOpen(open);
        return event;
    }

    private Event applyReopen(Event event) {
        ensureNotArchived(event);
        if (event.getStatus() != EventStatus.DRAWN) {
            throw new RuleViolationException("O evento já está aberto para edição.");
        }
        assignmentRepository.deleteByEventId(event.getId());
        notificationRepository.deleteByEventId(event.getId());
        participantRepository.resetFirstViewedAtByEventId(event.getId());
        event.reopen();
        return event;
    }

    private Account lockAccount(UUID ownerId) {
        return accountRepository.findByIdForUpdate(ownerId)
                .orElseThrow(() -> new NotFoundException("Conta não encontrada."));
    }

    private Event lockOwnedEvent(UUID eventId, UUID ownerId) {
        return eventRepository.findByIdAndOwnerIdForUpdate(eventId, ownerId)
                .orElseThrow(() -> new NotFoundException(EVENT_NOT_FOUND));
    }

    private void ensureActiveEventLimit(UUID ownerId) {
        if (eventRepository.countByOwner_IdAndArchivedAtIsNull(ownerId)
                >= MAX_ACTIVE_EVENTS_PER_ACCOUNT) {
            throw new RuleViolationException(
                    "Você atingiu o limite de "
                            + MAX_ACTIVE_EVENTS_PER_ACCOUNT
                            + " eventos ativos.");
        }
    }

    private static void ensureNotArchived(Event event) {
        if (event.isArchived()) {
            throw new RuleViolationException(ARCHIVED_ERROR);
        }
    }

    private static String extractAdminToken(String tokenOrUrl) {
        if (tokenOrUrl == null || tokenOrUrl.isBlank()) {
            throw new RuleViolationException("Informe o link ou token do painel do evento.");
        }
        String value = tokenOrUrl.trim();
        int queryIdx = value.indexOf('?');
        if (queryIdx >= 0) {
            value = value.substring(0, queryIdx);
        }
        int fragmentIdx = value.indexOf('#');
        if (fragmentIdx >= 0) {
            value = value.substring(0, fragmentIdx);
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        int adminIndex = value.lastIndexOf("/admin/");
        if (adminIndex >= 0) {
            value = value.substring(adminIndex + "/admin/".length());
            int slashIdx = value.indexOf('/');
            if (slashIdx >= 0) {
                value = value.substring(0, slashIdx);
            }
        }
        if (!value.startsWith("adm_") || value.length() <= "adm_".length()) {
            throw new RuleViolationException(
                    "Evento não encontrado ou já vinculado a uma conta.");
        }
        return value;
    }
}
