package br.isgh.logtomcat.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Ajudantes de teste: CSRF manual (cookie + header) e login. */
public final class Http {
    private Http() {}

    public static MockHttpServletRequestBuilder csrf(MockHttpServletRequestBuilder b) {
        return b.cookie(new Cookie("XSRF-TOKEN", "tok")).header("X-XSRF-TOKEN", "tok");
    }

    public static MockHttpSession login(MockMvc mvc, String user, String pass) throws Exception {
        return (MockHttpSession) mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getRequest().getSession(false);
    }
}
