package br.com.michael.amigosecreto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordForm(
        @NotBlank(message = "Link inválido ou expirado.")
        String token,

        @NotBlank(message = "Informe a nova senha.")
        @Size(min = 8, max = 128, message = "A senha deve ter entre 8 e 128 caracteres.")
        String password) {
}
