package br.com.michael.amigosecreto.account;

import jakarta.validation.constraints.NotBlank;

public record DeleteAccountForm(
        @NotBlank(message = "Informe sua senha atual para confirmar a exclusão.")
        String currentPassword) {
}
