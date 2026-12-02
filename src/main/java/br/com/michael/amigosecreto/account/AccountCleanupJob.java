package br.com.michael.amigosecreto.account;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Remove contas cujo e-mail não foi confirmado dentro de 7 dias após o cadastro.
 */
@Component
public class AccountCleanupJob {

    static final Duration UNVERIFIED_RETENTION = Duration.ofDays(7);

    private static final Logger log = LoggerFactory.getLogger(AccountCleanupJob.class);

    private final AccountRepository accountRepository;
    private final Clock clock;
    private final boolean enabled;

    @Autowired
    public AccountCleanupJob(
            AccountRepository accountRepository,
            @Value("${app.account.cleanup-enabled:true}") boolean enabled) {
        this(accountRepository, Clock.systemUTC(), enabled);
    }

    AccountCleanupJob(AccountRepository accountRepository, Clock clock, boolean enabled) {
        this.accountRepository = accountRepository;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${app.account.cleanup-cron:0 15 3 * * *}", zone = "UTC")
    @Transactional
    public int purgeExpiredUnverifiedAccounts() {
        if (!enabled) {
            return 0;
        }
        Instant cutoff = clock.instant().minus(UNVERIFIED_RETENTION);
        int removed = accountRepository.deleteUnverifiedCreatedBefore(cutoff);
        if (removed > 0) {
            log.info("Contas não confirmadas expiradas removidas: {}", removed);
        }
        return removed;
    }
}
