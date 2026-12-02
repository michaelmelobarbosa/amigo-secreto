package br.com.michael.amigosecreto.event;

import java.math.BigDecimal;
import java.time.LocalDate;

public record CreateManagedEventCommand(
        String name,
        LocalDate eventDate,
        BigDecimal suggestedValue,
        boolean organizerParticipates,
        String organizerName) {
}
