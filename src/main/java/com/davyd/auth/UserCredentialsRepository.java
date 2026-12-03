package com.davyd.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface UserCredentialsRepository extends JpaRepository<UserCredentials, Long> {
    @Query("SELECT c FROM UserCredentials c JOIN c.user u WHERE lower(u.email) = lower(:email)")
    Optional<UserCredentials> findByUser_Email(@Param("email") String email);
}
