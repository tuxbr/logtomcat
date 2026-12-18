package br.isgh.logtomcat.server;

import br.isgh.logtomcat.agent.AgentClient;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
        long now = clock.millis();
        Cached c = cache.get(s.getId());
        if (c != null && now - c.at() < TTL.toMillis()) {
            return c.status();
        }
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

    /** Consulta os servidores sem cache valido em paralelo. */
    public Map<Long, String> statuses(List<Server> servers) {
        Map<Long, CompletableFuture<String>> futures = new HashMap<>();
        for (Server s : servers) {
            futures.put(s.getId(), CompletableFuture.supplyAsync(() -> status(s), pool));
        }
        Map<Long, String> out = new HashMap<>();
        futures.forEach((id, f) -> out.put(id, await(f)));
        return out;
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
