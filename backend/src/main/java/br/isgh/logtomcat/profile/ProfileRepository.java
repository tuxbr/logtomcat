package br.isgh.logtomcat.profile;

import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface ProfileRepository extends JpaRepository<Profile, Long> {
    Optional<Profile> findBySystemProfileTrue();
    /** Mutex das mudancas que podem tirar o ultimo administrador: trava so a linha do perfil de sistema. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Profile p where p.systemProfile = true")
    Optional<Profile> lockSystemProfile();
    boolean existsByNameIgnoreCase(String name);
    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);
    List<Profile> findAllByOrderByNameAsc();
}
