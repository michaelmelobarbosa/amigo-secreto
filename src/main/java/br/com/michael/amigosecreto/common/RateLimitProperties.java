package br.com.michael.amigosecreto.common;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuração do rate limiting em memória (ver {@code docs/SECURITY.md}).
 *
 * <p>Os limites são generosos de propósito: uma família atrás do mesmo IP
 * precisa criar um evento e várias pessoas entrarem em sequência. Categorias
 * têm contadores separados; sorteio e endpoints de e-mail usam uma janela
 * própria (uma hora) porque o abuso relevante ali é diferente de inscrição.
 */
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        int eventCreatePerWindow,
        int joinPerWindow,
        int drawPerWindow,
        int wishlistPerWindow,
        int emailLinksPerWindow,
        int emailResendPerWindow,
        int adminWritePerWindow,
        int authRegisterPerWindow,
        int authVerifyResendPerWindow,
        int authPasswordResetPerWindow,
        int authLoginPerWindow,
        Duration window,
        Duration drawWindow,
        Duration emailWindow,
        Duration authRegisterWindow,
        Duration authEmailWindow,
        Duration authLoginWindow,
        int maxKeys) {

    public RateLimitProperties {
        eventCreatePerWindow = positive(eventCreatePerWindow, 5);
        joinPerWindow = positive(joinPerWindow, 30);
        drawPerWindow = positive(drawPerWindow, 10);
        wishlistPerWindow = positive(wishlistPerWindow, 30);
        emailLinksPerWindow = positive(emailLinksPerWindow, 10);
        emailResendPerWindow = positive(emailResendPerWindow, 20);
        adminWritePerWindow = positive(adminWritePerWindow, 40);
        authRegisterPerWindow = positive(authRegisterPerWindow, 5);
        authVerifyResendPerWindow = positive(authVerifyResendPerWindow, 5);
        authPasswordResetPerWindow = positive(authPasswordResetPerWindow, 5);
        authLoginPerWindow = positive(authLoginPerWindow, 10);
        window = positive(window, Duration.ofMinutes(10));
        drawWindow = positive(drawWindow, Duration.ofHours(1));
        emailWindow = positive(emailWindow, Duration.ofHours(1));
        authRegisterWindow = positive(authRegisterWindow, Duration.ofHours(1));
        authEmailWindow = positive(authEmailWindow, Duration.ofMinutes(20));
        authLoginWindow = positive(authLoginWindow, Duration.ofMinutes(15));
        maxKeys = positive(maxKeys, 10_000);
    }

    private static int positive(int value, int fallback) {
        return value > 0 ? value : fallback;
    }

    private static Duration positive(Duration value, Duration fallback) {
        return value != null && !value.isZero() && !value.isNegative() ? value : fallback;
    }
}
