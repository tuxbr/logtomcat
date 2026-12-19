package br.isgh.logtomcat.dockeragent.web;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.logs.LogService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ApiController {

    static final String AGENT_VERSION = "1.0.0";
    static final int DEFAULT_LINES = 500;

    private final DockerGateway gateway;
    private final LogService logs;
    private final AgentProperties props;

    public ApiController(DockerGateway gateway, LogService logs, AgentProperties props) {
        this.gateway = gateway;
        this.logs = logs;
        this.props = props;
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("agentVersion", AGENT_VERSION);
        body.put("logsDir", "docker");
        body.put("serverInfo", "Docker " + gateway.version());
        return body;
    }

    @GetMapping("/files")
    public List<Map<String, Object>> files() {
        return logs.files();
    }

    @GetMapping("/files/{name}/{action}")
    public Map<String, Object> action(@PathVariable String name, @PathVariable String action,
            @RequestParam(required = false) String lines) {
        if (!"tail".equals(action)) {
            throw new AgentError(404, "NOT_FOUND");
        }
        return Map.of("lines", logs.tail(name, intParam(lines, DEFAULT_LINES)));
    }

    /** Como o agente Tomcat: vazio usa o padrao, lixo e 400, numeros sao limitados a [1, maxLines]. */
    private int intParam(String value, int def) {
        long n = def;
        if (value != null && !value.isEmpty()) {
            try {
                n = Long.parseLong(value.trim());
            } catch (NumberFormatException e) {
                throw new AgentError(400, "BAD_REQUEST", "Par\u00e2metro lines inv\u00e1lido");
            }
        }
        return (int) Math.max(1, Math.min(n, props.maxLines()));
    }
}
