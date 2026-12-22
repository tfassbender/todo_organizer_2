package net.tfassbender.todo.service;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.tfassbender.todo.analyzer.TodoFileAnalyzer;
import net.tfassbender.todo.dto.FileHistoryDto;
import net.tfassbender.todo.dto.TodoFileDto;
import net.tfassbender.todo.dto.TrashInfoDto;
import net.tfassbender.todo.exception.InvalidFilenameException;
import net.tfassbender.todo.exception.VersionConflictException;
import net.tfassbender.todo.storage.AtomicFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * File I/O for the todo files of one workspace directory. The caller decides which directory (see
 * WorkspaceService.directoryOf); this service never reads todos.path itself.
 */
@ApplicationScoped
public class TodoService {

  private static final Logger log = LoggerFactory.getLogger(TodoService.class);

  public static final String FILE_EXTENSION = ".todo";
  /**
   * Daily backups of former versions of the application. They are replaced by the history and the trash, and only
   * removed when they get old.
   */
  public static final String BACKUP_DIRECTORY = ".backup";

  @Inject
  HistoryStore historyStore;

  @Inject
  TrashStore trashStore;

  /**
   * Guards the read-compare-write sequence of a save, so two concurrent saves can't both pass the version check.
   */
  private final Object writeLock = new Object();

  public List<TodoFileDto> listTodoFiles(Path dir) throws IOException {
    return listTodoFilenames(dir).stream() //
            .map(filename -> {
              try {
                return readTodoFile(dir, filename);
              }
              catch (IOException e) {
                throw new RuntimeException("Failed to read todo file: " + filename, e);
              }
            }) //
            .map(TodoFileAnalyzer::addIcon) //
            .toList();
  }

  /**
   * Lists the todo files without reading their content (content, icon and version stay null).
   */
  public List<TodoFileDto> listTodoFilesWithoutContent(Path dir) throws IOException {
    return listTodoFilenames(dir).stream().map(filename -> new TodoFileDto(filename, null)).toList();
  }

  private List<String> listTodoFilenames(Path dir) throws IOException {
    if (!Files.isDirectory(dir)) {
      throw new IOException("Workspace directory not found");
    }

    try (Stream<Path> files = Files.list(dir)) {
      return files.filter(Files::isRegularFile) //
              .map(p -> p.getFileName().toString()) //
              .filter(name -> name.toLowerCase().endsWith(FILE_EXTENSION)) //
              .map(name -> name.substring(0, name.length() - FILE_EXTENSION.length())) //
              .sorted() //
              .toList();
    }
  }

  public TodoFileDto readTodoFile(Path dir, String filename) throws IOException {
    Path path = resolveTodoFile(dir, filename);

    if (!Files.exists(path) || !Files.isRegularFile(path)) {
      throw new NoSuchFileException(filename);
    }

    TodoFileDto dto = new TodoFileDto(filename, Files.readString(path));
    dto.version = computeVersion(dto.content);
    return dto;
  }

  /**
   * Writes the file unconditionally (used to create new files).
   */
  public void saveTodoFile(Path dir, TodoFileDto todoFileDto, String userId) throws IOException {
    synchronized (writeLock) {
      Path path = resolveTodoFile(dir, todoFileDto.filename);
      boolean exists = Files.exists(path);
      if (exists) {
        keepVersion(path, Files.readString(path), userId);
      }
      AtomicFiles.writeString(path, todoFileDto.content);
      if (!exists) {
        startHistory(path, userId);
      }
      todoFileDto.version = computeVersion(todoFileDto.content);
    }
  }

