package br.com.michael.amigosecreto.account;

import br.com.michael.amigosecreto.common.NotFoundException;
import br.com.michael.amigosecreto.common.RuleViolationException;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Regras de negócio da conta de organizador: cadastro, confirmação de e-mail,
 * recuperação de senha, alteração de perfil/senha e exclusão em cascata.
 *
 * <p>O envio de e-mail ocorre sempre após o commit da transação para nunca
 * segurar lock {@code PESSIMISTIC_WRITE} durante chamadas HTTP ao provedor.
 */
@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final AccountTokenService accountTokenService;
    private final AuthEmailMailer authEmailMailer;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Autowired
    public AccountService(
            AccountRepository accountRepository,
            AccountTokenService accountTokenService,
            AuthEmailMailer authEmailMailer,
            PasswordEncoder passwordEncoder,
            TransactionTemplate transactionTemplate) {
        this(
                accountRepository,
                accountTokenService,
                authEmailMailer,
                passwordEncoder,
                transactionTemplate,
                Clock.systemUTC());
    }

    AccountService(
            AccountRepository accountRepository,
            AccountTokenService accountTokenService,
            AuthEmailMailer authEmailMailer,
            PasswordEncoder passwordEncoder,
            TransactionTemplate transactionTemplate,
            Clock clock) {
        this.accountRepository = accountRepository;
        this.accountTokenService = accountTokenService;
        this.authEmailMailer = authEmailMailer;
        this.passwordEncoder = passwordEncoder;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    /**
     * Cadastra uma nova conta não verificada ou, se o e-mail já existir sem
     * verificação, reemite o token dentro dos limites configurados. Contas já
     * verificadas são ignoradas silenciosamente (anti-enumeração).
     */
    public void register(String name, String email, String rawPassword) {
        String cleanName = name.trim();
        String normalizedEmail = normalizeEmail(email);

        PendingAuthEmail pending = transactionTemplate.execute(status -> {
            Optional<Account> existingOpt = accountRepository.findByEmail(normalizedEmail);
            if (existingOpt.isPresent()) {
                Account existing = accountRepository
                        .findByIdForUpdate(existingOpt.get().getId())
                        .orElse(null);
                if (existing == null || existing.isEmailVerified()) {
                    return null;
                }
                return accountTokenService
                        .issueTokenIfAllowed(existing.getId(), AccountTokenType.EMAIL_VERIFY)
                        .map(token -> new PendingAuthEmail(
                                existing.getName(), existing.getEmail(), token))
                        .orElse(null);
            }

            Account account = new Account(
                    cleanName,
                    normalizedEmail,
                    passwordEncoder.encode(rawPassword),
                    clock.instant());
            accountRepository.saveAndFlush(account);

            return accountTokenService
                    .issueTokenIfAllowed(account.getId(), AccountTokenType.EMAIL_VERIFY)
                    .map(token -> new PendingAuthEmail(
                            account.getName(), account.getEmail(), token))
                    .orElse(null);
        });

        if (pending != null) {
            authEmailMailer.sendEmailVerification(
                    pending.accountName(), pending.email(), pending.rawToken());
        }
    }

    /**
     * Confirma o e-mail a partir do token de uso único (validade de 24h).
     */
    public boolean verifyEmail(String rawToken) {
        Boolean verified = transactionTemplate.execute(status -> {
            Optional<AccountToken> tokenOpt = accountTokenService
                    .findActiveToken(rawToken, AccountTokenType.EMAIL_VERIFY);
            if (tokenOpt.isEmpty()) {
                return false;
            }
            UUID accountId = tokenOpt.get().getAccount().getId();
            Account account = accountRepository.findByIdForUpdate(accountId).orElse(null);
            if (account == null) {
                return false;
            }
            if (accountTokenService
                    .findActiveToken(rawToken, AccountTokenType.EMAIL_VERIFY)
                    .isEmpty()) {
                return false;
            }
            account.markEmailVerified(clock.instant());
            accountTokenService.consumeAllActive(account.getId(), AccountTokenType.EMAIL_VERIFY);
            return true;
        });
        return Boolean.TRUE.equals(verified);
    }

    public void resendVerificationEmail(String email) {
        issueAndSendAuthEmail(email, AccountTokenType.EMAIL_VERIFY, false);
    }

    public void requestPasswordReset(String email) {
        issueAndSendAuthEmail(email, AccountTokenType.PASSWORD_RESET, true);
    }

    @Transactional(readOnly = true)
    public boolean isPasswordResetTokenValid(String rawToken) {
        return accountTokenService
                .findActiveToken(rawToken, AccountTokenType.PASSWORD_RESET)
                .isPresent();
    }

    /**
     * Redefine a senha se o token de reset (validade de 30 min) estiver ativo.
     */
    public boolean resetPassword(String rawToken, String newRawPassword) {
        Boolean updated = transactionTemplate.execute(status -> {
            Optional<AccountToken> tokenOpt = accountTokenService
                    .findActiveToken(rawToken, AccountTokenType.PASSWORD_RESET);
            if (tokenOpt.isEmpty()) {
                return false;
            }
            UUID accountId = tokenOpt.get().getAccount().getId();
            Account account = accountRepository.findByIdForUpdate(accountId).orElse(null);
            if (account == null || !account.isEmailVerified()) {
                return false;
            }
            if (accountTokenService
                    .findActiveToken(rawToken, AccountTokenType.PASSWORD_RESET)
                    .isEmpty()) {
                return false;
            }
            account.updatePasswordHash(passwordEncoder.encode(newRawPassword), clock.instant());
            accountTokenService.consumeAllActive(account.getId(), AccountTokenType.PASSWORD_RESET);
            return true;
        });
        return Boolean.TRUE.equals(updated);
    }

    @Transactional(readOnly = true)
    public Account getById(UUID accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new NotFoundException("Conta não encontrada."));
    }

    @Transactional
    public Account updateName(UUID accountId, String newName) {
        Account account = accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new NotFoundException("Conta não encontrada."));
        account.updateName(newName.trim(), clock.instant());
        return account;
    }

    @Transactional
    public Account changePassword(UUID accountId, String currentPassword, String newRawPassword) {
        Account account = accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new NotFoundException("Conta não encontrada."));
        if (!passwordEncoder.matches(currentPassword, account.getPasswordHash())) {
            throw new RuleViolationException("A senha atual está incorreta.");
        }
        account.updatePasswordHash(passwordEncoder.encode(newRawPassword), clock.instant());
        accountTokenService.consumeAllActive(account.getId(), AccountTokenType.PASSWORD_RESET);
        return account;
    }

    @Transactional
    public void deleteAccount(UUID accountId, String currentPassword) {
        Account account = accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new NotFoundException("Conta não encontrada."));
        if (!passwordEncoder.matches(currentPassword, account.getPasswordHash())) {
            throw new RuleViolationException("A senha atual está incorreta.");
        }
        accountRepository.deleteByIdBulk(account.getId());
    }

    public static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private void issueAndSendAuthEmail(
            String email, AccountTokenType type, boolean requireVerified) {
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail.isEmpty()) {
            return;
        }

        PendingAuthEmail pending = transactionTemplate.execute(status -> {
            Optional<Account> found = accountRepository.findByEmail(normalizedEmail);
            if (found.isEmpty()) {
                return null;
            }
            Account account = accountRepository.findByIdForUpdate(found.get().getId()).orElse(null);
            if (account == null || account.isEmailVerified() != requireVerified) {
                return null;
            }
            return accountTokenService
                    .issueTokenIfAllowed(account.getId(), type)
                    .map(token -> new PendingAuthEmail(
                            account.getName(), account.getEmail(), token))
                    .orElse(null);
        });

        if (pending == null) {
            return;
        }
        if (type == AccountTokenType.EMAIL_VERIFY) {
            authEmailMailer.sendEmailVerification(
                    pending.accountName(), pending.email(), pending.rawToken());
        } else {
            authEmailMailer.sendPasswordReset(
                    pending.accountName(), pending.email(), pending.rawToken());
        }
    }

    private record PendingAuthEmail(String accountName, String email, String rawToken) {
    }
}
