package br.isgh.logtomcat.user;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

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

    /**
     * Grava so a senha e a marca de troca, sem regravar o resto da linha: uma desativacao ou mudanca de perfil feita
     * enquanto o bcrypt rodava nao e desfeita. Com {@code expectedHash}, so grava se a senha nao mudou nesse meio tempo.
     */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query("update AppUser u set u.passwordHash = :hash, u.mustChangePassword = :mustChange where u.id = :id"
            + " and (:expectedHash is null or u.passwordHash = :expectedHash)")
    int updatePassword(@Param("id") Long id, @Param("hash") String hash, @Param("mustChange") boolean mustChange,
                       @Param("expectedHash") String expectedHash);

    /** Dispensa as novidades ate {@code id}; nunca volta para uma publicacao anterior. */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query("update AppUser u set u.changelogDismissedId = :id where u.username = :username"
            + " and (u.changelogDismissedId is null or u.changelogDismissedId < :id)")
    int dismissChangelog(@Param("username") String username, @Param("id") int id);

    @Modifying(clearAutomatically = true)
    @Transactional
    @Query("update AppUser u set u.tutorialSeen = true where u.username = :username")
    int markTutorialSeen(@Param("username") String username);
}