  /**
   * Replaces the content of an existing file.
   *
   * @param userId          who changes it, for the history (null in auth mode "none")
   * @param expectedVersion the version the client based its edit on, or null to skip the conflict check
   * @throws VersionConflictException if the file on disk no longer has the expected version
   */
  public TodoFileDto updateTodoFile(Path dir, String filename, String content, String expectedVersion, String userId) throws IOException, VersionConflictException {
    synchronized (writeLock) {
      TodoFileDto current = readTodoFile(dir, filename);
      if (expectedVersion != null && !expectedVersion.equals(current.version)) {
        throw new VersionConflictException("The file " + filename + " was changed in the meantime (e.g. on another device).", current.version);
      }

      TodoFileDto updated = new TodoFileDto(filename, content);
      if (!content.equals(current.content)) {
        Path path = resolveTodoFile(dir, filename);
        keepVersion(path, current.content, userId);
        AtomicFiles.writeString(path, content);
      }
      updated.version = computeVersion(content);
      return updated;
    }
  }

  /**
   * Moves a file to the trash of its workspace, with its history.
   *
   * @param positions where it was in the members' lists, kept for restoring it
   */
  public TrashInfoDto deleteTodoFile(Path dir, String filename, String userId, Map<String, TrashInfoDto.Position> positions) throws IOException {
    synchronized (writeLock) {
      return trashStore.add(dir, existing(dir, filename), filename, userId, positions);
    }
  }

  /**
   * Copies or moves a file, within a workspace (copy under a new name / rename) or into another one.
   *
   * A moved file takes its history along, a copy starts without one.
   *
   * @throws NoSuchFileException        if the source doesn't exist
   * @throws FileAlreadyExistsException if the target name is taken
   */
  public TodoFileDto transferTodoFile(Path sourceDir, String sourceName, Path targetDir, String targetName, boolean move, String userId) throws IOException {
    synchronized (writeLock) {
      Path source = resolveTodoFile(sourceDir, sourceName);
      Path target = resolveTodoFile(targetDir, targetName);
      if (!Files.isRegularFile(source)) {
        throw new NoSuchFileException(sourceName);
      }
      // a rename that only changes the case is the same file on Windows and macOS - that's allowed
      if (Files.exists(target) && !(move && Files.isSameFile(source, target))) {
        throw new FileAlreadyExistsException(targetName);
      }

      if (move && Files.exists(target)) {
        // only the case changes: Files.move would do nothing on Windows, so go through a temporary name
        Path temp = targetDir.resolve("." + target.getFileName() + ".rename.tmp");
        Files.move(source, temp);
        Files.move(temp, target);
      }
      else if (move) {
        Files.move(source, target);
      }
      else {
        Files.copy(source, target);
        startHistory(target, userId);
      }
      if (move) {
        try {
          historyStore.move(source, target);
        }
        catch (IOException e) {
          log.error("Failed to move the history of {} to {}", source, target, e);
        }
      }
      return readTodoFile(targetDir, targetName);
    }
  }

  public boolean todoFileExists(Path dir, String filename) {
    Path path = resolveTodoFile(dir, filename);
    return Files.exists(path) && Files.isRegularFile(path);
  }

  /**
   * Resolves the path of a todo file and makes sure it is a plain file directly inside the workspace directory.
   *
   * @throws InvalidFilenameException if the filename is empty, contains path separators or control characters, or
   *                                  would point outside the directory
   */
  public Path resolveTodoFile(Path dir, String filename) {
    validateFilename(filename);

    Path workspaceDir = dir.toAbsolutePath().normalize();
    Path path;
    try {
      path = workspaceDir.resolve(filename + FILE_EXTENSION).normalize();
    }
    catch (InvalidPathException e) {
      // e.g. characters that the file system doesn't allow, like '?' or ':' on Windows
      throw new InvalidFilenameException("Invalid filename: " + filename);
    }
    if (!path.startsWith(workspaceDir) || !workspaceDir.equals(path.getParent())) {
      throw new InvalidFilenameException("Invalid filename: " + filename);
    }
    return path;
  }

