package br.isgh.logtomcat.group;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

/** Grupos de acesso (so ADMIN, ver SecurityConfig). */
@RestController
@RequestMapping("/api/groups")
public class GroupController {
    public record GroupRequest(@NotBlank @Size(max = 100) String name, @Size(max = 500) String description,
                               @NotNull Set<@NotNull ServerAction> actions,
                               @NotNull Set<@NotNull Long> serverIds,
                               Map<@NotNull Long, @NotNull Set<@NotBlank @Size(max = 100) String>> serverFiles,
                               @NotNull Set<@NotNull Long> userIds, @NotNull Set<@NotNull Long> profileIds) {}

    public record ActiveRequest(@NotNull Boolean active) {}

    public record Ref(Long id, String name) {}

    public record GroupView(Long id, String name, String description, List<String> actions, List<Ref> servers,
                            Map<Long, List<String>> serverFiles, List<Ref> users, List<Ref> profiles, boolean active) {}

    private final GroupService service;

    public GroupController(GroupService service) {
        this.service = service;
    }

    @GetMapping
    public List<GroupView> list() {
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public GroupView create(@Valid @RequestBody GroupRequest req, Principal principal) {
        return service.create(req, principal.getName());
    }

    @PutMapping("/{id}")
    public GroupView update(@PathVariable Long id, @Valid @RequestBody GroupRequest req, Principal principal) {
        return service.update(id, req, principal.getName());
    }

    @PutMapping("/{id}/active")
    public GroupView setActive(@PathVariable Long id, @Valid @RequestBody ActiveRequest req, Principal principal) {
        return service.setActive(id, req.active(), principal.getName());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id, Principal principal) {
        service.delete(id, principal.getName());
    }

    @ExceptionHandler(GroupException.class)
    ResponseEntity<Map<String, String>> error(GroupException e) {
        return ResponseEntity.status(e.status()).body(Map.of("error", e.code()));
    }
}
