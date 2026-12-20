package com.nhom6.motofix.repository;

import com.nhom6.motofix.entity.UserPushToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserPushTokenRepository extends JpaRepository<UserPushToken, UUID> {

    Optional<UserPushToken> findByExpoPushToken(String expoPushToken);

    List<UserPushToken> findByUserIdAndActiveTrueAndActiveRole(UUID userId, String activeRole);

    List<UserPushToken> findByUserIdAndActiveTrue(UUID userId);

    @Query("""
        SELECT p.id, t.expoPushToken
        FROM UserPushToken t
        JOIN ProviderProfile p ON p.user.id = t.user.id
        WHERE p.id IN :providerIds
          AND t.active = true
          AND t.activeRole = 'PROVIDER'
        """)
    List<Object[]> findActiveProviderPushTokensByProviderIds(@Param("providerIds") Collection<UUID> providerIds);

    @Modifying
    @Query("UPDATE UserPushToken t SET t.activeRole = :activeRole, t.updatedAt = :now WHERE t.user.id = :userId AND t.active = true")
    int updateActiveRoleByUserId(@Param("userId") UUID userId, @Param("activeRole") String activeRole, @Param("now") Instant now);

    @Modifying
    @Query("UPDATE UserPushToken t SET t.active = false, t.updatedAt = :now WHERE t.expoPushToken = :token AND t.user.id = :userId")
    int deactivateByExpoPushTokenAndUserId(@Param("token") String token, @Param("userId") UUID userId, @Param("now") Instant now);

    @Modifying
    @Query("UPDATE UserPushToken t SET t.active = false, t.updatedAt = :now WHERE t.expoPushToken = :token")
    int deactivateByExpoPushToken(@Param("token") String token, @Param("now") Instant now);

    @Modifying
    @Query("UPDATE UserPushToken t SET t.active = false, t.updatedAt = :now WHERE t.user.id = :userId AND t.active = true")
    int deactivateAllByUserId(@Param("userId") UUID userId, @Param("now") Instant now);
}
