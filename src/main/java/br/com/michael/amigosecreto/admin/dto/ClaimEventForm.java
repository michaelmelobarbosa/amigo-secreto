package br.com.michael.amigosecreto.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ClaimEventForm(
        @NotBlank(message = "Informe o link ou o token do painel do evento.")
        @Size(max = 500, message = "Valor muito longo.")
        String tokenOrUrl) {
}
