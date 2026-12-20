package br.isgh.logtomcat.audit;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/audit")
public class AuditController {
    public record EventView(String at, String username, String serverName, String file, String action) {}
    public record PageView(List<EventView> content, long totalElements, int page, int size) {}

    public record AdminEventView(String at, String actor, String action, String targetType, String targetName,
                                 String details) {}
    public record AdminPageView(List<AdminEventView> content, long totalElements, int page, int size) {}

    private final AuditRepository repo;
    private final AdminAuditRepository adminRepo;

    public AuditController(AuditRepository repo, AdminAuditRepository adminRepo) {
        this.repo = repo;
        this.adminRepo = adminRepo;
    }

    @GetMapping("/admin")
    public AdminPageView listAdmin(@RequestParam(required = false) String actor,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "50") int size) {
        int p = Math.max(page, 0);
        int sz = Math.min(Math.max(size, 1), 200);
        List<Specification<AdminAuditEvent>> filters = new ArrayList<>();
        if (actor != null && !actor.isEmpty()) {
            filters.add((root, q, cb) -> cb.equal(root.get("actor"), actor));
        }
        Page<AdminAuditEvent> result = adminRepo.findAll(Specification.allOf(filters),
                PageRequest.of(p, sz, Sort.by(Sort.Direction.DESC, AdminAuditEvent::getAt, AdminAuditEvent::getId)));
        List<AdminEventView> content = result.getContent().stream()
                .map(e -> new AdminEventView(e.getAt().toInstant(ZoneOffset.UTC).toString(), e.getActor(),
                        e.getAction(), e.getTargetType(), e.getTargetName(), e.getDetails()))
                .toList();
        return new AdminPageView(content, result.getTotalElements(), p, sz);
    }

    @GetMapping
    public PageView list(@RequestParam(required = false) String username,
                         @RequestParam(required = false) Long serverId,
                         @RequestParam(defaultValue = "0") int page,
                         @RequestParam(defaultValue = "50") int size) {
        int p = Math.max(page, 0);
        int sz = Math.min(Math.max(size, 1), 200);
        List<Specification<AuditEvent>> filters = new ArrayList<>();
        if (username != null && !username.isEmpty()) {
            filters.add((root, q, cb) -> cb.equal(root.get("username"), username));
        }
        if (serverId != null) {
            filters.add((root, q, cb) -> cb.equal(root.get("serverId"), serverId));
        }
        Specification<AuditEvent> spec = Specification.allOf(filters);
        Page<AuditEvent> result = repo.findAll(spec,
                PageRequest.of(p, sz, Sort.by(Sort.Direction.DESC, AuditEvent::getAt, AuditEvent::getId)));
        List<EventView> content = result.getContent().stream()
                .map(e -> new EventView(e.getAt().toInstant(ZoneOffset.UTC).toString(), e.getUsername(),
                        e.getServerName(), e.getFile(), e.getAction()))
                .toList();
        return new PageView(content, result.getTotalElements(), p, sz);
    }
}
