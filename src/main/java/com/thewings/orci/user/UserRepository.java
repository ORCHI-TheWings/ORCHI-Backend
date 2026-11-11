package com.thewings.orci.user;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Persistence access for users. */
public interface UserRepository extends JpaRepository<User, Long> {

  /** Finds a user by email. */
  Optional<User> findByEmail(String email);

  /** Reports whether an email is already registered. */
  boolean existsByEmail(String email);
}
