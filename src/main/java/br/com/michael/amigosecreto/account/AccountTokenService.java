package br.com.michael.amigosecreto.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Emite, valida e invalida tokens de confirmação de e-mail e redefinição de
 * senha armazenando apenas o hash SHA-256 e impondo limites por conta e tipo
 * (cooldown de 60s, máximo 3 em 20 minutos e 5 em 24 horas).
 */
@Service
public class AccountTokenService {

    static final Duration EMAIL_VERIFY_TTL = Duration.ofHours(24);
    static final Duration PASSWORD_RESET_TTL = Duration.ofMinutes(30);
    static final Duration COOLDOWN = Duration.ofSeconds(60);
    static final Duration SHORT_WINDOW = Duration.ofMinutes(20);
    static final Duration DAILY_WINDOW = Duration.ofHours(24);
    static final int MAX_PER_SHORT_WINDOW = 3;
    static final int MAX_PER_DAILY_WINDOW = 5;

    private static final int TOKEN_BYTES = 32;

    private final AccountTokenRepository accountTokenRepository;
    private final AccountRepository accountRepository;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public AccountTokenService(
            AccountTokenRepository accountTokenRepository,
            AccountRepository accountRepository) {
        this(accountTokenRepository, accountRepository, Clock.systemUTC());
    }

    AccountTokenService(
            AccountTokenRepository accountTokenRepository,
            AccountRepository accountRepository,
            Clock clock) {
        this.accountTokenRepository = accountTokenRepository;
        this.accountRepository = accountRepository;
        this.clock = clock;
    }

    /**
     * Emite um novo token para a conta se o cooldown e os tetos por janela não
     * tiverem sido atingidos, invalidando tokens anteriores ainda ativos do
     * mesmo tipo. Retorna o token em claro para envio por e-mail.
     */
    @Transactional
    public Optional<String> issueTokenIfAllowed(UUID accountId, AccountTokenType type) {
        Instant now = clock.instant();
        if (isRateLimited(accountId, type, now)) {
            return Optional.empty();
        }

        accountTokenRepository.invalidateActiveByAccountIdAndType(accountId, type, now);

        String rawToken = generateRawToken();
        Duration ttl = type == AccountTokenType.EMAIL_VERIFY
                ? EMAIL_VERIFY_TTL
                : PASSWORD_RESET_TTL;
        AccountToken token = new AccountToken(
                accountRepository.getReferenceById(accountId),
                type,
                hash(rawToken),
                now.plus(ttl),
                now);
        accountTokenRepository.save(token);
        return Optional.of(rawToken);
    }

    @Transactional(readOnly = true)
    public Optional<AccountToken> findActiveToken(String rawToken, AccountTokenType type) {
        if (rawToken == null) {
            return Optional.empty();
        }
        String trimmed = rawToken.trim();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return accountTokenRepository
                .findByTokenHashAndType(hash(trimmed), type)
                .filter(token -> token.isActive(now));
    }

    @Transactional
    public void consumeAllActive(UUID accountId, AccountTokenType type) {
        accountTokenRepository.invalidateActiveByAccountIdAndType(accountId, type, clock.instant());
    }

    public String hash(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 indisponível na JVM.", exception);
        }
    }

    private boolean isRateLimited(UUID accountId, AccountTokenType type, Instant now) {
        Optional<AccountToken> latest = accountTokenRepository
                .findFirstByAccount_IdAndTypeOrderByCreatedAtDesc(accountId, type);
        if (latest.isPresent() && now.isBefore(latest.get().getCreatedAt().plus(COOLDOWN))) {
            return true;
        }

        long shortCount = accountTokenRepository.countByAccountIdAndTypeSince(
                accountId, type, now.minus(SHORT_WINDOW));
        if (shortCount >= MAX_PER_SHORT_WINDOW) {
            return true;
        }

        long dailyCount = accountTokenRepository.countByAccountIdAndTypeSince(
                accountId, type, now.minus(DAILY_WINDOW));
        return dailyCount >= MAX_PER_DAILY_WINDOW;
    }

    private String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
