package br.isgh.logtomcat.audit;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** Uma visualizacao de log. {@code at} fica em UTC; server_id nao tem FK para sobreviver a exclusao do servidor. */
@Entity
@Table(name = "audit_event")
public class AuditEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private LocalDateTime at;
    @Column(nullable = false, length = 100)
    private String username;
    @Column(name = "server_id")
    private Long serverId;
    @Column(name = "server_name", nullable = false, length = 100)
    private String serverName;
    @Column(length = 100)
    private String file;
    @Column(nullable = false, length = 20)
    private String action;

    protected AuditEvent() {}

    public AuditEvent(LocalDateTime at, String username, Long serverId, String serverName, String file, String action) {
        this.at = at;
        this.username = username;
        this.serverId = serverId;
        this.serverName = serverName;
        this.file = file;
        this.action = action;
    }

    public Long getId() { return id; }
    public LocalDateTime getAt() { return at; }
    public String getUsername() { return username; }
    public Long getServerId() { return serverId; }
    public String getServerName() { return serverName; }
    public String getFile() { return file; }
    public String getAction() { return action; }
}
