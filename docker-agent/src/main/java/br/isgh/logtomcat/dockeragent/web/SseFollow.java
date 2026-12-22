package br.isgh.logtomcat.dockeragent.web;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.LogSubscription;
import br.isgh.logtomcat.dockeragent.logs.LogService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stream SSE com o mesmo formato do agente Tomcat (event: lines / event: reset / : ping). Cada stream ocupa a
 * thread da requisicao (virtual) e escreve direto na resposta; falha de escrita = cliente saiu, entao
 * fecha a assinatura do Docker e devolve a vaga. Quando o contexto comeca a fechar, todos terminam na hora: senao o
 * desligamento gracioso esperaria por eles e estouraria o prazo do SIGTERM do Docker.
 */
@Component
public class SseFollow {

    /** Intervalo do comentario ping; alteravel pelos testes. */
    static volatile long pingIntervalMillis = 15000;
    /** Janela para juntar linhas que chegam coladas num unico evento. */
    private static final long BATCH_WINDOW_MILLIS = 20;
    private static final int MAX_PENDING = 100_000;
    private static final Object RESET = new Object();
    /** So acorda o loop, que confere closing. */
    private static final Object WAKE = new Object();
    private static final Logger LOG = LoggerFactory.getLogger(SseFollow.class);

    private final LogService logs;
    private final AgentProperties props;
    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicInteger active = new AtomicInteger();
    /** Filas dos streams abertos (comparadas por identidade). */
    private final Set<LinkedBlockingQueue<Object>> open = ConcurrentHashMap.newKeySet();
    private volatile boolean closing;

    public SseFollow(LogService logs, AgentProperties props) {
        this.logs = logs;
        this.props = props;
    }

    /** Publicado antes de o Tomcat comecar a esperar as requisicoes ativas. */
    @EventListener(ContextClosedEvent.class)
    void closeAll() {
        closing = true;
        open.forEach(queue -> queue.offer(WAKE)); // fila cheia: o loop nao esta esperando e ve closing sozinho
    }

    public void stream(String name, HttpServletResponse resp) throws IOException {
        if (!props.mayExpose(name)) {
            throw new AgentError(404, "NOT_FOUND");
        }
        if (active.incrementAndGet() > props.maxStreams()) {
            active.decrementAndGet();
            throw new AgentError(429, "TOO_MANY_STREAMS");
        }
        LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>(MAX_PENDING);
        AtomicBoolean overflow = new AtomicBoolean();
        LogSubscription sub = null;
        open.add(queue); // antes do loop conferir closing: ou ele ve closing, ou closeAll ve a fila
        try {
            sub = logs.follow(name, lines -> {
                for (String line : lines) {
                    if (!queue.offer(line)) {
                        overflow.set(true);
                    }
                }
            }, () -> {
                if (!queue.offer(RESET)) {
                    overflow.set(true);
                }
            });
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("text/event-stream;charset=UTF-8");
            resp.setHeader("Cache-Control", "no-cache");
            resp.setHeader("X-Accel-Buffering", "no");
            OutputStream out = resp.getOutputStream();
            write(out, ": ok\n\n");
            loop(out, queue, overflow);
        } catch (IOException e) {
            LOG.debug("logagent: cliente do stream saiu ({})", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            open.remove(queue);
            if (sub != null) {
                sub.close();
            }
            active.decrementAndGet();
        }
    }

    private void loop(OutputStream out, LinkedBlockingQueue<Object> queue, AtomicBoolean overflow)
            throws IOException, InterruptedException {
        while (!closing) {
            if (overflow.get()) {
                LOG.warn("logagent: cliente lento demais; stream encerrado");
                return;
            }
            Object first = queue.poll(pingIntervalMillis, TimeUnit.MILLISECONDS);
            if (first == null) {
                write(out, ": ping\n\n");
                continue;
            }
            if (first == WAKE) {
                continue;
            }
            Thread.sleep(BATCH_WINDOW_MILLIS);
            List<Object> items = new ArrayList<>();
            items.add(first);
            queue.drainTo(items);
            List<String> pending = new ArrayList<>();
            StringBuilder sb = new StringBuilder();
            for (Object item : items) {
                if (item == RESET) {
                    flushLines(sb, pending);
                    sb.append("event: reset\ndata: {}\n\n");
                } else if (item != WAKE) {
                    pending.add((String) item);
                }
            }
            flushLines(sb, pending);
            write(out, sb.toString());
        }
    }

    private void flushLines(StringBuilder sb, List<String> pending) {
        if (!pending.isEmpty()) {
            sb.append("event: lines\ndata: ").append(json.writeValueAsString(pending)).append("\n\n");
            pending.clear();
        }
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
