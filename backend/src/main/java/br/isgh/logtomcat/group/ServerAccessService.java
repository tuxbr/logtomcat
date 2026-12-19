package br.isgh.logtomcat.group;

import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserRepository;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ServerAccessService {
    private final UserRepository users;
    private final AccessGroupRepository groups;

    public ServerAccessService(UserRepository users, AccessGroupRepository groups) {
        this.users = users;
        this.groups = groups;
    }

    @Transactional(readOnly = true)
    public UserAccess forUser(String username) {
        AppUser user = users.findWithProfilesByUsername(username).filter(AppUser::isActive).orElse(null);
        if (user == null) return UserAccess.none();
        if (user.isAdmin()) return new UserAccess(true, Map.of());

        // Lista de perfis vazia quebraria o IN; usamos uma lista sentinela (nenhum id real e negativo).
        List<Long> profileIds = user.getProfiles().isEmpty()
                ? List.of(-1L)
                : user.getProfiles().stream().map(Profile::getId).toList();

        Map<Long, UserAccess.ServerGrant> grants = new HashMap<>();
        for (AccessGroup group : groups.findByMemberOrProfiles(username, profileIds)) {
            for (Server server : group.getServers()) {
                Set<String> files = group.getServerFiles().stream()
                        .filter(f -> f.serverId().equals(server.getId())).map(GroupServerFile::file)
                        .collect(Collectors.toSet());
                grants.compute(server.getId(), (id, current) -> {
                    Map<String, Set<ServerAction>> perFile = current == null ? new HashMap<>() : current.perFile();
                    Set<ServerAction> allFiles = current == null ? null : current.allFiles();
                    if (files.isEmpty()) {
                        // sem restricao: as acoes do grupo valem para todos os arquivos
                        allFiles = allFiles == null ? EnumSet.noneOf(ServerAction.class) : allFiles;
                        allFiles.addAll(group.getActions());
                    } else {
                        for (String file : files) {
                            perFile.computeIfAbsent(file, f -> EnumSet.noneOf(ServerAction.class))
                                    .addAll(group.getActions());
                        }
                    }
                    return new UserAccess.ServerGrant(allFiles, perFile);
                });
            }
        }
        return new UserAccess(false, grants);
    }
}
