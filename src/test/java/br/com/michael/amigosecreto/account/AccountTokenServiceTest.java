package br.com.michael.amigosecreto.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AccountTokenServiceTest {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountTokenRepository accountTokenRepository;

    private MutableClock clock;
    private AccountTokenService tokenService;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-01T12:00:00Z"));
        tokenService = new AccountTokenService(accountTokenRepository, accountRepository, clock);
    }

    @Test
    void storesOnlySha256HashAndInvalidatesPreviousActiveTokensOfSameType() {
        Account account = accountRepository.saveAndFlush(
                new Account("Ana", "ana@example.com", "hash", clock.instant()));

        String firstRaw = tokenService
                .issueTokenIfAllowed(account.getId(), AccountTokenType.EMAIL_VERIFY)
                .orElseThrow();
        clock.advance(Duration.ofSeconds(60));
        String secondRaw = tokenService
                .issueTokenIfAllowed(account.getId(), AccountTokenType.EMAIL_VERIFY)
                .orElseThrow();

        // Tipo diferente não é invalidado pela reemissão de EMAIL_VERIFY.
        String resetRaw = tokenService
                .issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET)
                .orElseThrow();

        assertThat(firstRaw).hasSizeGreaterThanOrEqualTo(43);
        assertThat(accountTokenRepository.findByTokenHashAndType(
                        firstRaw, AccountTokenType.EMAIL_VERIFY))
                .isEmpty();

        AccountToken storedSecond = accountTokenRepository.findByTokenHashAndType(
                        tokenService.hash(secondRaw), AccountTokenType.EMAIL_VERIFY)
                .orElseThrow();
        assertThat(storedSecond.getTokenHash()).hasSize(64).isNotEqualTo(secondRaw);

        assertThat(tokenService.findActiveToken(firstRaw, AccountTokenType.EMAIL_VERIFY)).isEmpty();
        assertThat(tokenService.findActiveToken(secondRaw, AccountTokenType.EMAIL_VERIFY)).isPresent();
        assertThat(tokenService.findActiveToken(resetRaw, AccountTokenType.PASSWORD_RESET)).isPresent();
    }

    @Test
    void enforcesCooldown60sShortWindow3In20MinAndDailyWindow5In24h() {
        Account account = accountRepository.saveAndFlush(
                new Account("Beto", "beto@example.com", "hash", clock.instant()));

        // 1º envio em t=0s
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET))
                .isPresent();

        // Cooldown de 60s bloqueia em t=59s e libera em t=60s.
        clock.advance(Duration.ofSeconds(59));
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET))
                .isEmpty();

        clock.advance(Duration.ofSeconds(1));
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET))
                .isPresent();

        // 3º envio em t=120s
        clock.advance(Duration.ofSeconds(60));
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET))
                .isPresent();

        // 4º envio em t=180s bloqueado pelo teto de 3 em 20 minutos.
        clock.advance(Duration.ofSeconds(60));
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET))
                .isEmpty();

        // Avança além de 20 minutos do 1º envio (t=1201s): libera 4º e 5º.
        clock.set(Instant.parse("2026-12-01T12:20:01Z"));
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET))
                .isPresent();

        clock.advance(Duration.ofSeconds(61));
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET))
                .isPresent();

        // Mesmo após nova janela de 20 minutos, teto de 5 em 24h bloqueia o 6º.
        clock.advance(Duration.ofMinutes(25));
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET))
                .isEmpty();

        // Tipo distinto mantém contadores independentes.
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.EMAIL_VERIFY))
                .isPresent();

        // Após 24 horas do 1º envio, libera novamente.
        clock.set(Instant.parse("2026-12-02T12:00:01Z"));
        assertThat(tokenService.issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET))
                .isPresent();
    }

    @Test
    void respects24hAnd30MinTokenExpirations() {
        Account account = accountRepository.saveAndFlush(
                new Account("Clara", "clara@example.com", "hash", clock.instant()));

        String verifyToken = tokenService
                .issueTokenIfAllowed(account.getId(), AccountTokenType.EMAIL_VERIFY)
                .orElseThrow();
        String resetToken = tokenService
                .issueTokenIfAllowed(account.getId(), AccountTokenType.PASSWORD_RESET)
                .orElseThrow();

        clock.advance(Duration.ofMinutes(29));
        assertThat(tokenService.findActiveToken(resetToken, AccountTokenType.PASSWORD_RESET))
                .isPresent();
        assertThat(tokenService.findActiveToken(verifyToken, AccountTokenType.EMAIL_VERIFY))
                .isPresent();

        clock.advance(Duration.ofMinutes(1));
        assertThat(tokenService.findActiveToken(resetToken, AccountTokenType.PASSWORD_RESET))
                .isEmpty();
        assertThat(tokenService.findActiveToken(verifyToken, AccountTokenType.EMAIL_VERIFY))
                .isPresent();

        clock.advance(Duration.ofHours(23).plusMinutes(30));
        Optional<AccountToken> expiredVerify =
                tokenService.findActiveToken(verifyToken, AccountTokenType.EMAIL_VERIFY);
        assertThat(expiredVerify).isEmpty();
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        private void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
