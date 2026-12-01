package br.com.michael.amigosecreto.event;

import br.com.michael.amigosecreto.event.dto.EventSummary;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRepository extends JpaRepository<Event, UUID> {

    Optional<Event> findByAdminToken(String adminToken);

    Optional<Event> findByInviteCode(String inviteCode);

    Optional<Event> findByIdAndOwner_Id(UUID id, UUID ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.adminToken = :adminToken")
    Optional<Event> findByAdminTokenForUpdate(@Param("adminToken") String adminToken);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id")
    Optional<Event> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id and e.owner.id = :ownerId")
    Optional<Event> findByIdAndOwnerIdForUpdate(
            @Param("id") UUID id, @Param("ownerId") UUID ownerId);

    long countByOwner_IdAndArchivedAtIsNull(UUID ownerId);

    @Query("""
            select new br.com.michael.amigosecreto.event.dto.EventSummary(
                e.id,
                e.name,
                e.eventDate,
                e.suggestedValue,
                e.status,
                e.registrationOpen,
                e.drawCount,
                e.createdAt,
                e.archivedAt,
                count(p.id),
                count(p.firstViewedAt)
            )
            from Event e
            left join e.participants p
            where e.owner.id = :ownerId
            group by e.id, e.name, e.eventDate, e.suggestedValue, e.status,
                     e.registrationOpen, e.drawCount, e.createdAt, e.archivedAt
            order by e.createdAt desc, e.id desc
            """)
    List<EventSummary> findSummariesByOwnerId(@Param("ownerId") UUID ownerId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Event e where e.id = :id")
    int deleteByIdBulk(@Param("id") UUID id);
}
