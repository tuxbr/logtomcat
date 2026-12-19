package br.isgh.logtomcat.user;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/users")
public class UserController {
    public record UserView(Long id, String username, String role, boolean active) {}
    public record CreateRequest(@NotBlank @Size(max = 100) String username,
                                @NotNull @Size(min = 8, max = 72) String password, @NotNull Role role) {}
    public record UpdateRequest(Role role, Boolean active) {}
    public record PasswordRequest(@NotNull @Size(min = 8, max = 72) String password) {}

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;

    public UserController(UserRepository users, PasswordEncoder encoder, ApplicationEventPublisher events) {
        this.users = users;
        this.encoder = encoder;
        this.events = events;
    }

    @GetMapping
    public List<UserView> list() {
        return users.findAll().stream().map(UserController::view).toList();
    }

    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody CreateRequest body) {
        String username = body.username().trim();
        if (username.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "VALIDATION", "fields", List.of("username")));
        }
        if (users.findByUsername(username).isPresent()) {
            return taken();
        }
        try {
            AppUser u = users.saveAndFlush(new AppUser(username, encoder.encode(body.password()), body.role()));
            return ResponseEntity.status(HttpStatus.CREATED).body(view(u));
        } catch (DataIntegrityViolationException e) {
            return taken();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody UpdateRequest body, Authentication auth) {
        AppUser u = users.findById(id).orElse(null);
        if (u == null) {
            return ResponseEntity.notFound().build();
        }
        if (u.getUsername().equals(auth.getName())
                && (Boolean.FALSE.equals(body.active()) || (body.role() != null && body.role() != Role.ADMIN))) {
            return ResponseEntity.badRequest().body(Map.of("error", "CANNOT_CHANGE_SELF"));
        }
        boolean revoke = (body.role() != null && body.role() != u.getRole())
                || (Boolean.FALSE.equals(body.active()) && u.isActive());
        if (body.role() != null) {
            u.setRole(body.role());
        }
        if (body.active() != null) {
            u.setActive(body.active());
        }
        AppUser saved = users.save(u);
        if (revoke) {
            events.publishEvent(new UserAccessChangedEvent(saved.getUsername()));
        }
        return ResponseEntity.ok(view(saved));
    }

    @PostMapping("/{id}/password")
    public ResponseEntity<?> resetPassword(@PathVariable Long id, @Valid @RequestBody PasswordRequest body) {
        AppUser u = users.findById(id).orElse(null);
        if (u == null) {
            return ResponseEntity.notFound().build();
        }
        u.setPasswordHash(encoder.encode(body.password()));
        users.save(u);
        events.publishEvent(new UserAccessChangedEvent(u.getUsername()));
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<?> taken() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "USERNAME_TAKEN"));
    }

    private static UserView view(AppUser u) {
        return new UserView(u.getId(), u.getUsername(), u.getRole().name(), u.isActive());
    }
}
