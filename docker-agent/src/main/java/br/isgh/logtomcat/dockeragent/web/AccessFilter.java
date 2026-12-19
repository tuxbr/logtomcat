package br.isgh.logtomcat.dockeragent.web;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Em /api/*: sem token configurado 503; IP fora da lista 403; token Bearer errado 401. */
@Component
public class AccessFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";

    private final AgentProperties props;

    public AccessFilter(AgentProperties props) {
        this.props = props;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !(path.equals("/api") || path.startsWith("/api/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (props.authToken().isEmpty()) {
            ApiErrors.write(response, 503, "NOT_CONFIGURED");
            return;
        }
        if (!ipAllowed(request.getRemoteAddr())) {
            ApiErrors.write(response, 403, "FORBIDDEN");
            return;
        }
        String header = request.getHeader("Authorization");
        byte[] expected = props.authToken().getBytes(StandardCharsets.UTF_8);
        if (header == null || !header.startsWith(BEARER)
                || !MessageDigest.isEqual(expected, header.substring(BEARER.length()).getBytes(StandardCharsets.UTF_8))) {
            ApiErrors.write(response, 401, "UNAUTHORIZED");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean ipAllowed(String remote) {
        if (props.allowedIps().isEmpty()) {
            return true;
        }
        if (remote == null) {
            return false;
        }
        byte[] addr;
        try {
            addr = InetAddress.getByName(remote).getAddress();
        } catch (UnknownHostException e) {
            return false;
        }
        for (String rule : props.allowedIps()) {
            if (matches(rule, addr)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(String rule, byte[] addr) {
        try {
            int slash = rule.indexOf('/');
            byte[] net = InetAddress.getByName(slash < 0 ? rule : rule.substring(0, slash)).getAddress();
            if (net.length != addr.length) {
                return false;
            }
            int bits = slash < 0 ? net.length * 8 : Integer.parseInt(rule.substring(slash + 1).trim());
            if (bits < 0 || bits > net.length * 8) {
                return false;
            }
            for (int i = 0; i < bits; i++) {
                int mask = 0x80 >> (i % 8);
                if ((net[i / 8] & mask) != (addr[i / 8] & mask)) {
                    return false;
                }
            }
            return true;
        } catch (UnknownHostException | NumberFormatException e) {
            return false;
        }
    }
}
