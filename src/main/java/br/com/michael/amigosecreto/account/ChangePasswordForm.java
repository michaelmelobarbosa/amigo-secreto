package br.com.michael.amigosecreto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordForm(
        @NotBlank(message = "Informe sua senha atual.")
        String currentPassword,

        @NotBlank(message = "Informe a nova senha.")
        @Size(min = 8, max = 128, message = "A nova senha deve ter entre 8 e 128 caracteres.")
        String newPassword) {
}
