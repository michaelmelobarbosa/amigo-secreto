package br.com.michael.amigosecreto.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.web.util.UriUtils;

/**
 * Handler CSRF alinhado às regras de {@code docs/SECURITY.md}:
 *
 * <ul>
 *   <li>rejeita tokens {@code _csrf} enviados na query string;</li>
 *   <li>evita criar sessão em requisições {@code HEAD} sem sessão existente,
 *       mesmo quando o template referencia {@code _csrf}.</li>
 * </ul>
 */
public class NoQueryStringCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private static final String HEADER_NAME = "X-CSRF-TOKEN";
    private static final String PARAMETER_NAME = "_csrf";

    private final XorCsrfTokenRequestAttributeHandler delegate =
            new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            Supplier<CsrfToken> deferredCsrfToken) {
        if ("HEAD".equalsIgnoreCase(request.getMethod()) && request.getSession(false) == null) {
            CsrfToken placeholder = new DefaultCsrfToken(HEADER_NAME, PARAMETER_NAME, "deferred");
            request.setAttribute(CsrfToken.class.getName(), placeholder);
            request.setAttribute(PARAMETER_NAME, placeholder);
            return;
        }
        delegate.handle(request, response, deferredCsrfToken);
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        if (hasParameterInQueryString(request.getQueryString(), csrfToken.getParameterName())) {
            return null;
        }
        return delegate.resolveCsrfTokenValue(request, csrfToken);
    }

    private static boolean hasParameterInQueryString(String queryString, String parameterName) {
        if (queryString == null || queryString.isEmpty()) {
            return false;
        }
        int start = 0;
        int length = queryString.length();
        while (start <= length) {
            int amp = queryString.indexOf('&', start);
            String pair = amp < 0 ? queryString.substring(start) : queryString.substring(start, amp);
            int eq = pair.indexOf('=');
            String rawName = eq < 0 ? pair : pair.substring(0, eq);
            String name = decodeParameterName(rawName);
            if (parameterName.equals(name)) {
                return true;
            }
            if (amp < 0) {
                break;
            }
            start = amp + 1;
        }
        return false;
    }

    private static String decodeParameterName(String rawName) {
        if (rawName.indexOf('%') < 0) {
            return rawName;
        }
        try {
            return UriUtils.decode(rawName, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            return rawName;
        }
    }
}
