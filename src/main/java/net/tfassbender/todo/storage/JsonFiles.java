package net.tfassbender.todo.storage;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * Reads and writes the JSON stores (users, sessions, settings, workspaces). Writes are atomic.
 */
public final class JsonFiles {

  private static final ObjectMapper MAPPER = new ObjectMapper() //
          .registerModule(new JavaTimeModule()) //
          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS) //
          .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

  private JsonFiles() {}

  public static <T> T read(Path path, TypeReference<T> type, Supplier<T> defaultValue) throws IOException {
    if (!Files.exists(path)) {
      return defaultValue.get();
    }
    return MAPPER.readValue(path.toFile(), type);
  }

  public static <T> T read(Path path, Class<T> type, Supplier<T> defaultValue) throws IOException {
    if (!Files.exists(path)) {
      return defaultValue.get();
    }
    return MAPPER.readValue(path.toFile(), type);
  }

  public static void write(Path path, Object value) throws IOException {
    AtomicFiles.writeString(path, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(value));
  }
}
