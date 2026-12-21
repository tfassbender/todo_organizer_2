package net.tfassbender.todo.rest;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Points todos.path to a fresh temporary directory, so the tests never touch real todo files.
 */
public class TempTodosDirProfile implements QuarkusTestProfile {

  public static final Path TODOS_DIR;

  static {
    try {
      TODOS_DIR = Files.createTempDirectory("todo-test").resolve("todos");
    }
    catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public Map<String, String> getConfigOverrides() {
    return Map.of("todos.path", TODOS_DIR.toString(), "todo.auth.mode", "none");
  }
}
