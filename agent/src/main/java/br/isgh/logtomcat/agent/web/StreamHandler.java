package br.isgh.logtomcat.agent.web;

import br.isgh.logtomcat.agent.FollowEvent;
import br.isgh.logtomcat.agent.LogFollower;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.servlet.AsyncContext;
import javax.servlet.AsyncEvent;
import javax.servlet.AsyncListener;
import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Um stream SSE de um arquivo de log, com saída não bloqueante (Servlet 3.1): nenhuma thread do executor
 * compartilhado espera por um cliente lento. Enquanto a saída não está pronta, os ticks são pulados sem
 * chamar {@link LogFollower#poll()}, que mantém a posição; se ficar assim por mais de
 * {@link #stallTimeoutMillis}, o stream é encerrado.
 *
 * <p>A vaga em {@code max.streams} já vem reservada pelo chamador e é devolvida exatamente uma vez
 * (AtomicBoolean): erro de escrita, onError, onTimeout, onComplete, cliente parado ou parada da aplicação.
 */
final class StreamHandler implements AsyncListener, WriteListener {

    static final long POLL_INTERVAL_MILLIS = 1000;
    /** Intervalo do comentário {@code : ping}; alterável pelos testes. */
    static volatile long pingIntervalMillis = 15000;
    /** Tempo máximo com a saída não pronta antes de encerrar o stream. */
    static volatile long stallTimeoutMillis = 30000;
    /** Atraso do complete() de segurança após falha de escrita, caso o container não dispare onError. */
    static volatile long completeFallbackMillis = 10000;

    private static final Logger LOG = Logger.getLogger(StreamHandler.class.getName());

    private final LogFollower follower;
    private final AtomicInteger counter;
    private final Set<StreamHandler> registry;
    private final ScheduledExecutorService executor;
    private final AtomicBoolean released = new AtomicBoolean();
    private final AtomicBoolean completed = new AtomicBoolean();
    /** Serializa as escritas; as tarefas do executor só usam tryLock e nunca esperam. */
    private final ReentrantLock lock = new ReentrantLock();

    private volatile AsyncContext async;
    private volatile ScheduledFuture<?> pollTask;
    private volatile ScheduledFuture<?> pingTask;
    private volatile ServletOutputStream out;
    /** Desde quando a saída não está pronta (System.nanoTime), ou 0 se está pronta. Protegido por lock. */
    private long notReadySince;
    /** Protegido por lock. */
    private boolean okSent;

    StreamHandler(LogFollower follower, AtomicInteger counter, Set<StreamHandler> registry,
                  ScheduledExecutorService executor) {
        this.follower = follower;
        this.counter = counter;
        this.registry = registry;
        this.executor = executor;
    }

    /**
     * Inicia o modo assíncrono e agenda o acompanhamento. O {@code : ok} inicial sai em
     * {@link #onWritePossible()}. Em qualquer falha a vaga é devolvida.
     */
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
            ServletOutputStream o = resp.getOutputStream();
            out = o;
            o.setWriteListener(this);
            long ping = pingIntervalMillis;
            pollTask = executor.scheduleWithFixedDelay(() -> tick(false), POLL_INTERVAL_MILLIS,
                    POLL_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
            pingTask = executor.scheduleWithFixedDelay(() -> tick(true), ping, ping, TimeUnit.MILLISECONDS);
            if (released.get()) cancelTasks(); // liberado enquanto agendava
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    /** Tarefa do executor: um poll (ou ping) por vez, sem nunca bloquear. */
    void tick(boolean ping) {
        if (released.get() || !lock.tryLock()) return; // outro tick ou onWritePossible em andamento
        try {
            if (released.get() || !ready()) return;
            if (!okSent) {
                okSent = true;
                send(": ok\n\n");
                if (!out.isReady()) return;
            }
            if (ping) {
                send(": ping\n\n");
            } else {
                List<FollowEvent> events = follower.poll();
                if (events.isEmpty()) return;
                StringBuilder sb = new StringBuilder();
                for (FollowEvent ev : events) sb.append(format(ev));
                send(sb.toString());
            }
        } catch (IOException e) {
            writeFailed();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "logagent: falha no stream", e);
            close();
        } finally {
            lock.unlock();
        }
    }

    /** Verifica isReady(); controla o tempo parado e encerra o stream se passar do limite. */
    private boolean ready() {
        if (out.isReady()) {
            notReadySince = 0;
            return true;
        }
        long now = System.nanoTime();
        if (notReadySince == 0) {
            notReadySince = now;
        } else if (now - notReadySince > TimeUnit.MILLISECONDS.toNanos(stallTimeoutMillis)) {
            LOG.fine("logagent: cliente do stream parado; encerrando");
            close();
        }
        return false;
    }

    /** Uma única escrita (o container aceita e guarda o que não couber); flush só se ainda pronto. */
    private void send(String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        if (out.isReady()) out.flush();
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

    @Override
    public void onWritePossible() {
        lock.lock(); // quem segura o lock nunca bloqueia, então a espera é curta
        try {
            if (released.get() || !out.isReady()) return;
            notReadySince = 0;
            if (!okSent) {
                okSent = true;
                send(": ok\n\n");
            }
        } catch (IOException e) {
            writeFailed();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Cliente desconectou. Devolve a vaga e deixa o container completar o contexto (onError): completar
     * daqui concorre com esse tratamento e gera um log SEVERE a cada desconexão. Por segurança, agenda um
     * complete() caso o container nunca chegue a completar.
     */
    private void writeFailed() {
        release();
        try {
            executor.schedule(() -> {
                if (!completed.get()) complete();
            }, completeFallbackMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            complete(); // aplicação parando
        }
    }

    /** Cancela o agendamento e devolve a vaga; efeito apenas na primeira chamada. */
    private void release() {
        if (!released.compareAndSet(false, true)) return;
        cancelTasks();
        counter.decrementAndGet();
        registry.remove(this);
    }

    /** Libera e completa o contexto assíncrono. */
    void close() {
        release();
        complete();
    }

    private void complete() {
        AsyncContext ctx = async;
        if (ctx != null && !completed.get()) {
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
        completed.set(true);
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

    /** Erro de escrita não bloqueante reportado pelo container. */
    @Override
    public void onError(Throwable t) {
        writeFailed();
    }

    @Override
    public void onStartAsync(AsyncEvent event) {
    }
}
