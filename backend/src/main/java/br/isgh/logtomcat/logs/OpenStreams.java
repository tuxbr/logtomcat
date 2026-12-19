package br.isgh.logtomcat.logs;

import br.isgh.logtomcat.user.UserAccessChangedEvent;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Conexoes abertas com agentes (stream e download), cada uma com o usuario que a abriu. Fecha conexoes:
 * <ul>
 * <li>todas, quando o contexto comeca a fechar: as tarefas de copia terminam na hora e o desligamento gracioso do
 * Tomcat nao espera o timeout (que, com um stream SSE aberto, estouraria o prazo do SIGTERM do Docker);</li>
 * <li>a que espera bytes do agente ha mais de logtomcat.stream.idle-timeout (agente travado, host desligado, rede
 * cortada): o agente manda ping a cada 15 s, entao silencio longo e falha;</li>
 * <li>as de um usuario desativado, rebaixado ou com senha trocada ({@link #closeUser}).</li>
 * </ul>
 * Fechar o InputStream faz a leitura bloqueada falhar, a copia termina e a vaga do executor e liberada.
 */
@Component
public class OpenStreams implements DisposableBean {

    /** Conexao registrada; {@link #reading()} e {@link #idle()} marcam a espera por bytes do agente. */
    public static final class Upstream {
        private final InputStream in;
        private final String username;
        /** System.nanoTime() do inicio da leitura em andamento; 0 quando nao esta lendo (ex.: escrevendo no cliente). */
        private volatile long readingSince;

        private Upstream(InputStream in, String username) {
            this.in = in;
            this.username = username;
        }

        void reading() {
            long now = System.nanoTime();
            readingSince = now == 0 ? 1 : now;
        }

        void idle() {
            readingSince = 0;
        }
    }

    private final Map<InputStream, Upstream> open = new ConcurrentHashMap<>();
    private final long idleTimeoutNanos;
    private final ScheduledExecutorService watchdog;
    private volatile boolean closing;

    public OpenStreams(@Value("${logtomcat.stream.idle-timeout:45s}") Duration idleTimeout) {
        this.idleTimeoutNanos = idleTimeout.toNanos();
        this.watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "upstream-idle-watchdog");
            t.setDaemon(true);
            return t;
        });
        long period = Math.max(50, Math.min(1000, idleTimeout.toMillis() / 4));
        watchdog.scheduleWithFixedDelay(this::closeIdle, period, period, TimeUnit.MILLISECONDS);
    }

    /** Registra o stream; se o desligamento ja comecou, fecha na hora. */
    Upstream register(InputStream in, String username) {
        Upstream u = new Upstream(in, username);
        open.put(in, u);
        if (closing) {
            closeAll();
        }
        return u;
    }

    void unregister(InputStream in) {
        open.remove(in);
    }

    /** Fecha na hora as conexoes abertas pelo usuario (acesso revogado ou alterado). */
    public void closeUser(String username) {
        open.values().removeIf(u -> {
            if (!u.username.equals(username)) {
                return false;
            }
            closeQuietly(u.in);
            return true;
        });
    }

    @EventListener
    void onUserAccessChanged(UserAccessChangedEvent event) {
        closeUser(event.username());
    }

    private void closeIdle() {
        long now = System.nanoTime();
        open.values().removeIf(u -> {
            long since = u.readingSince;
            if (since == 0 || now - since < idleTimeoutNanos) {
                return false;
            }
            closeQuietly(u.in);
            return true;
        });
    }

    @EventListener
    void onClose(ContextClosedEvent event) {
        closing = true;
        closeAll();
    }

    @Override
    public void destroy() {
        watchdog.shutdownNow();
    }

    private void closeAll() {
        for (Upstream u : open.values()) {
            closeQuietly(u.in);
        }
        open.clear();
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // conexao com o agente ja encerrada
        }
    }
}
