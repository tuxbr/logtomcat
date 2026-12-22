package br.isgh.logtomcat.audit;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Grava as acoes administrativas; participa da transacao de quem chama, entao some junto com um rollback. */
@Service
public class AdminAuditService {
    public static final String GROUP = "GROUP";
    public static final String GROUP_CREATED = "GROUP_CREATED";
    public static final String GROUP_DELETED = "GROUP_DELETED";
    public static final String GROUP_RENAMED = "GROUP_RENAMED";
    public static final String GROUP_ACTIVATED = "GROUP_ACTIVATED";
    public static final String GROUP_DEACTIVATED = "GROUP_DEACTIVATED";
    public static final String GROUP_ACTION_ADDED = "GROUP_ACTION_ADDED";
    public static final String GROUP_ACTION_REMOVED = "GROUP_ACTION_REMOVED";
    public static final String GROUP_SERVER_ADDED = "GROUP_SERVER_ADDED";
    public static final String GROUP_SERVER_REMOVED = "GROUP_SERVER_REMOVED";
    public static final String GROUP_SERVER_FILES_CHANGED = "GROUP_SERVER_FILES_CHANGED";
    public static final String GROUP_USER_ADDED = "GROUP_USER_ADDED";
    public static final String GROUP_USER_REMOVED = "GROUP_USER_REMOVED";

    public static final String PROFILE = "PROFILE";
    public static final String USER = "USER";
    public static final String SERVER = "SERVER";
    public static final String SERVER_ACTIVATED = "SERVER_ACTIVATED";
    public static final String SERVER_DEACTIVATED = "SERVER_DEACTIVATED";
    public static final String PROFILE_CREATED = "PROFILE_CREATED";
    public static final String PROFILE_DELETED = "PROFILE_DELETED";
    public static final String PROFILE_RENAMED = "PROFILE_RENAMED";
    public static final String PROFILE_ACTIVATED = "PROFILE_ACTIVATED";
    public static final String PROFILE_DEACTIVATED = "PROFILE_DEACTIVATED";
    public static final String USER_PROFILE_ADDED = "USER_PROFILE_ADDED";
    public static final String USER_PROFILE_REMOVED = "USER_PROFILE_REMOVED";
    public static final String USER_RENAMED = "USER_RENAMED";
    public static final String USER_DELETED = "USER_DELETED";
    public static final String GROUP_PROFILE_ADDED = "GROUP_PROFILE_ADDED";
    public static final String GROUP_PROFILE_REMOVED = "GROUP_PROFILE_REMOVED";

    private static final int MAX_DETAILS = 1000;

    private final AdminAuditRepository repo;
    private final Clock clock;

    @Autowired
    public AdminAuditService(AdminAuditRepository repo) {
        this(repo, Clock.systemUTC());
    }

    AdminAuditService(AdminAuditRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    /** O instante e gravado em UTC; details (pode ser nulo) e cortado em 1000 caracteres. */
    public void record(String actor, String action, String targetType, String targetName, String details) {
        String d = details != null && details.length() > MAX_DETAILS ? details.substring(0, MAX_DETAILS) : details;
        repo.save(new AdminAuditEvent(LocalDateTime.now(clock.withZone(ZoneOffset.UTC)), actor, action, targetType,
                targetName, d));
    }
}
