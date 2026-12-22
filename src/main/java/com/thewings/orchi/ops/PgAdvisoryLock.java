package com.thewings.orchi.ops;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Coordinates multi-instance execution of operational maintenance jobs using PostgreSQL
 * session-level advisory locks ({@code pg_try_advisory_lock} / {@code pg_advisory_unlock}) pinned
 * to a single dedicated JDBC connection for the duration of a job run.
 */
@Component
public class PgAdvisoryLock {

  private static final Logger LOG = LoggerFactory.getLogger(PgAdvisoryLock.class);

  private final DataSource dataSource;

  /** Creates an advisory lock coordinator backed by {@code dataSource}. */
  public PgAdvisoryLock(DataSource dataSource) {
    this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
  }

  /**
   * Attempts to acquire {@code lockKey} without blocking; if acquired, executes {@code action} and
   * releases the lock on the same connection in a {@code finally} block. If another session already
   * holds the lock, logs at {@code INFO} and returns {@code skippedResult} without running {@code
   * action}.
   *
   * @param lockKey distinct 64-bit PostgreSQL advisory lock key for the job
   * @param jobName human-readable job name for log messages
   * @param action work to execute while holding the lock
   * @param skippedResult value returned when the lock is held elsewhere
   * @param <T> return type
   * @return the action's return value, or {@code skippedResult} if skipped
   */
  public <T> T runIfAcquired(long lockKey, String jobName, Supplier<T> action, T skippedResult) {
    Objects.requireNonNull(jobName, "jobName");
    Objects.requireNonNull(action, "action");
    try (Connection connection = dataSource.getConnection()) {
      if (!tryLock(connection, lockKey)) {
        LOG.info(
            "Skipping {} run: PostgreSQL advisory lock {} is held by another instance",
            jobName,
            lockKey);
        return skippedResult;
      }
      try {
        return action.get();
      } finally {
        unlockQuietly(connection, lockKey, jobName);
      }
    } catch (SQLException exception) {
      throw new IllegalStateException(
          "Failed to coordinate PostgreSQL advisory lock " + lockKey + " for " + jobName,
          exception);
    }
  }

  /**
   * Non-returning overload of {@link #runIfAcquired(long, String, Supplier, Object)}.
   *
   * @return {@code true} if the lock was acquired and {@code action} ran, {@code false} if skipped
   */
  public boolean runIfAcquired(long lockKey, String jobName, Runnable action) {
    Objects.requireNonNull(action, "action");
    return runIfAcquired(
        lockKey,
        jobName,
        () -> {
          action.run();
          return Boolean.TRUE;
        },
        Boolean.FALSE);
  }

  private static boolean tryLock(Connection connection, long lockKey) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
      statement.setLong(1, lockKey);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next() && resultSet.getBoolean(1);
      }
    }
  }

  private static void unlockQuietly(Connection connection, long lockKey, String jobName) {
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
      statement.setLong(1, lockKey);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (resultSet.next() && !resultSet.getBoolean(1)) {
          LOG.warn(
              "PostgreSQL advisory lock {} for {} was not held during unlock", lockKey, jobName);
        }
      }
    } catch (SQLException exception) {
      LOG.warn("Failed to release PostgreSQL advisory lock {} for {}", lockKey, jobName, exception);
    }
  }
}
