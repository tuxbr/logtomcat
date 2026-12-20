package br.isgh.logtomcat.group;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccessGroupRepository extends JpaRepository<AccessGroup, Long> {
    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);

    @EntityGraph(attributePaths = {"servers", "actions", "hiddenFiles"})
    @Query("select distinct g from AccessGroup g left join g.users u left join g.profiles p "
            + "where g.active = true and (u.username = :username or p.id in :profileIds)")
    List<AccessGroup> findByMemberOrProfiles(@Param("username") String username,
                                             @Param("profileIds") Collection<Long> profileIds);

    /** Algum grupo restringe este servidor a certos containers. */
    @Query("select count(g) > 0 from AccessGroup g join g.hiddenFiles f where f.serverId = :serverId")
    boolean existsHiddenFiles(@Param("serverId") Long serverId);

    List<AccessGroup> findByServersId(Long serverId);

    @EntityGraph(attributePaths = {"servers", "actions", "users"})
    List<AccessGroup> findAllByOrderByNameAsc();
}
