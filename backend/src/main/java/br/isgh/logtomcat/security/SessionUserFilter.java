package br.isgh.logtomcat.security;

import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Revalida a cada requisicao o usuario da sessao: inativado, removido ou com perfil Administrador alterado perde o acesso
 * na hora. Usuario marcado para trocar a senha so alcanca, na API, o proprio usuario, o logout e a troca de senha.
 */
public class SessionUserFilter extends OncePerRequestFilter {
    private static final Set<String> ALLOWED_WHILE_PASSWORD_CHANGE =
            Set.of("/api/auth/me", "/api/auth/logout", "/api/auth/password", "/api/health");

    private final UserRepository users;

    public SessionUserFilter(UserRepository users) {
        this.users = users;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().equals("/api/auth/login");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            AppUser u = users.findWithProfilesByUsername(auth.getName()).orElse(null);
            boolean ok = u != null && u.isActive()
                    && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals(u.authority()));
            if (!ok) {
                var session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            String uri = request.getRequestURI();
            if (u.isMustChangePassword() && uri.startsWith("/api/") && !ALLOWED_WHILE_PASSWORD_CHANGE.contains(uri)) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType("application/json");
                response.getWriter().write("{\"error\":\"PASSWORD_CHANGE_REQUIRED\"}");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
