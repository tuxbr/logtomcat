package br.isgh.logtomcat.profile;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Perfis de usuario (so ADMIN, ver SecurityConfig). */
@RestController
@RequestMapping("/api/profiles")
public class ProfileController {
    public record ProfileRequest(@NotBlank @Size(max = 100) String name, @Size(max = 500) String description) {}

    public record ProfileView(Long id, String name, String description, boolean system, long userCount,
                              boolean active) {}

    public record ActiveRequest(@NotNull Boolean active) {}

    private final ProfileService service;

    public ProfileController(ProfileService service) {
        this.service = service;
    }

    @GetMapping
    public List<ProfileView> list() {
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProfileView create(@Valid @RequestBody ProfileRequest req, Principal principal) {
        return service.create(req, principal.getName());
    }

    @PutMapping("/{id}")
    public ProfileView update(@PathVariable Long id, @Valid @RequestBody ProfileRequest req, Principal principal) {
        return service.update(id, req, principal.getName());
    }

    @PutMapping("/{id}/active")
    public ProfileView setActive(@PathVariable Long id, @Valid @RequestBody ActiveRequest req, Principal principal) {
        return service.setActive(id, req.active(), principal.getName());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id, Principal principal) {
        service.delete(id, principal.getName());
    }

    @ExceptionHandler(ProfileException.class)
    ResponseEntity<Map<String, String>> error(ProfileException e) {
        return ResponseEntity.status(e.status()).body(Map.of("error", e.code()));
    }
}
