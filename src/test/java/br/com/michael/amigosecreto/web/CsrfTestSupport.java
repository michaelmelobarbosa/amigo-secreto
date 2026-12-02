package br.com.michael.amigosecreto.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

final class CsrfTestSupport {

    private static final String CACHED_TOKEN_ATTR = CsrfTestSupport.class.getName() + ".csrfToken";

    private CsrfTestSupport() {
    }

    static MockHttpSession sessionWithCsrfToken(MockMvc mockMvc) throws Exception {
        MockHttpSession session = new MockHttpSession();
        MvcResult result = mockMvc.perform(get("/events/new").session(session))
                .andExpect(status().isOk())
                .andReturn();
        CsrfToken csrfToken = (CsrfToken) result.getRequest().getAttribute(CsrfToken.class.getName());
        assertThat(csrfToken).isNotNull();
        String token = csrfToken.getToken();
        assertThat(token).isNotBlank();
        session.setAttribute(CACHED_TOKEN_ATTR, token);
        return session;
    }

    static String csrfToken(MockHttpSession session) {
        return (String) session.getAttribute(CACHED_TOKEN_ATTR);
    }
}
