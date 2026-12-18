package br.isgh.logtomcat.audit;

import br.isgh.logtomcat.server.Server;
import java.time.Clock;
import java.time.LocalDateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
    public static final String LIST = "LIST";
    public static final String TAIL = "TAIL";
    public static final String SEARCH = "SEARCH";
    public static final String STREAM = "STREAM";
    public static final String DOWNLOAD = "DOWNLOAD";

    private static final int MAX_FILE = 100;

    private final AuditRepository repo;
    private final Clock clock;

    @Autowired
    public AuditService(AuditRepository repo) {
        this(repo, Clock.systemUTC());
    }

    AuditService(AuditRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    /** file e nulo para LIST. O instante e gravado em UTC. */
    public void record(String username, Server s, String file, String action) {
        String f = file != null && file.length() > MAX_FILE ? file.substring(0, MAX_FILE) : file;
        repo.save(new AuditEvent(LocalDateTime.now(clock.withZone(java.time.ZoneOffset.UTC)), username, s.getId(),
                s.getName(), f, action));
    }
}
