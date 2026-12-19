package br.isgh.logtomcat.group;

import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccessGroupRepository extends JpaRepository<AccessGroup, Long> {
    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);

    @EntityGraph(attributePaths = {"servers", "actions"})
    @Query("select distinct g from AccessGroup g join g.users u where u.username = :username")
    List<AccessGroup> findByMember(@Param("username") String username);

    @EntityGraph(attributePaths = {"servers", "actions", "users"})
    List<AccessGroup> findAllByOrderByNameAsc();
}
