package br.isgh.logtomcat.agent.web;

import br.isgh.logtomcat.agent.AgentConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/** Exige {@code Authorization: Bearer <auth.token>}; sem token configurado responde 503 a tudo. */
public class AuthFilter implements Filter {

    private static final String BEARER = "Bearer ";

    private byte[] token;

    @Override
    public void init(FilterConfig filterConfig) {
        AgentConfig config = (AgentConfig) filterConfig.getServletContext().getAttribute(AgentContextListener.CONFIG);
        String t = config == null || config.authToken() == null ? "" : config.authToken().trim();
        token = t.isEmpty() ? null : t.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletResponse resp = (HttpServletResponse) response;
        if (token == null) {
            Json.error(resp, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "NOT_CONFIGURED");
            return;
        }
        String header = ((HttpServletRequest) request).getHeader("Authorization");
        if (header == null || !header.startsWith(BEARER)
                || !MessageDigest.isEqual(token, header.substring(BEARER.length()).getBytes(StandardCharsets.UTF_8))) {
            Json.error(resp, HttpServletResponse.SC_UNAUTHORIZED, "UNAUTHORIZED");
            return;
        }
        chain.doFilter(request, response);
    }

    @Override
    public void destroy() {
    }
}
