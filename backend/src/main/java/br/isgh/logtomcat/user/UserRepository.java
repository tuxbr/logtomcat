package br.isgh.logtomcat.user;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<AppUser, Long> {
    @Override
    @EntityGraph(attributePaths = "profiles")
    List<AppUser> findAll();

    @EntityGraph(attributePaths = "profiles")
    Optional<AppUser> findWithProfilesById(Long id);

    Optional<AppUser> findByUsername(String username);

    @EntityGraph(attributePaths = "profiles")
    Optional<AppUser> findWithProfilesByUsername(String username);

    @Query("select distinct u.username from AppUser u join u.profiles p where p.id in :ids")
    List<String> findUsernamesByProfileIds(@Param("ids") Collection<Long> ids);

    @Query("select p.id, count(u) from AppUser u join u.profiles p group by p.id")
    List<Object[]> countUsersByProfile();

    @Query("select count(u) from AppUser u join u.profiles p where p.systemProfile = true and u.active = true")
    long countActiveAdmins();
}
