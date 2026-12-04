package br.com.michael.amigosecreto.common.security;

import org.springframework.security.web.csrf.CsrfToken;

/**
 * Garante que o token CSRF exista <strong>antes</strong> de a view começar a ser escrita.
 *
 * <p>O {@code DeferredCsrfToken} só aloca a sessão quando o token é lido. Em páginas
 * públicas com formulário (sem sessão prévia) essa leitura cai no meio da renderização
 * — e o Tomcat já commitou o buffer padrão (8 KB) naquele ponto. O resultado é
 * {@code IllegalStateException: Cannot create a session after the response has been
 * committed}, que aborta a resposta e entrega a página pela metade.
 *
 * <p>Chamar {@link #materializeBeforeRender(CsrfToken)} na primeira linha do handler
 * mantém a política de "sessão só quando necessário" (nenhuma sessão em {@code GET}
 * sem formulário, {@code 404}, {@code HEAD} e estáticos) e torna a alocação segura.
 * Todo {@code GET} anônimo que renderiza formulário e pode passar de ~8 KB precisa
 * desta chamada.
 */
public final class CsrfTokens {

    private CsrfTokens() {
    }

    public static void materializeBeforeRender(CsrfToken csrfToken) {
        csrfToken.getToken();
    }
}
