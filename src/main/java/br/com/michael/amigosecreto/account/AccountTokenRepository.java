package br.com.michael.amigosecreto.account;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountTokenRepository extends JpaRepository<AccountToken, UUID> {

    Optional<AccountToken> findByTokenHashAndType(String tokenHash, AccountTokenType type);

    Optional<AccountToken> findFirstByAccount_IdAndTypeOrderByCreatedAtDesc(
            UUID accountId, AccountTokenType type);

    @Query("""
            select count(t) from AccountToken t
            where t.account.id = :accountId
              and t.type = :type
              and t.createdAt >= :since
            """)
    long countByAccountIdAndTypeSince(
            @Param("accountId") UUID accountId,
            @Param("type") AccountTokenType type,
            @Param("since") Instant since);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update AccountToken t
            set t.usedAt = :now
            where t.account.id = :accountId
              and t.type = :type
              and t.usedAt is null
            """)
    int invalidateActiveByAccountIdAndType(
            @Param("accountId") UUID accountId,
            @Param("type") AccountTokenType type,
            @Param("now") Instant now);
}
