package br.com.michael.amigosecreto.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.michael.amigosecreto.event.Event;
import br.com.michael.amigosecreto.event.EventRepository;
import br.com.michael.amigosecreto.event.EventStatus;
import br.com.michael.amigosecreto.event.dto.EventSummary;
import br.com.michael.amigosecreto.participant.Participant;
import br.com.michael.amigosecreto.participant.ParticipantRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AccountPersistenceTest {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountTokenRepository accountTokenRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private ParticipantRepository participantRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void persistsAccountAndTokensAndSupportsTokenQueries() {
        Instant t0 = Instant.parse("2026-12-01T12:00:00Z");
        Account account = new Account("Maria", "maria@example.com", "{bcrypt}hash", t0);
        accountRepository.saveAndFlush(account);

        assertNotNull(account.getId());
        assertFalse(account.isEmailVerified());
        assertTrue(accountRepository.existsByEmail("maria@example.com"));
        assertTrue(accountRepository.findByEmail("maria@example.com").isPresent());

        AccountToken verifyOld = new AccountToken(
                account,
                AccountTokenType.EMAIL_VERIFY,
                "a".repeat(64),
                t0.plus(24, ChronoUnit.HOURS),
                t0);
        AccountToken verifyLatest = new AccountToken(
                account,
                AccountTokenType.EMAIL_VERIFY,
                "b".repeat(64),
                t0.plus(25, ChronoUnit.HOURS),
                t0.plusSeconds(90));
        AccountToken resetToken = new AccountToken(
                account,
                AccountTokenType.PASSWORD_RESET,
                "c".repeat(64),
                t0.plus(30, ChronoUnit.MINUTES),
                t0.plusSeconds(120));
        accountTokenRepository.saveAllAndFlush(List.of(verifyOld, verifyLatest, resetToken));

        AccountToken found = accountTokenRepository
                .findByTokenHashAndType("b".repeat(64), AccountTokenType.EMAIL_VERIFY)
                .orElseThrow();
        assertEquals(verifyLatest.getId(), found.getId());
        assertTrue(found.isActive(t0.plusSeconds(100)));
        assertFalse(found.isExpired(t0.plusSeconds(100)));

        AccountToken latestVerify = accountTokenRepository
                .findFirstByAccount_IdAndTypeOrderByCreatedAtDesc(
                        account.getId(), AccountTokenType.EMAIL_VERIFY)
                .orElseThrow();
        assertEquals(verifyLatest.getId(), latestVerify.getId());

        assertEquals(2L, accountTokenRepository.countByAccountIdAndTypeSince(
                account.getId(), AccountTokenType.EMAIL_VERIFY, t0));
        assertEquals(1L, accountTokenRepository.countByAccountIdAndTypeSince(
                account.getId(), AccountTokenType.EMAIL_VERIFY, t0.plusSeconds(60)));

        int invalidated = accountTokenRepository.invalidateActiveByAccountIdAndType(
                account.getId(), AccountTokenType.EMAIL_VERIFY, t0.plusSeconds(180));
        assertEquals(2, invalidated);

        accountTokenRepository.flush();
        List<AccountToken> allTokens = accountTokenRepository.findAll();
        long activeVerify = allTokens.stream()
                .filter(t -> t.getType() == AccountTokenType.EMAIL_VERIFY && !t.isUsed())
                .count();
        assertEquals(0L, activeVerify);

        account = accountRepository.findById(account.getId()).orElseThrow();
        account.markEmailVerified(t0.plusSeconds(200));
        accountRepository.saveAndFlush(account);
        assertTrue(account.isEmailVerified());
    }

    @Test
    void deletesOnlyUnverifiedAccountsOlderThanCutoff() {
        Instant oldTime = Instant.parse("2026-11-01T10:00:00Z");
        Instant recentTime = Instant.parse("2026-11-30T10:00:00Z");
        Instant cutoff = Instant.parse("2026-11-24T10:00:00Z");

        Account oldUnverified = new Account("Antiga", "old@example.com", "h1", oldTime);
        Account recentUnverified = new Account("Recente", "recent@example.com", "h2", recentTime);
        Account oldVerified = new Account("Verificada", "verified@example.com", "h3", oldTime);
        oldVerified.markEmailVerified(oldTime.plusSeconds(60));
        accountRepository.saveAllAndFlush(List.of(oldUnverified, recentUnverified, oldVerified));

        int removed = accountRepository.deleteUnverifiedCreatedBefore(cutoff);
        assertEquals(1, removed);
        assertFalse(accountRepository.existsByEmail("old@example.com"));
        assertTrue(accountRepository.existsByEmail("recent@example.com"));
        assertTrue(accountRepository.existsByEmail("verified@example.com"));
    }

    @Test
    void persistsMultipleManagedEventsWithNullAdminTokenAndBuildsSummaries() {
        Instant t0 = Instant.parse("2026-12-01T10:00:00Z");
        Account owner = new Account("João", "joao@example.com", "hash1", t0);
        Account other = new Account("Outro", "other@example.com", "hash2", t0);
        accountRepository.saveAllAndFlush(List.of(owner, other));

        Event first = Event.managed(
                owner, "Família", LocalDate.of(2026, 12, 24),
                new BigDecimal("100.00"), "inv_m1", t0);
        Event second = Event.managed(
                owner, "Empresa", LocalDate.of(2026, 12, 20),
                null, "inv_m2", t0.plusSeconds(60));
        Event archived = Event.managed(
                owner, "Passado", LocalDate.of(2025, 12, 24),
                null, "inv_m3", t0.minusSeconds(60));
        archived.archive(t0.plusSeconds(120));
        eventRepository.saveAllAndFlush(List.of(first, second, archived));

        assertTrue(first.isManaged());
        assertNull(first.getAdminToken());
        assertNull(second.getAdminToken());
        assertTrue(archived.isArchived());
        assertFalse(archived.isRegistrationOpen());
        assertFalse(archived.canJoin());

        archived.unarchive();
        assertFalse(archived.isArchived());
        assertTrue(archived.isOpen());
        archived.archive(t0.plusSeconds(180));

        Participant p1 = new Participant(first, "Ana", "p_m1", true);
        Participant p2 = new Participant(first, "Beto", "p_m2", false);
        participantRepository.saveAllAndFlush(List.of(p1, p2));
        participantRepository.markFirstViewedIfAbsent(
                p1.getId(), first.getId(), t0.plusSeconds(300));

        assertEquals(2L, eventRepository.countByOwner_IdAndArchivedAtIsNull(owner.getId()));
        assertTrue(eventRepository.findByIdAndOwnerIdForUpdate(first.getId(), owner.getId()).isPresent());
        assertTrue(eventRepository.findByIdAndOwnerIdForUpdate(first.getId(), other.getId()).isEmpty());

        List<EventSummary> summaries = eventRepository.findSummariesByOwnerId(owner.getId());
        assertEquals(3, summaries.size());

        EventSummary latestSummary = summaries.get(0);
        assertEquals(second.getId(), latestSummary.id());
        assertEquals(0L, latestSummary.participantCount());
        assertEquals(0L, latestSummary.viewedCount());
        assertFalse(latestSummary.isArchived());

        EventSummary firstSummary = summaries.get(1);
        assertEquals(first.getId(), firstSummary.id());
        assertEquals(EventStatus.OPEN, firstSummary.status());
        assertEquals(2L, firstSummary.participantCount());
        assertEquals(1L, firstSummary.viewedCount());

        EventSummary archivedSummary = summaries.get(2);
        assertEquals(archived.getId(), archivedSummary.id());
        assertTrue(archivedSummary.isArchived());
    }

    @Test
    void claimByTransfersQuickEventAndNullsAdminToken() {
        Instant t0 = Instant.parse("2026-12-01T10:00:00Z");
        Account owner = new Account("Clara", "clara@example.com", "hash", t0);
        accountRepository.saveAndFlush(owner);

        Event quick = new Event(
                "Rápido", LocalDate.of(2026, 12, 22), null, "adm_claim_1", "inv_claim_1", t0);
        eventRepository.saveAndFlush(quick);

        quick.claimBy(owner);
        quick.updateDetails("Rápido Gerenciado", LocalDate.of(2026, 12, 23), new BigDecimal("75.00"));
        eventRepository.saveAndFlush(quick);

        assertTrue(quick.isManaged());
        assertNull(quick.getAdminToken());
        assertTrue(eventRepository.findByAdminToken("adm_claim_1").isEmpty());
        assertTrue(eventRepository.findByIdAndOwner_Id(quick.getId(), owner.getId()).isPresent());
        assertEquals("Rápido Gerenciado", quick.getName());
        assertEquals(new BigDecimal("75.00"), quick.getSuggestedValue());
    }

    @Test
    void deletingAccountCascadesToTokensEventsAndParticipants() {
        Instant t0 = Instant.parse("2026-12-01T10:00:00Z");
        Account account = new Account("Lucas", "lucas@example.com", "hash", t0);
        accountRepository.saveAndFlush(account);

        AccountToken token = new AccountToken(
                account,
                AccountTokenType.EMAIL_VERIFY,
                "d".repeat(64),
                t0.plus(24, ChronoUnit.HOURS),
                t0);
        accountTokenRepository.saveAndFlush(token);

        Event event = Event.managed(account, "Cascata", null, null, "inv_cas_acc", t0);
        eventRepository.saveAndFlush(event);
        participantRepository.saveAndFlush(new Participant(event, "P1", "p_cas_acc", false));

        int deleted = accountRepository.deleteByIdBulk(account.getId());
        assertEquals(1, deleted);

        assertEquals(0L, accountRepository.count());
        assertEquals(0L, accountTokenRepository.count());
        assertEquals(0L, eventRepository.count());
        assertEquals(0L, participantRepository.count());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void enforcesExclusiveEventModeConstraint() {
        Instant t0 = Instant.parse("2026-12-01T10:00:00Z");
        Account owner = new Account("Constraint", "constraint@example.com", "hash", t0);
        accountRepository.save(owner);
        try {
            assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                    """
                    INSERT INTO event (id, name, admin_token, invite_code, registration_open,
                                       status, draw_count, created_at, owner_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    UUID.randomUUID(),
                    "Ambos Preenchidos",
                    "adm_conflict",
                    "inv_conflict_1",
                    true,
                    "OPEN",
                    0,
                    Timestamp.from(t0),
                    owner.getId()));

            assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                    """
                    INSERT INTO event (id, name, admin_token, invite_code, registration_open,
                                       status, draw_count, created_at, owner_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    UUID.randomUUID(),
                    "Ambos Nulos",
                    null,
                    "inv_conflict_2",
                    true,
                    "OPEN",
                    0,
                    Timestamp.from(t0),
                    null));
        } finally {
            jdbcTemplate.update("DELETE FROM account WHERE id = ?", owner.getId());
        }
    }
}
