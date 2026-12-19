package br.isgh.logtomcat.group;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ServerGrantRepository extends JpaRepository<ServerGrant, Long> {
    /** Atribuicoes ao usuario ou a qualquer um dos perfis. {@code profileIds} nao pode ser vazia. */
    @EntityGraph(attributePaths = {"actions", "server"})
    @Query("select distinct gr from ServerGrant gr left join gr.user u left join gr.profile p "
            + "where u.username = :username or p.id in :profileIds")
    List<ServerGrant> findBySubject(@Param("username") String username,
                                    @Param("profileIds") Collection<Long> profileIds);

    List<ServerGrant> findByServerId(Long serverId);
}
