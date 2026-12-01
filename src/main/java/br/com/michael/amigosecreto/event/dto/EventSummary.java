package br.com.michael.amigosecreto.event.dto;

import br.com.michael.amigosecreto.event.EventStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Resumo de evento para o dashboard do organizador ({@code /app}). Projeção
 * fechada sem relações lazy nem {@code Assignment}.
 */
public record EventSummary(
        UUID id,
        String name,
        LocalDate eventDate,
        BigDecimal suggestedValue,
        EventStatus status,
        boolean registrationOpen,
        int drawCount,
        Instant createdAt,
        Instant archivedAt,
        long participantCount,
        long viewedCount) {

    public boolean isArchived() {
        return archivedAt != null;
    }
}
