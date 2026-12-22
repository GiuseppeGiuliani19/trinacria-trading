package it.trinacria.security;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<AppUser, Long> {
    Optional<AppUser> findByUsernameKey(String key);

    boolean existsByRole(AppUser.Role role);

    List<AppUser> findTop200ByRoleNotOrderByIdDesc(AppUser.Role role);

    long countByRole(AppUser.Role role);
}
