package br.com.michael.amigosecreto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateProfileForm(
        @NotBlank(message = "Informe seu nome.")
        @Size(max = 80, message = "O nome deve ter no máximo 80 caracteres.")
        String name) {
}
