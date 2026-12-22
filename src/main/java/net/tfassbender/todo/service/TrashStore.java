package net.tfassbender.todo.service;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.tfassbender.todo.dto.TrashInfoDto;
import net.tfassbender.todo.storage.AtomicFiles;
import net.tfassbender.todo.storage.JsonFiles;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The deleted files of a workspace, in .trash/&lt;id&gt;/: info.json, the content and the history of the file.
 * <p>
 * No locking here: TodoService calls it while it holds its write lock.
 */
@ApplicationScoped
public class TrashStore {

  private static final Logger log = LoggerFactory.getLogger(TrashStore.class);

  public static final String TRASH_DIRECTORY = ".trash";

  private static final Pattern ID_PATTERN = Pattern.compile("[0-9a-f-]{36}");
  private static final String INFO_FILE = "info.json";
  private static final String CONTENT_FILE = "content" + TodoService.FILE_EXTENSION;
  private static final String HISTORY = "history";

  @ConfigProperty(name = "todos.backup.days", defaultValue = "30")
  int keepDays;

  @Inject
  HistoryStore historyStore;

  public int keepDays() {
    return keepDays;
  }

  TrashInfoDto add(Path workspaceDir, Path file, String filename, String userId, Map<String, TrashInfoDto.Position> positions) throws IOException {
    TrashInfoDto info = new TrashInfoDto();
    info.id = UUID.randomUUID().toString();
    info.filename = filename;
    info.deletedAt = Instant.now();
    info.deletedBy = userId;
    info.positions = positions;

    Path dir = trash(workspaceDir).resolve(info.id);
    // the info first: the file must never be in the trash without its name
    JsonFiles.write(dir.resolve(INFO_FILE), info);
    try {
      Files.move(file, dir.resolve(CONTENT_FILE));
    }
    catch (IOException e) {
      AtomicFiles.deleteRecursively(dir);
      throw e;
    }
    try {
      historyStore.moveTo(file, dir.resolve(HISTORY));
    }
    catch (IOException e) {
      log.error("Failed to move the history of {} to the trash", file, e);
    }

    try {
      removeExpired(workspaceDir);
    }
    catch (IOException e) {
      log.error("Failed to remove old files from the trash of {}", workspaceDir, e);
    }
    return info;
  }

  /**
   * Newest first.
   */
  List<TrashInfoDto> list(Path workspaceDir) throws IOException {
    removeExpired(workspaceDir);
    List<TrashInfoDto> result = new ArrayList<>();
    for (Path dir : entries(workspaceDir)) {
      read(dir).ifPresent(result::add);
    }
    result.sort(Comparator.comparing((TrashInfoDto info) -> info.deletedAt).reversed());
    return result;
  }

  Optional<TrashInfoDto> find(Path workspaceDir, String id) throws IOException {
    // the id comes from the request - it must not lead anywhere else
    if (id == null || !ID_PATTERN.matcher(id).matches()) {
      return Optional.empty();
    }
    return read(trash(workspaceDir).resolve(id));
  }

  String content(Path workspaceDir, TrashInfoDto info) throws IOException {
    return Files.readString(trash(workspaceDir).resolve(info.id).resolve(CONTENT_FILE));
  }

  /**
   * @param target a path that doesn't exist yet
   */
  void restore(Path workspaceDir, TrashInfoDto info, Path target) throws IOException {
    Path dir = trash(workspaceDir).resolve(info.id);
    Files.move(dir.resolve(CONTENT_FILE), target);
    try {
      historyStore.moveFrom(dir.resolve(HISTORY), target);
      AtomicFiles.deleteRecursively(dir);
    }
    catch (IOException e) {
      // the file itself is back
      log.error("Failed to restore the history of {}", target, e);
    }
  }

  void removeExpired(Path workspaceDir) throws IOException {
    Instant oldest = Instant.now().minus(Duration.ofDays(keepDays));
    for (Path dir : entries(workspaceDir)) {
      Optional<TrashInfoDto> info = read(dir);
      if (info.isPresent() && info.get().deletedAt.isBefore(oldest)) {
        AtomicFiles.deleteRecursively(dir);
        log.info("Removed {} from the trash for good", info.get().id);
      }
    }
  }

  private static Optional<TrashInfoDto> read(Path dir) throws IOException {
    if (!Files.isRegularFile(dir.resolve(CONTENT_FILE))) {
      return Optional.empty();
    }
    return Optional.ofNullable(JsonFiles.read(dir.resolve(INFO_FILE), TrashInfoDto.class, () -> null));
  }

  private static List<Path> entries(Path workspaceDir) throws IOException {
    Path trash = trash(workspaceDir);
    if (!Files.isDirectory(trash)) {
      return List.of();
    }
    try (var list = Files.list(trash)) {
      return list.filter(Files::isDirectory).toList();
    }
  }

  private static Path trash(Path workspaceDir) {
    return workspaceDir.resolve(TRASH_DIRECTORY);
  }
}
