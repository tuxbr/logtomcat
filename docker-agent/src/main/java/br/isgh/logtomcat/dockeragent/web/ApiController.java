package br.isgh.logtomcat.dockeragent.web;

import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ApiController {

    static final String AGENT_VERSION = "1.0.0";

    private final DockerGateway gateway;

    public ApiController(DockerGateway gateway) {
        this.gateway = gateway;
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("agentVersion", AGENT_VERSION);
        body.put("logsDir", "docker");
        body.put("serverInfo", "Docker " + gateway.version());
        return body;
    }
}
