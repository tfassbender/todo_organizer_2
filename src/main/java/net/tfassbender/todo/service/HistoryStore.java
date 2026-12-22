package net.tfassbender.todo.service;

import jakarta.enterprise.context.ApplicationScoped;
import net.tfassbender.todo.dto.FileHistoryDto;
import net.tfassbender.todo.storage.AtomicFiles;
import net.tfassbender.todo.storage.JsonFiles;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Earlier versions of the todo files, in .history/&lt;file&gt;.todo/ of the workspace: history.json and one file per version.
 * <p>
 * The editors save every few hundred milliseconds, so not every save becomes a version. The old content is kept when
 * an editing session begins: after a pause, when another user goes on, or after an hour without a pause.
 * <p>
 * No locking here: TodoService calls it while it holds its write lock.
 */
@ApplicationScoped
public class HistoryStore {

  public static final String HISTORY_DIRECTORY = ".history";

  private static final String META_FILE = "history.json";
  private static final Duration SESSION_PAUSE = Duration.ofMinutes(10);
  private static final Duration SESSION_MAX = Duration.ofHours(1);

  @ConfigProperty(name = "todos.backup.days", defaultValue = "30")
  int keepDays;

  /**
   * Begins the history of a new file, so its creator's first edits don't produce a version.
   */
  void start(Path file, String userId) throws IOException {
    FileHistoryDto history = read(directoryOf(file));
    history.lastEditBy = userId;
    history.sessionStart = Instant.now();
    write(directoryOf(file), history);
  }

  /**
   * Call this before a file is overwritten. Keeps its content as a version if a new editing session begins.
   *
   * @param always keep it in any case (before an old version is restored)
   */
  void beforeChange(Path file, String content, String userId, boolean always) throws IOException {
    Path dir = directoryOf(file);
    FileHistoryDto history = read(dir);
    Instant now = Instant.now();
    Instant lastEdit = Files.getLastModifiedTime(file).toInstant();

    boolean sameSession = history.sessionStart != null //
            && Objects.equals(history.lastEditBy, userId) //
            && lastEdit.plus(SESSION_PAUSE).isAfter(now) //
            && history.sessionStart.plus(SESSION_MAX).isAfter(now);
    if (sameSession && !always) {
      return;
    }

    if (!content.equals(newestContent(dir, history))) {
      FileHistoryDto.Version version = new FileHistoryDto.Version();
      version.id = newId(dir, now);
      version.savedAt = lastEdit;
      version.userId = history.lastEditBy;
      version.replacedAt = now;
      AtomicFiles.writeString(contentFile(dir, version), content);
      history.versions.add(version);
    }
    history.lastEditBy = userId;
    history.sessionStart = now;
    removeExpired(dir, history);
    write(dir, history);
  }

  /**
   * The versions of a file, oldest first.
   */
  List<FileHistoryDto.Version> versions(Path file) throws IOException {
    Path dir = directoryOf(file);
    FileHistoryDto history = read(dir);
    if (removeExpired(dir, history)) {
      write(dir, history);
    }
    return history.versions;
  }

  Optional<String> content(Path file, String versionId) throws IOException {
    // only ids from the list lead to a file, never the one from the request
    for (FileHistoryDto.Version version : versions(file)) {
      if (version.id.equals(versionId)) {
        return Optional.of(Files.readString(contentFile(directoryOf(file), version)));
      }
    }
    return Optional.empty();
  }

  /**
   * Takes the history along when a file is renamed or moved. A history left at the target belongs to a file that was
   * removed outside the application.
   */
  void move(Path sourceFile, Path targetFile) throws IOException {
    moveDirectory(directoryOf(sourceFile), directoryOf(targetFile));
  }

  void moveTo(Path sourceFile, Path targetDir) throws IOException {
    moveDirectory(directoryOf(sourceFile), targetDir);
  }

  void moveFrom(Path sourceDir, Path targetFile) throws IOException {
    moveDirectory(sourceDir, directoryOf(targetFile));
  }

  private static void moveDirectory(Path source, Path target) throws IOException {
    if (!Files.isDirectory(source)) {
      return;
    }
    if (Files.exists(target)) {
      if (Files.isSameFile(source, target)) {
        // only the case changes: go through a temporary name, like the todo file
        Path temp = source.resolveSibling("." + source.getFileName() + ".rename.tmp");
        Files.move(source, temp);
        source = temp;
      }
      else {
        AtomicFiles.deleteRecursively(target);
      }
    }
    Files.createDirectories(target.getParent());
    Files.move(source, target);
  }

  /**
   * Removes the expired versions of all files of a workspace.
   */
  void removeExpired(Path workspaceDir) throws IOException {
    Path historyDir = workspaceDir.resolve(HISTORY_DIRECTORY);
    if (!Files.isDirectory(historyDir)) {
      return;
    }
    List<Path> dirs;
    try (var list = Files.list(historyDir)) {
      dirs = list.filter(Files::isDirectory).toList();
    }
    for (Path dir : dirs) {
      FileHistoryDto history = read(dir);
      if (removeExpired(dir, history)) {
        write(dir, history);
      }
    }
  }

  private boolean removeExpired(Path dir, FileHistoryDto history) throws IOException {
    Instant oldest = Instant.now().minus(Duration.ofDays(keepDays));
    boolean changed = false;
    for (Iterator<FileHistoryDto.Version> it = history.versions.iterator(); it.hasNext(); ) {
      FileHistoryDto.Version version = it.next();
      if (version.replacedAt.isBefore(oldest)) {
        Files.deleteIfExists(contentFile(dir, version));
        it.remove();
        changed = true;
      }
    }
    return changed;
  }

  private static String newestContent(Path dir, FileHistoryDto history) throws IOException {
    if (history.versions.isEmpty()) {
      return null;
    }
    Path file = contentFile(dir, history.versions.get(history.versions.size() - 1));
    return Files.exists(file) ? Files.readString(file) : null;
  }

  private static String newId(Path dir, Instant now) {
    long id = now.toEpochMilli();
    while (Files.exists(dir.resolve(id + TodoService.FILE_EXTENSION))) {
      id++;
    }
    return String.valueOf(id);
  }

  private static Path contentFile(Path dir, FileHistoryDto.Version version) {
    return dir.resolve(version.id + TodoService.FILE_EXTENSION);
  }

  /**
   * @param file the todo file, from TodoService.resolveTodoFile()
   */
  private static Path directoryOf(Path file) {
    return file.resolveSibling(HISTORY_DIRECTORY).resolve(file.getFileName());
  }

  private static FileHistoryDto read(Path dir) throws IOException {
    return JsonFiles.read(dir.resolve(META_FILE), FileHistoryDto.class, FileHistoryDto::new);
  }

  private static void write(Path dir, FileHistoryDto history) throws IOException {
    JsonFiles.write(dir.resolve(META_FILE), history);
  }
}
