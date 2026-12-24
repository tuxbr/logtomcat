package br.isgh.logtomcat.server;

import br.isgh.logtomcat.agent.AgentClient;
import br.isgh.logtomcat.audit.AdminAuditService;
import br.isgh.logtomcat.agent.AgentUnavailableException;
import br.isgh.logtomcat.agent.TokenDecryptException;
import br.isgh.logtomcat.group.GroupException;
import br.isgh.logtomcat.group.ServerAccessService;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.group.UserAccess;
import jakarta.validation.Valid;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.security.Principal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/servers")
public class ServerController {
    /** Grupo de um servidor; {@code partial} = o grupo oculta algum container dele. */
    public record GroupRef(Long id, String name, boolean partial) {}
    /**
     * {@code groups} so vai para o admin; para o leitor fica nulo e some do JSON. {@code status} e ONLINE, OFFLINE
     * ou DISABLED (desativado: o agente nao e consultado).
     */
    public record ServerView(Long id, String name, String baseUrl, String tomcatVersion, ServerType type,
                             ServerCategory category, String status, boolean active,
                             List<String> actions,
                             @JsonInclude(JsonInclude.Include.NON_NULL) List<GroupRef> groups) {}
    public record CreateRequest(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 500) String baseUrl,
                                @Size(max = 20) String tomcatVersion, ServerType type,
                                ServerCategory category,
                                @NotBlank String token,
                                @NotNull Set<@NotNull Long> groupIds) {}
    /** {@code category} nula ou ausente deixa o servidor sem categoria. */
    public record UpdateRequest(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 500) String baseUrl,
                                @Size(max = 20) String tomcatVersion, ServerType type,
                                ServerCategory category,
                                String token,
                                @NotNull Set<@NotNull Long> groupIds) {}
    public record ActiveRequest(@NotNull Boolean active) {}
    /** Dados do formulario para testar sem gravar; {@code id} so ao editar. */
    public record TestRequest(Long id, @NotBlank @Size(max = 500) String baseUrl, String token) {}

    private final ServerRepository servers;
    private final TokenCipher cipher;
    private final ServerStatusService statusService;
    private final AgentClient agent;
    private final ServerAccessService access;
    private final ApplicationEventPublisher events;
    private final ServerAccessAdminService accessAdmin;
    private final TransactionTemplate tx;
    private final AdminAuditService audit;

    public ServerController(ServerRepository servers, TokenCipher cipher, ServerStatusService statusService,
                            AgentClient agent, ServerAccessService access,
                            ApplicationEventPublisher events, ServerAccessAdminService accessAdmin,
                            TransactionTemplate tx, AdminAuditService audit) {
        this.audit = audit;
        this.accessAdmin = accessAdmin;
        this.tx = tx;
        this.events = events;
        this.access = access;
        this.servers = servers;
        this.cipher = cipher;
        this.statusService = statusService;
        this.agent = agent;
    }

    @GetMapping
    public List<ServerView> list(Principal user) {
        UserAccess userAccess = access.forUser(user.getName());
        List<Server> visible = servers.findAll().stream().filter(s -> userAccess.canSee(s.getId())).toList();
        Map<Long, String> statuses = statusService.statuses(visible.stream().filter(Server::isActive).toList());
        Map<Long, List<GroupRef>> details = userAccess.admin()
                ? accessAdmin.groupsOf(visible.stream().map(Server::getId).toList()) : Map.of();
        return visible.stream().map(s -> view(s, s.isActive() ? statuses.get(s.getId()) : DISABLED,
                userAccess.on(s.getId()),
                details.get(s.getId()))).toList();
    }

    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody CreateRequest body, Principal principal) {
        String url = normalizeUrl(body.baseUrl());
        if (url == null) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_URL");
        }
        String name = body.name().trim();
        if (servers.existsByName(name)) {
            return error(HttpStatus.CONFLICT, "NAME_TAKEN");
        }
        Saved saved;
        try {
            saved = tx.execute(st -> {
                ServerType type = typeOf(body.type());
                Server created = new Server(name, url, versionFor(type, body.tomcatVersion()),
                        cipher.encrypt(body.token()));
                created.setType(type);
                created.setCategory(body.category());
                created = servers.saveAndFlush(created);
                accessAdmin.apply(created, body.groupIds(), principal.getName());
                return new Saved(created, accessAdmin.groupsOf(List.of(created.getId())).get(created.getId()));
            });
        } catch (DataIntegrityViolationException e) {
            return error(HttpStatus.CONFLICT, "NAME_TAKEN");
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(view(saved.server(), statusService.status(saved.server()), ServerAction.ALL, saved.groups()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @Valid @RequestBody UpdateRequest body,
                                    Principal principal) {
        if (!servers.existsById(id)) {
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
        Saved saved;
        try {
            saved = tx.execute(st -> {
                Server s = servers.findById(id).orElse(null);
                if (s == null) {
                    return null;
                }
                ServerType newType = typeOf(body.type());
                if (s.getType() == ServerType.DOCKER && newType != ServerType.DOCKER
                        && accessAdmin.hasContainerRestrictions(id)) {
                    throw new GroupException(HttpStatus.CONFLICT, "SERVER_HAS_CONTAINER_RESTRICTIONS");
                }
                s.setName(name);
                s.setBaseUrl(url);
                s.setType(newType);
                s.setCategory(body.category());
                s.setTomcatVersion(versionFor(s.getType(), body.tomcatVersion()));
                if (body.token() != null && !body.token().isBlank()) {
                    s.setTokenEnc(cipher.encrypt(body.token()));
                }
                s = servers.saveAndFlush(s);
                accessAdmin.apply(s, body.groupIds(), principal.getName());
                return new Saved(s, accessAdmin.groupsOf(List.of(id)).get(id));
            });
        } catch (DataIntegrityViolationException e) {
            return error(HttpStatus.CONFLICT, "NAME_TAKEN");
        }
        if (saved == null) {
            return ResponseEntity.notFound().build();
        }
        statusService.evict(id);
        return ResponseEntity.ok(view(saved.server(), statusOf(saved.server()), ServerAction.ALL, saved.groups()));
    }

    /**
     * Desativar tira o servidor dos leitores e fecha as conexoes abertas com ele (depois do commit); reativar so
     * devolve. Repetir o estado atual nao grava nem audita.
     */
    @PutMapping("/{id}/active")
    public ResponseEntity<?> setActive(@PathVariable Long id, @Valid @RequestBody ActiveRequest body,
                                       Principal principal) {
        boolean active = body.active();
        Server saved = tx.execute(st -> {
            Server s = servers.findById(id).orElse(null);
            if (s == null || s.isActive() == active) {
                return s;
            }
            s.setActive(active);
            s = servers.saveAndFlush(s);
            audit.record(principal.getName(),
                    active ? AdminAuditService.SERVER_ACTIVATED : AdminAuditService.SERVER_DEACTIVATED,
                    AdminAuditService.SERVER, s.getName(), null);
            if (!active) {
                events.publishEvent(new ServerDisabledEvent(id));
            }
            return s;
        });
        if (saved == null) {
            return ResponseEntity.notFound().build();
        }
        statusService.evict(id);
        return ResponseEntity.ok(view(saved, statusOf(saved), ServerAction.ALL,
                accessAdmin.groupsOf(List.of(id)).get(id)));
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
        return ResponseEntity.ok(probe(s));
    }

    /**
     * Testa os dados do formulario sem gravar. Token vazio com {@code id} usa o token ja guardado
     * desse servidor.
     */
    @PostMapping("/test")
    public ResponseEntity<?> testDraft(@Valid @RequestBody TestRequest body) {
        String url = normalizeUrl(body.baseUrl());
        if (url == null) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_URL");
        }
        String tokenEnc;
        if (body.token() != null && !body.token().isBlank()) {
            tokenEnc = cipher.encrypt(body.token());
        } else if (body.id() != null) {
            Server saved = servers.findById(body.id()).orElse(null);
            if (saved == null) {
                return ResponseEntity.notFound().build();
            }
            tokenEnc = saved.getTokenEnc();
        } else {
            return error(HttpStatus.BAD_REQUEST, "TOKEN_REQUIRED");
        }
        return ResponseEntity.ok(probe(new Server("teste", url, null, tokenEnc)));
    }

    private Map<String, Object> probe(Server s) {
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
        return out;
    }

    private record Saved(Server server, List<GroupRef> groups) {}

    private static final String DISABLED = "DISABLED";

    private String statusOf(Server s) {
        return s.isActive() ? statusService.status(s) : DISABLED;
    }

    @ExceptionHandler(GroupException.class)
    ResponseEntity<?> onRule(GroupException e) {
        return error(e.status(), e.code());
    }

    private static ServerView view(Server s, String status, Collection<ServerAction> allowed,
                                   List<GroupRef> groups) {
        List<String> actions = java.util.Arrays.stream(ServerAction.values())
                .filter(allowed::contains).map(Enum::name).toList();
        return new ServerView(s.getId(), s.getName(), s.getBaseUrl(), s.getTomcatVersion(), s.getType(),
                s.getCategory(), status, s.isActive(), actions,
                groups);
    }

    /** Tipo ausente no pedido vale TOMCAT. */
    private static ServerType typeOf(ServerType type) {
        return type == null ? ServerType.TOMCAT : type;
    }

    /** Servidor docker nao tem versao de tomcat: grava nulo. */
    private static String versionFor(ServerType type, String version) {
        return type == ServerType.DOCKER ? null : blankToNull(version);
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
