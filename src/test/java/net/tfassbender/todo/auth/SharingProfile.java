package net.tfassbender.todo.auth;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.Map;

/**
 * Auth mode "users" with open registration, on its own empty temp directory.
 */
public class SharingProfile implements QuarkusTestProfile {

  @Override
  public Map<String, String> getConfigOverrides() {
    try {
      return Map.of( //
              "todos.path", Files.createTempDirectory("todo-sharing-test").toString(), //
              "todo.auth.mode", "users", //
              "todo.registration.enabled", "true", //
              "todo.admin.email", "admin@example.com");
    }
    catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
