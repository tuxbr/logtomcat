package br.isgh.logtomcat.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserAccessChangedEvent;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.user.UserRepository;
import java.util.List;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
    public record UserInfo(String username, String role, List<String> profiles, boolean mustChangePassword,
                           boolean tutorialSeen) {}
    public record ChangePasswordRequest(@NotNull String currentPassword,
                                        @NotNull @Size(min = 8, max = 72) String newPassword) {}

    private final UserRepository users;
    private final AuthenticationManager authManager;
    private final SecurityContextRepository repository;
    private final CsrfTokenRepository csrfRepository;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final SecurityContextHolderStrategy holder = SecurityContextHolder.getContextHolderStrategy();

    public AuthController(AuthenticationManager authManager, SecurityContextRepository repository,
                          CsrfTokenRepository csrfRepository, UserRepository users, PasswordEncoder encoder,
                          ApplicationEventPublisher events) {
        this.users = users;
        this.encoder = encoder;
        this.events = events;
        this.csrfRepository = csrfRepository;
        this.authManager = authManager;
        this.repository = repository;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest body,
                                   HttpServletRequest request, HttpServletResponse response) {
        Authentication auth;
        try {
            auth = authManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(body.username(), body.password()));
        } catch (AuthenticationException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "INVALID_CREDENTIALS"));
        }
        SecurityContext context = holder.createEmptyContext();
        context.setAuthentication(auth);
        holder.setContext(context);
        request.getSession(true);
        request.changeSessionId();
        repository.saveContext(context, request, response);
        csrfRepository.saveToken(csrfRepository.generateToken(request), request, response);
        return ResponseEntity.ok(toInfo(auth));
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(Authentication auth) {
        if (auth == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "UNAUTHENTICATED"));
        }
        return ResponseEntity.ok(toInfo(auth));
    }

    /** Troca da propria senha: obrigatoria (usuario marcado) ou voluntaria. Limpa a marca e mantem a sessao. */
    @PostMapping("/password")
    public ResponseEntity<?> changePassword(@Valid @RequestBody ChangePasswordRequest body, Authentication auth) {
        if (auth == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "UNAUTHENTICATED"));
        }
        AppUser u = users.findByUsername(auth.getName()).orElse(null);
        if (u == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "UNAUTHENTICATED"));
        }
        if (!encoder.matches(body.currentPassword(), u.getPasswordHash())) {
            return ResponseEntity.badRequest().body(Map.of("error", "INVALID_CURRENT_PASSWORD"));
        }
        if (encoder.matches(body.newPassword(), u.getPasswordHash())) {
            return ResponseEntity.badRequest().body(Map.of("error", "SAME_PASSWORD"));
        }
        if (users.updatePassword(u.getId(), encoder.encode(body.newPassword()), false, u.getPasswordHash()) == 0) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "PASSWORD_CHANGED"));
        }
        events.publishEvent(new UserAccessChangedEvent(u.getUsername()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        return ResponseEntity.noContent().build();
    }

    private UserInfo toInfo(Authentication auth) {
        String role = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(a -> a.startsWith("ROLE_")).map(a -> a.substring(5)).findFirst().orElse("");
        AppUser u = users.findWithProfilesByUsername(auth.getName()).orElse(null);
        List<String> profiles = u == null ? List.of()
                : u.getProfiles().stream().map(Profile::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
        return new UserInfo(auth.getName(), role, profiles, u != null && u.isMustChangePassword(),
                u != null && u.isTutorialSeen());
    }
}
