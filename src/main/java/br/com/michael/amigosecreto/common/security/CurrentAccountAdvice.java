package br.com.michael.amigosecreto.common.security;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Expõe {@code currentAccount} para os templates (barra de navegação e home)
 * sem criar sessão para visitantes anônimos.
 */
@ControllerAdvice
public class CurrentAccountAdvice {

    @ModelAttribute("currentAccount")
    public AccountPrincipal currentAccount(Authentication authentication) {
        if (authentication != null
                && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AccountPrincipal principal) {
            return principal;
        }
        return null;
    }
}
