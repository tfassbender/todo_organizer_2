package net.tfassbender.todo.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.enterprise.context.ApplicationScoped;
import net.tfassbender.todo.dto.SessionDto;
import net.tfassbender.todo.storage.JsonFiles;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Server-side login sessions in .users/sessions.json. Only the SHA-256 hash of a token is stored.
 * <p>
 * The expiry slides: every authenticated request moves it forward by todo.session.idle-timeout. The token itself
 * stays the same, so parallel requests (autosave, reload) never race over a rotated token. lastUsed is written to
 * disk at most once a minute per session.
 */
@ApplicationScoped
public class SessionService {

  private static final Logger log = LoggerFactory.getLogger(SessionService.class);
  private static final Duration LAST_USED_WRITE_INTERVAL = Duration.ofMinutes(1);

  @ConfigProperty(name = "todos.path")
  String todosPath;

  @ConfigProperty(name = "todo.session.idle-timeout", defaultValue = "14d")
  Duration idleTimeout;

  /**
   * By token hash.
   */
  private Map<String, SessionDto> sessions;
  /**
   * lastUsed as it is on disk, by token hash.
   */
  private final Map<String, Instant> persistedLastUsed = new HashMap<>();

  /**
   * @return the new token - give it to the client, it is not stored
   */
  public synchronized String createSession(String userId, String deviceLabel) {
    String token = SecureTokens.newToken();
    SessionDto session = new SessionDto();
    session.tokenHash = SecureTokens.hash(token);
    session.userId = userId;
    session.createdAt = Instant.now();
    session.lastUsed = session.createdAt;
    session.deviceLabel = deviceLabel == null ? null : truncate(deviceLabel.trim(), 100);
    sessions().put(session.tokenHash, session);
    write();
    return token;
  }

  /**
   * Looks up the session of a token and extends it.
   *
   * @return the user id, or empty if the token is unknown or expired
   */
  public synchronized Optional<String> authenticate(String token) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    String hash = SecureTokens.hash(token);
    SessionDto session = sessions().get(hash);
    if (session == null) {
      return Optional.empty();
    }

    Instant now = Instant.now();
    if (session.lastUsed.plus(idleTimeout).isBefore(now)) {
      sessions().remove(hash);
      write();
      return Optional.empty();
    }

    session.lastUsed = now;
    Instant persisted = persistedLastUsed.getOrDefault(hash, Instant.EPOCH);
    if (persisted.plus(LAST_USED_WRITE_INTERVAL).isBefore(now)) {
      write();
    }
    return Optional.of(session.userId);
  }

  public synchronized void deleteSession(String token) {
    if (token != null && sessions().remove(SecureTokens.hash(token)) != null) {
      write();
    }
  }

  public synchronized void deleteAllSessionsOf(String userId) {
    if (sessions().values().removeIf(s -> s.userId.equals(userId))) {
      write();
    }
  }

  /**
   * Drops expired sessions (called at startup).
   */
  public synchronized void removeExpiredSessions() {
    Instant oldestAllowed = Instant.now().minus(idleTimeout);
    if (sessions().values().removeIf(s -> s.lastUsed.isBefore(oldestAllowed))) {
      write();
    }
  }

  public synchronized List<SessionDto> sessionsOf(String userId) {
    return sessions().values().stream().filter(s -> s.userId.equals(userId)).toList();
  }

  public Duration getIdleTimeout() {
    return idleTimeout;
  }

  private Map<String, SessionDto> sessions() {
    if (sessions == null) {
      try {
        List<SessionDto> list = JsonFiles.read(file(), new TypeReference<List<SessionDto>>() {}, List::of);
        sessions = new HashMap<>();
        for (SessionDto s : list) {
          sessions.put(s.tokenHash, s);
          persistedLastUsed.put(s.tokenHash, s.lastUsed);
        }
      }
      catch (IOException e) {
        throw new UncheckedIOException("Failed to read " + file(), e);
      }
    }
    return sessions;
  }

  private void write() {
    try {
      JsonFiles.write(file(), List.copyOf(sessions.values()));
      persistedLastUsed.clear();
      sessions.values().forEach(s -> persistedLastUsed.put(s.tokenHash, s.lastUsed));
    }
    catch (IOException e) {
      log.error("Failed to write {}", file(), e);
    }
  }

  private Path file() {
    return Path.of(todosPath, ".users", "sessions.json");
  }

  private static String truncate(String s, int max) {
    return s.length() <= max ? s : s.substring(0, max);
  }
}
