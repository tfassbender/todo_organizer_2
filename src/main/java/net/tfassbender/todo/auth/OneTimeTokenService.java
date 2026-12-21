package net.tfassbender.todo.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.enterprise.context.ApplicationScoped;
import net.tfassbender.todo.dto.OneTimeTokenDto;
import net.tfassbender.todo.storage.JsonFiles;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Single-use tokens for email verification and password reset in .users/tokens.json (stored hashed).
 */
@ApplicationScoped
public class OneTimeTokenService {

  @ConfigProperty(name = "todos.path")
  String todosPath;

  private List<OneTimeTokenDto> tokens;

  /**
   * Creates a token and invalidates older tokens of the same type for the user.
   *
   * @return the token - it is only sent by mail, never stored
   */
  public synchronized String create(String type, String userId, Duration validity) {
    String token = SecureTokens.newToken();
    OneTimeTokenDto dto = new OneTimeTokenDto();
    dto.tokenHash = SecureTokens.hash(token);
    dto.type = type;
    dto.userId = userId;
    dto.expiresAt = Instant.now().plus(validity);

    List<OneTimeTokenDto> updated = withoutExpired();
    updated.removeIf(t -> t.userId.equals(userId) && t.type.equals(type));
    updated.add(dto);
    write(updated);
    return token;
  }

  /**
   * Consumes a token: it can't be used again.
   *
   * @return the user id, or empty if the token is unknown, of another type or expired
   */
  public synchronized Optional<String> consume(String type, String token) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    String hash = SecureTokens.hash(token);
    List<OneTimeTokenDto> updated = withoutExpired();
    Optional<OneTimeTokenDto> match = updated.stream().filter(t -> t.tokenHash.equals(hash) && t.type.equals(type)).findFirst();
    match.ifPresent(updated::remove);
    write(updated);
    return match.map(t -> t.userId);
  }

  public synchronized void deleteAllOf(String userId) {
    List<OneTimeTokenDto> updated = withoutExpired();
    updated.removeIf(t -> t.userId.equals(userId));
    write(updated);
  }

  private List<OneTimeTokenDto> withoutExpired() {
    Instant now = Instant.now();
    List<OneTimeTokenDto> list = new ArrayList<>(tokens());
    list.removeIf(t -> t.expiresAt.isBefore(now));
    return list;
  }

  private List<OneTimeTokenDto> tokens() {
    if (tokens == null) {
      try {
        tokens = JsonFiles.read(file(), new TypeReference<List<OneTimeTokenDto>>() {}, ArrayList::new);
      }
      catch (IOException e) {
        throw new UncheckedIOException("Failed to read " + file(), e);
      }
    }
    return tokens;
  }

  private void write(List<OneTimeTokenDto> updated) {
    if (updated.equals(tokens)) {
      return;
    }
    try {
      JsonFiles.write(file(), updated);
      tokens = updated;
    }
    catch (IOException e) {
      throw new UncheckedIOException("Failed to write " + file(), e);
    }
  }

  private Path file() {
    return Path.of(todosPath, ".users", "tokens.json");
  }
}
