package br.isgh.logtomcat.agent.web;

import br.isgh.logtomcat.agent.AgentConfig;
import br.isgh.logtomcat.agent.LogFiles;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.logging.Logger;
import javax.servlet.ServletContext;
import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;

/** Carrega a configuração e cria os recursos compartilhados do agente. */
public class AgentContextListener implements ServletContextListener {

    static final String CONFIG = "logagent.config";
    static final String FILES = "logagent.files";
    static final String EXECUTOR = "logagent.executor";

    private static final Logger LOG = Logger.getLogger(AgentContextListener.class.getName());

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        String catalinaBase = System.getProperty("catalina.base", ".");
        AgentConfig config = AgentConfig.from(loadProperties(catalinaBase), System.getenv(), catalinaBase);
        ServletContext ctx = sce.getServletContext();
        ctx.setAttribute(CONFIG, config);
        ctx.setAttribute(FILES, new LogFiles(config.logsDir()));
        ctx.setAttribute(EXECUTOR, Executors.newScheduledThreadPool(2, new DaemonThreads()));
        String token = config.authToken();
        if (token == null || token.trim().isEmpty()) {
            LOG.warning("logagent: auth.token não configurado; todas as requisições serão recusadas com 503");
        }
        LOG.info("logagent: lendo logs de " + config.logsDir());
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        Object executor = sce.getServletContext().getAttribute(EXECUTOR);
        if (executor instanceof ScheduledExecutorService) {
            ((ScheduledExecutorService) executor).shutdownNow();
        }
    }

    private static Properties loadProperties(String catalinaBase) {
        Properties props = new Properties();
        Path file = Paths.get(catalinaBase, "conf", "logagent.properties");
        if (Files.isRegularFile(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                props.load(in);
            } catch (IOException e) {
                throw new UncheckedIOException("Falha ao ler " + file, e);
            }
        }
        return props;
    }

    private static final class DaemonThreads implements ThreadFactory {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "logagent-follow");
            t.setDaemon(true);
            return t;
        }
    }
}
