package br.isgh.logtomcat.agent.web;

import br.isgh.logtomcat.agent.FollowEvent;
import br.isgh.logtomcat.agent.LogFollower;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.servlet.AsyncContext;
import javax.servlet.AsyncEvent;
import javax.servlet.AsyncListener;
import javax.servlet.ServletOutputStream;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Um stream SSE de um arquivo de log. A vaga em {@code max.streams} já vem reservada pelo chamador e é
 * devolvida exatamente uma vez (AtomicBoolean): erro de escrita, onError, onTimeout, onComplete
 * ou parada da aplicação.
 */
final class StreamHandler implements AsyncListener {

    static final long POLL_INTERVAL_MILLIS = 1000;
    /** Intervalo do comentário {@code : ping}; alterável pelos testes. */
    static volatile long pingIntervalMillis = 15000;

    private static final Logger LOG = Logger.getLogger(StreamHandler.class.getName());

    private final LogFollower follower;
    private final AtomicInteger counter;
    private final Set<StreamHandler> registry;
    private final ScheduledExecutorService executor;
    private final AtomicBoolean released = new AtomicBoolean();

    private volatile AsyncContext async;
    private volatile ScheduledFuture<?> pollTask;
    private volatile ScheduledFuture<?> pingTask;
    private ServletOutputStream out;

    StreamHandler(LogFollower follower, AtomicInteger counter, Set<StreamHandler> registry,
                  ScheduledExecutorService executor) {
        this.follower = follower;
        this.counter = counter;
        this.registry = registry;
        this.executor = executor;
    }

    /** Inicia o modo assíncrono e agenda o acompanhamento. Em qualquer falha a vaga é devolvida. */
    void start(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        registry.add(this);
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("text/event-stream;charset=UTF-8");
            resp.setHeader("Cache-Control", "no-cache");
            resp.setHeader("X-Accel-Buffering", "no");
            AsyncContext ctx = req.startAsync(req, resp);
            ctx.setTimeout(0);
            ctx.addListener(this);
            async = ctx;
            synchronized (this) {
                out = resp.getOutputStream();
            }
            if (!write(": ok\n\n")) return;
            long ping = pingIntervalMillis;
            pollTask = executor.scheduleWithFixedDelay(this::poll, POLL_INTERVAL_MILLIS, POLL_INTERVAL_MILLIS,
                    TimeUnit.MILLISECONDS);
            pingTask = executor.scheduleWithFixedDelay(this::ping, ping, ping, TimeUnit.MILLISECONDS);
            if (released.get()) cancelTasks(); // liberado enquanto agendava
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    void poll() {
        try {
            synchronized (this) {
                if (released.get()) return;
                for (FollowEvent ev : follower.poll()) {
                    if (!write(format(ev))) return;
                }
            }
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "logagent: falha no stream", e);
            close();
        }
    }

    void ping() {
        try {
            write(": ping\n\n");
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "logagent: falha no stream", e);
            close();
        }
    }

    private static String format(FollowEvent ev) {
        switch (ev.getType()) {
            case LINES:
                return "event: lines\ndata: " + Json.toJson(ev.getLines()) + "\n\n";
            case RESET:
                return "event: reset\ndata: {}\n\n";
            default:
                return "event: rotated\ndata: " + Json.toJson(Collections.singletonMap("file", ev.getFile())) + "\n\n";
        }
    }

    /** Escreve e descarrega; devolve false (e libera o stream) se o cliente desconectou. */
    private synchronized boolean write(String text) {
        if (released.get()) return false;
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
            return true;
        } catch (IOException e) {
            // Cliente desconectou. Só devolve a vaga: o Tomcat dispara onError e completa o contexto;
            // completar daqui concorre com esse tratamento e gera um log SEVERE a cada desconexão.
            release();
            return false;
        }
    }

    /** Cancela o agendamento e devolve a vaga; efeito apenas na primeira chamada. */
    private void release() {
        if (!released.compareAndSet(false, true)) return;
        cancelTasks();
        counter.decrementAndGet();
        registry.remove(this);
    }

    /** Libera e completa o contexto assíncrono (ignora se já estiver completo). */
    void close() {
        release();
        AsyncContext ctx = async;
        if (ctx != null) {
            try {
                ctx.complete();
            } catch (IllegalStateException e) {
                // já completado
            }
        }
    }

    private void cancelTasks() {
        ScheduledFuture<?> f = pollTask;
        if (f != null) f.cancel(false);
        f = pingTask;
        if (f != null) f.cancel(false);
    }

    @Override
    public void onComplete(AsyncEvent event) {
        release();
    }

    @Override
    public void onTimeout(AsyncEvent event) {
        close();
    }

    @Override
    public void onError(AsyncEvent event) {
        close();
    }

    @Override
    public void onStartAsync(AsyncEvent event) {
    }
}
