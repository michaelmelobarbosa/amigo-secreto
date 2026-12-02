package br.com.michael.amigosecreto.account;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByEmail(String email);

    boolean existsByEmail(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Remove a conta em bulk para que o banco execute o {@code ON DELETE CASCADE}
     * em tokens, eventos e seus dependentes sem carregar o grafo em memória.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Account a where a.id = :id")
    int deleteByIdBulk(@Param("id") UUID id);

    /**
     * Remove contas que não confirmaram o e-mail dentro da janela de retenção.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Account a where a.emailVerifiedAt is null and a.createdAt < :cutoff")
    int deleteUnverifiedCreatedBefore(@Param("cutoff") Instant cutoff);
}
