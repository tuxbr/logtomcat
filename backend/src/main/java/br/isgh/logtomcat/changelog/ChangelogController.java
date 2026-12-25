package br.isgh.logtomcat.changelog;

import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Novidades do painel e ate qual delas cada usuario pediu para nao ver de novo. */
@RestController
@RequestMapping("/api/changelog")
public class ChangelogController {
    private static final int MAX_PENDING = 5;

    public record ReleaseView(int id, String version, LocalDate date, boolean pending,
                              List<Release.Item> items) {}
    public record DismissRequest(@NotNull Integer id) {}

    private final ChangelogCatalog catalog;
    private final ChangelogDates dates;
    private final UserRepository users;

    public ChangelogController(ChangelogCatalog catalog, ChangelogDates dates, UserRepository users) {
        this.catalog = catalog;
        this.dates = dates;
        this.users = users;
    }

    @GetMapping
    public List<ReleaseView> list(Authentication auth) {
        int dismissed = users.findByUsername(auth.getName()).map(AppUser::getChangelogDismissedId).orElse(0);
        Set<Integer> pending = catalog.published().stream().map(Release::id).filter(id -> id > dismissed)
                .limit(MAX_PENDING).collect(Collectors.toSet());
        return catalog.published().stream()
                .map(r -> new ReleaseView(r.id(), r.version(), dates.of(r), pending.contains(r.id()), r.items()))
                .toList();
    }

    @PutMapping("/dismissed")
    public ResponseEntity<?> dismiss(@Valid @RequestBody DismissRequest body, Authentication auth) {
        if (catalog.published().stream().noneMatch(r -> r.id() == body.id())) {
            return ResponseEntity.badRequest().body(Map.of("error", "UNKNOWN_RELEASE"));
        }
        users.dismissChangelog(auth.getName(), body.id());
        return ResponseEntity.noContent().build();
    }
}
