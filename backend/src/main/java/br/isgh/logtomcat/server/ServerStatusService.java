package br.isgh.logtomcat.server;

import br.isgh.logtomcat.agent.AgentClient;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ServerStatusService {
    static final Duration TTL = Duration.ofSeconds(30);

    private record Cached(String status, long at) {}

    private final AgentClient agent;
    private final Clock clock;
    private final Map<Long, Cached> cache = new ConcurrentHashMap<>();
    private final ExecutorService pool;
    private final Set<Long> refreshing = ConcurrentHashMap.newKeySet();

    @Autowired
    public ServerStatusService(AgentClient agent) {
        this(agent, Clock.systemUTC());
    }

    ServerStatusService(AgentClient agent, Clock clock) {
        this.agent = agent;
        this.clock = clock;
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(16, r -> {
            Thread t = new Thread(r, "server-status-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    public String status(Server s) {
        Cached c = cache.get(s.getId());
        if (fresh(c)) {
            return c.status();
        }
        return check(s);
    }

    /**
     * Status para a lista. Cache vencido volta na hora e e atualizado em segundo plano (uma consulta por
     * servidor de cada vez), para um servidor fora do ar nao segurar a resposta. So o servidor que nunca
     * foi consultado (inicio da aplicacao, recem-editado) e consultado na hora, em paralelo.
     */
    public Map<Long, String> statuses(List<Server> servers) {
        Map<Long, String> out = new HashMap<>();
        Map<Long, CompletableFuture<String>> futures = new HashMap<>();
        for (Server s : servers) {
            Cached c = cache.get(s.getId());
            if (c == null) {
                futures.put(s.getId(), CompletableFuture.supplyAsync(() -> status(s), pool));
                continue;
            }
            if (!fresh(c)) {
                refreshInBackground(s);
            }
            out.put(s.getId(), c.status());
        }
        futures.forEach((id, f) -> out.put(id, await(f)));
        return out;
    }

    private boolean fresh(Cached c) {
        return c != null && clock.millis() - c.at() < TTL.toMillis();
    }

    private String check(Server s) {
        String st;
        try {
            agent.info(s);
            st = "ONLINE";
        } catch (RuntimeException e) {
            st = "OFFLINE";
        }
        cache.put(s.getId(), new Cached(st, clock.millis()));
        return st;
    }

    private void refreshInBackground(Server s) {
        if (!refreshing.add(s.getId())) {
            return;
        }
        try {
            pool.execute(() -> {
                try {
                    check(s);
                } finally {
                    refreshing.remove(s.getId());
                }
            });
        } catch (RejectedExecutionException e) {
            refreshing.remove(s.getId());
        }
    }

    private static String await(CompletableFuture<String> f) {
        try {
            return f.get(4, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "OFFLINE";
        } catch (Exception e) {
            f.cancel(true);
            return "OFFLINE";
        }
    }

    public void evict(Long id) {
        cache.remove(id);
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }
}
