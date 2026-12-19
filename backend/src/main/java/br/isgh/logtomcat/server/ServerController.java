package br.isgh.logtomcat.server;

import br.isgh.logtomcat.agent.AgentClient;
import br.isgh.logtomcat.agent.AgentUnavailableException;
import br.isgh.logtomcat.agent.TokenDecryptException;
import br.isgh.logtomcat.group.ServerAccessService;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.group.UserAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.security.Principal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/servers")
public class ServerController {
    public record ServerView(Long id, String name, String baseUrl, String tomcatVersion, String status,
                             List<String> actions) {}
    public record CreateRequest(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 500) String baseUrl,
                                @Size(max = 20) String tomcatVersion, @NotBlank String token) {}
    public record UpdateRequest(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 500) String baseUrl,
                                @Size(max = 20) String tomcatVersion, String token) {}

    private final ServerRepository servers;
    private final TokenCipher cipher;
    private final ServerStatusService statusService;
    private final AgentClient agent;
    private final ServerAccessService access;
    private final tools.jackson.databind.ObjectMapper mapper;
    private final ApplicationEventPublisher events;

    public ServerController(ServerRepository servers, TokenCipher cipher, ServerStatusService statusService,
                            AgentClient agent, ServerAccessService access, tools.jackson.databind.ObjectMapper mapper,
                            ApplicationEventPublisher events) {
        this.events = events;
        this.access = access;
        this.mapper = mapper;
        this.servers = servers;
        this.cipher = cipher;
        this.statusService = statusService;
        this.agent = agent;
    }

    @GetMapping
    public List<ServerView> list(Principal user) {
        UserAccess userAccess = access.forUser(user.getName());
        List<Server> visible = servers.findAll().stream().filter(s -> userAccess.canSee(s.getId())).toList();
        Map<Long, String> statuses = statusService.statuses(visible);
        return visible.stream().map(s -> view(s, statuses.get(s.getId()), userAccess.on(s.getId()))).toList();
    }

    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody CreateRequest body) {
        String url = normalizeUrl(body.baseUrl());
        if (url == null) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_URL");
        }
        String name = body.name().trim();
        if (servers.existsByName(name)) {
            return error(HttpStatus.CONFLICT, "NAME_TAKEN");
        }
        Server s = new Server(name, url, blankToNull(body.tomcatVersion()), cipher.encrypt(body.token()));
        try {
            s = servers.saveAndFlush(s);
        } catch (DataIntegrityViolationException e) {
            return error(HttpStatus.CONFLICT, "NAME_TAKEN");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(view(s, statusService.status(s), ServerAction.ALL));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @Valid @RequestBody UpdateRequest body) {
        Server s = servers.findById(id).orElse(null);
        if (s == null) {
            return ResponseEntity.notFound().build();
        }
        String url = normalizeUrl(body.baseUrl());
        if (url == null) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_URL");
        }
        String name = body.name().trim();
        if (servers.existsByNameAndIdNot(name, id)) {
            return error(HttpStatus.CONFLICT, "NAME_TAKEN");
        }
        s.setName(name);
        s.setBaseUrl(url);
        s.setTomcatVersion(blankToNull(body.tomcatVersion()));
        if (body.token() != null && !body.token().isBlank()) {
            s.setTokenEnc(cipher.encrypt(body.token()));
        }
        try {
            s = servers.saveAndFlush(s);
        } catch (DataIntegrityViolationException e) {
            return error(HttpStatus.CONFLICT, "NAME_TAKEN");
        }
        statusService.evict(id);
        return ResponseEntity.ok(view(s, statusService.status(s), ServerAction.ALL));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable Long id) {
        if (!servers.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        servers.deleteById(id);
        statusService.evict(id);
        events.publishEvent(new ServerDeletedEvent(id));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/test")
    public ResponseEntity<?> test(@PathVariable Long id) {
        Server s = servers.findById(id).orElse(null);
        if (s == null) {
            return ResponseEntity.notFound().build();
        }
        statusService.evict(id);
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            var r = agent.fetchInfo(s);
            if (r.status() == 200) {
                out.put("ok", true);
                out.put("info", r.body());
            } else if (r.status() == 401) {
                out.put("ok", false);
                out.put("error", "Token recusado pelo agente");
            } else {
                out.put("ok", false);
                out.put("error", "Resposta inesperada: " + r.status());
            }
        } catch (TokenDecryptException e) {
            out.put("ok", false);
            out.put("error", "Token não pôde ser decifrado (chave alterada?)");
        } catch (AgentUnavailableException e) {
            out.put("ok", false);
            out.put("error", "Agente inacessível");
        }
        return ResponseEntity.ok(out);
    }

    private static ServerView view(Server s, String status, Collection<ServerAction> allowed) {
        List<String> actions = java.util.Arrays.stream(ServerAction.values())
                .filter(allowed::contains).map(Enum::name).toList();
        return new ServerView(s.getId(), s.getName(), s.getBaseUrl(), s.getTomcatVersion(), status, actions);
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }

    /** Devolve a URL absoluta http(s) sem "/" final, ou null se invalida. */
    static String normalizeUrl(String raw) {
        try {
            URI u = new URI(raw.trim());
            if (!u.isAbsolute() || u.getHost() == null
                    || !("http".equalsIgnoreCase(u.getScheme()) || "https".equalsIgnoreCase(u.getScheme()))
                    || u.getRawQuery() != null || u.getRawFragment() != null || u.getRawUserInfo() != null) {
                return null;
            }
            String s = raw.trim();
            while (s.endsWith("/")) {
                s = s.substring(0, s.length() - 1);
            }
            return s;
        } catch (java.net.URISyntaxException e) {
            return null;
        }
    }

    private static ResponseEntity<?> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).body(Map.of("error", code));
    }
}
