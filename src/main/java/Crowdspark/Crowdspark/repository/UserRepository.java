package Crowdspark.Crowdspark.repository;

import Crowdspark.Crowdspark.entity.type.AccountStatus;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import Crowdspark.Crowdspark.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;


public interface UserRepository extends JpaRepository<User , Long > {

    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    Optional<User> findByPhoneNumber(String phoneNumber);


    boolean existsByUsername(String username);

    boolean existsByEmail(String email);

    boolean existsByPhoneNumber(String phoneNumber);

    Optional<User> findByProviderAndProviderId(String provider, String providerId);

    /** Whether this account may still use tokens issued earlier. */
    @Query("SELECT COUNT(u) > 0 FROM User u WHERE u.id = :id AND u.accountStatus = :status "
            + "AND u.isEnabled = true AND u.isLocked = false")
    boolean existsUsableAccount(@Param("id") Long id, @Param("status") AccountStatus status);
}
