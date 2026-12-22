package br.isgh.logtomcat.user;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/users")
public class UserController {
    public record Ref(Long id, String name) {}
    public record UserView(Long id, String username, String fullName, List<Ref> profiles, boolean admin, boolean active,
                           boolean initialAdmin, boolean mustChangePassword) {}
    public record CreateRequest(@NotBlank @Size(max = 100) String username, @NotBlank @Size(max = 150) String fullName,
                                @NotNull @Size(min = 8, max = 72) String password,
                                @NotNull Set<@NotNull Long> profileIds, Boolean mustChangePassword) {}
    /** Campos nulos ficam como estao. */
    public record UpdateRequest(Set<@NotNull Long> profileIds, Boolean active,
                                @Size(min = 1, max = 150) @jakarta.validation.constraints.Pattern(regexp = ".*\\S.*") String fullName) {}
    public record PasswordRequest(@NotNull @Size(min = 8, max = 72) String password, Boolean mustChangePassword) {}

    private final UserService service;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;

    public UserController(UserService service, UserRepository users, PasswordEncoder encoder,
                          ApplicationEventPublisher events) {
        this.service = service;
        this.users = users;
        this.encoder = encoder;
        this.events = events;
    }

    @GetMapping
    public List<UserView> list() {
        return service.list();
    }

    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody CreateRequest body, Authentication auth) {
        if (body.username().trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "VALIDATION", "fields", List.of("username")));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(body, auth.getName()));
    }

    @PutMapping("/{id}")
    public UserView update(@PathVariable Long id, @Valid @RequestBody UpdateRequest body, Authentication auth) {
        return service.update(id, body, auth.getName());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, Authentication auth) {
        service.delete(id, auth.getName());
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(UserException.class)
    ResponseEntity<Map<String, String>> error(UserException e) {
        return ResponseEntity.status(e.status()).body(Map.of("error", e.code()));
    }

    @PostMapping("/{id}/password")
    public ResponseEntity<?> resetPassword(@PathVariable Long id, @Valid @RequestBody PasswordRequest body) {
        AppUser u = users.findById(id).orElse(null);
        if (u == null) {
            return ResponseEntity.notFound().build();
        }
        users.updatePassword(id, encoder.encode(body.password()), Boolean.TRUE.equals(body.mustChangePassword()), null);
        events.publishEvent(new UserAccessChangedEvent(u.getUsername()));
        return ResponseEntity.noContent().build();
    }
}
