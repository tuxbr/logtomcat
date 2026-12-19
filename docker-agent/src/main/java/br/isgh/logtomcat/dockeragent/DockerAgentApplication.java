package br.isgh.logtomcat.dockeragent;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(AgentProperties.class)
public class DockerAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(DockerAgentApplication.class, args);
    }
}
