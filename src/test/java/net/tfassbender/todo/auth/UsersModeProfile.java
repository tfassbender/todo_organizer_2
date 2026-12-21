package net.tfassbender.todo.auth;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Auth mode "users" with open registration, on a temp directory that already holds the files and settings of a
 * single-user installation (to test that the admin account takes them over).
 */
public class UsersModeProfile implements QuarkusTestProfile {

  public static final Path TODOS_DIR;

  static {
    try {
      TODOS_DIR = Files.createTempDirectory("todo-users-test").resolve("todos");
      Files.createDirectories(TODOS_DIR.resolve(".settings"));
      Files.writeString(TODOS_DIR.resolve("legacy.todo"), "# legacy\n\nfrom the single-user installation\n");
      Files.writeString(TODOS_DIR.resolve(".settings/todo-settings.json"), "{\"openedFiles\":[\"legacy\"]}");
    }
    catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public Map<String, String> getConfigOverrides() {
    return Map.of( //
            "todos.path", TODOS_DIR.toString(), //
            "todo.auth.mode", "users", //
            "todo.registration.enabled", "true", //
            "todo.admin.email", "Admin@Example.com", //
            "todo.public-url", "https://todo.example.com/");
  }
}
