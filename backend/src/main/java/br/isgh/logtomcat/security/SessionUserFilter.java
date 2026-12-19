package br.isgh.logtomcat.security;

import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Revalida a cada requisicao o usuario da sessao: inativado, removido ou com perfil Administrador alterado perde o acesso na hora. */
public class SessionUserFilter extends OncePerRequestFilter {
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
                    && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_" + (u.isAdmin() ? "ADMIN" : "LEITOR")));
            if (!ok) {
                var session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
