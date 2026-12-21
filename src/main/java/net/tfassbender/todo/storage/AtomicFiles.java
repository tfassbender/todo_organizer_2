package net.tfassbender.todo.storage;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * File helpers shared by all stores. Writes go to a temp file first and are then moved over the target, so a crash
 * can't leave a truncated file behind.
 */
public final class AtomicFiles {

  private AtomicFiles() {}

  public static void writeString(Path path, String content) throws IOException {
    Files.createDirectories(path.getParent());
    // the temp file starts with a dot and ends with .tmp, so it never shows up as a todo file
    Path tempFile = Files.createTempFile(path.getParent(), "." + path.getFileName(), ".tmp");
    try {
      Files.writeString(tempFile, content);
      try {
        Files.move(tempFile, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      }
      catch (AtomicMoveNotSupportedException e) {
        Files.move(tempFile, path, StandardCopyOption.REPLACE_EXISTING);
      }
    }
    finally {
      Files.deleteIfExists(tempFile);
    }
  }

  public static void deleteRecursively(Path dir) throws IOException {
    if (!Files.exists(dir)) {
      return;
    }
    List<Path> paths;
    try (Stream<Path> walk = Files.walk(dir)) {
      paths = walk.sorted(Comparator.reverseOrder()).toList();
    }
    for (Path path : paths) {
      Files.delete(path);
    }
  }
}
