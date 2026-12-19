package br.isgh.logtomcat.audit;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** Uma acao administrativa (grupos, usuarios, servidores). {@code at} fica em UTC. */
@Entity
@Table(name = "admin_audit_event")
public class AdminAuditEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private LocalDateTime at;
    @Column(nullable = false, length = 100)
    private String actor;
    @Column(nullable = false, length = 40)
    private String action;
    @Column(name = "target_type", nullable = false, length = 20)
    private String targetType;
    @Column(name = "target_name", nullable = false, length = 100)
    private String targetName;
    @Column(length = 1000)
    private String details;

    protected AdminAuditEvent() {}

    public AdminAuditEvent(LocalDateTime at, String actor, String action, String targetType, String targetName,
            String details) {
        this.at = at;
        this.actor = actor;
        this.action = action;
        this.targetType = targetType;
        this.targetName = targetName;
        this.details = details;
    }

    public Long getId() { return id; }
    public LocalDateTime getAt() { return at; }
    public String getActor() { return actor; }
    public String getAction() { return action; }
    public String getTargetType() { return targetType; }
    public String getTargetName() { return targetName; }
    public String getDetails() { return details; }
}