  public static void validateFilename(String filename) {
    if (filename == null || filename.isBlank()) {
      throw new InvalidFilenameException("Filename must not be empty");
    }
    if (filename.equals(".") || filename.equals("..")) {
      throw new InvalidFilenameException("Invalid filename: " + filename);
    }
    for (int i = 0; i < filename.length(); i++) {
      char c = filename.charAt(i);
      if (c == '/' || c == '\\' || Character.isISOControl(c)) {
        throw new InvalidFilenameException("Filename must not contain '/', '\\' or control characters: " + filename);
      }
    }
  }

  // --- history ---

  /**
   * The earlier versions of a file, newest first, without content.
   */
  public List<FileHistoryDto.Version> listVersions(Path dir, String filename) throws IOException {
    synchronized (writeLock) {
      List<FileHistoryDto.Version> versions = new ArrayList<>(historyStore.versions(existing(dir, filename)));
      Collections.reverse(versions);
      return versions;
    }
  }

  /**
   * @throws NoSuchFileException if the file or the version doesn't exist
   */
  public String readVersion(Path dir, String filename, String versionId) throws IOException {
    synchronized (writeLock) {
      return historyStore.content(existing(dir, filename), versionId).orElseThrow(() -> new NoSuchFileException(versionId));
    }
  }

  /**
   * Replaces the content with an earlier version. The current content becomes a version first, so this can be undone.
   */
  public TodoFileDto restoreVersion(Path dir, String filename, String versionId, String userId) throws IOException {
    synchronized (writeLock) {
      Path path = existing(dir, filename);
      TodoFileDto restored = new TodoFileDto(filename, readVersion(dir, filename, versionId));
      restored.version = computeVersion(restored.content);
      String current = Files.readString(path);
      if (!restored.content.equals(current)) {
        // unlike for a save, a failure here must stop the restore
        historyStore.beforeChange(path, current, userId, true);
        AtomicFiles.writeString(path, restored.content);
      }
      return restored;
    }
  }

  // --- trash ---

  /**
   * Newest first.
   */
  public List<TrashInfoDto> listTrash(Path dir) throws IOException {
    synchronized (writeLock) {
      return trashStore.list(dir);
    }
  }

  public TrashInfoDto findTrashed(Path dir, String id) throws IOException {
    return trashStore.find(dir, id).orElseThrow(() -> new NoSuchFileException(id));
  }

  public String readTrashed(Path dir, TrashInfoDto info) throws IOException {
    return trashStore.content(dir, info);
  }

  /**
   * Puts a deleted file back, with its history. If its name is taken by now, it gets another one.
   */
  public TodoFileDto restoreTrashed(Path dir, String id) throws IOException {
    synchronized (writeLock) {
      TrashInfoDto info = findTrashed(dir, id);
      String filename = info.filename;
      for (int i = 1; Files.exists(resolveTodoFile(dir, filename)); i++) {
        filename = info.filename + (i == 1 ? " (restored)" : " (restored " + i + ")");
      }
      trashStore.restore(dir, info, resolveTodoFile(dir, filename));
      return readTodoFile(dir, filename);
    }
  }

  /**
   * Removes old versions and deleted files whose time is up. Also happens while the application is used, but not for
   * workspaces nobody touches.
   */
  public void removeExpired(Path dir) throws IOException {
    synchronized (writeLock) {
      historyStore.removeExpired(dir);
      trashStore.removeExpired(dir);
    }
  }

  private Path existing(Path dir, String filename) throws NoSuchFileException {
    Path path = resolveTodoFile(dir, filename);
    if (!Files.isRegularFile(path)) {
      throw new NoSuchFileException(filename);
    }
    return path;
  }

  private void startHistory(Path path, String userId) {
    try {
      historyStore.start(path, userId);
    }
    catch (IOException e) {
      log.error("Failed to start the history of {}", path, e);
    }
  }

  private void keepVersion(Path path, String content, String userId) {
    try {
      historyStore.beforeChange(path, content, userId, false);
    }
    catch (IOException e) {
      // a problem with the history must not prevent saving
      log.error("Failed to keep a version of {}", path, e);
    }
  }

  public static String computeVersion(String content) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash, 0, 16);
    }
    catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }
}
