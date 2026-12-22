package net.tfassbender.todo.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.enterprise.context.ApplicationScoped;
import net.tfassbender.todo.dto.UserAccountDto;
import net.tfassbender.todo.storage.JsonFiles;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The accounts in .users/users.json, cached in memory. Returned objects are copies; change an account with
 * {@link #save(UserAccountDto)}.
 */
@ApplicationScoped
public class UserStore {

  @ConfigProperty(name = "todos.path")
  String todosPath;

  private List<UserAccountDto> users;

  public static String normalizeEmail(String email) {
    return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
  }

  public synchronized Optional<UserAccountDto> findByEmail(String email) {
    String normalized = normalizeEmail(email);
    return users().stream().filter(u -> u.email.equals(normalized)).findFirst().map(UserStore::copy);
  }

  public synchronized Optional<UserAccountDto> findById(String id) {
    return users().stream().filter(u -> u.id.equals(id)).findFirst().map(UserStore::copy);
  }

  /**
   * @return the display name, or null if the id is null or the account doesn't exist (any more)
   */
  public synchronized String displayNameOf(String id) {
    return id == null ? null : findById(id).map(a -> a.displayName).orElse(null);
  }

  public synchronized List<UserAccountDto> all() {
    return users().stream().map(UserStore::copy).toList();
  }

  public synchronized int count() {
    return users().size();
  }

  /**
   * Inserts or replaces the account with the same id.
   */
  public synchronized void save(UserAccountDto account) {
    List<UserAccountDto> updated = new ArrayList<>(users());
    updated.removeIf(u -> u.id.equals(account.id));
    updated.add(copy(account));
    write(updated);
  }

  public synchronized void delete(String id) {
    List<UserAccountDto> updated = new ArrayList<>(users());
    if (updated.removeIf(u -> u.id.equals(id))) {
      write(updated);
    }
  }

  private void write(List<UserAccountDto> updated) {
    try {
      JsonFiles.write(file(), updated);
      users = updated;
    }
    catch (IOException e) {
      throw new UncheckedIOException("Failed to write " + file(), e);
    }
  }

  private List<UserAccountDto> users() {
    if (users == null) {
      try {
        users = JsonFiles.read(file(), new TypeReference<List<UserAccountDto>>() {}, ArrayList::new);
      }
      catch (IOException e) {
        // don't start with an empty list - the next write would delete all accounts
        throw new UncheckedIOException("Failed to read " + file(), e);
      }
    }
    return users;
  }

  private Path file() {
    return Path.of(todosPath, ".users", "users.json");
  }

  private static UserAccountDto copy(UserAccountDto u) {
    UserAccountDto c = new UserAccountDto();
    c.id = u.id;
    c.email = u.email;
    c.displayName = u.displayName;
    c.passwordHash = u.passwordHash;
    c.emailVerified = u.emailVerified;
    c.created = u.created;
    c.personalWorkspaceId = u.personalWorkspaceId;
    return c;
  }
}
