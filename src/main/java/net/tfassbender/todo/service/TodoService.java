package net.tfassbender.todo.service;

import jakarta.enterprise.context.ApplicationScoped;
import net.tfassbender.todo.analyzer.TodoFileAnalyzer;
import net.tfassbender.todo.dto.TodoFileDto;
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
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

/**
 * File I/O for the todo files of one workspace directory. The caller decides which directory (see
 * WorkspaceService.directoryOf); this service never reads todos.path itself.
 */
@ApplicationScoped
public class TodoService {

  private static final Logger log = LoggerFactory.getLogger(TodoService.class);

  public static final String FILE_EXTENSION = ".todo";
  public static final String BACKUP_DIRECTORY = ".backup";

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
  public void saveTodoFile(Path dir, TodoFileDto todoFileDto) throws IOException {
    synchronized (writeLock) {
      Path path = resolveTodoFile(dir, todoFileDto.filename);
      backupBeforeOverwrite(dir, path);
      AtomicFiles.writeString(path, todoFileDto.content);
      todoFileDto.version = computeVersion(todoFileDto.content);
    }
  }

  /**
   * Replaces the content of an existing file.
   *
   * @param expectedVersion the version the client based its edit on, or null to skip the conflict check
   * @throws VersionConflictException if the file on disk no longer has the expected version
   */
  public TodoFileDto updateTodoFile(Path dir, String filename, String content, String expectedVersion) throws IOException, VersionConflictException {
    synchronized (writeLock) {
      TodoFileDto current = readTodoFile(dir, filename);
      if (expectedVersion != null && !expectedVersion.equals(current.version)) {
        throw new VersionConflictException("The file " + filename + " was changed in the meantime (e.g. on another device).", current.version);
      }

      TodoFileDto updated = new TodoFileDto(filename, content);
      if (!content.equals(current.content)) {
        Path path = resolveTodoFile(dir, filename);
        backupBeforeOverwrite(dir, path);
        AtomicFiles.writeString(path, content);
      }
      updated.version = computeVersion(content);
      return updated;
    }
  }

  /**
   * Deletes a file. Its last state stays in today's backup.
   */
  public void deleteTodoFile(Path dir, String filename) throws IOException {
    synchronized (writeLock) {
      Path path = resolveTodoFile(dir, filename);
      if (!Files.isRegularFile(path)) {
        throw new NoSuchFileException(filename);
      }
      backupBeforeOverwrite(dir, path);
      Files.delete(path);
    }
  }

  /**
   * Copies or moves a file, within a workspace (copy under a new name / rename) or into another one.
   *
   * @throws NoSuchFileException        if the source doesn't exist
   * @throws FileAlreadyExistsException if the target name is taken
   */
  public TodoFileDto transferTodoFile(Path sourceDir, String sourceName, Path targetDir, String targetName, boolean move) throws IOException {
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

  /**
   * Keeps the state of the file as it was before the first change of the day in .backup/yyyy-MM-dd/ of the
   * workspace. Old backup directories are removed at startup by {@code TodoStartupInitializer}.
   */
  private void backupBeforeOverwrite(Path dir, Path path) {
    if (!Files.exists(path)) {
      return;
    }

    Path backupFile = dir.resolve(BACKUP_DIRECTORY).resolve(LocalDate.now().toString()).resolve(path.getFileName());
    if (Files.exists(backupFile)) {
      return;
    }

    try {
      Files.createDirectories(backupFile.getParent());
      Files.copy(path, backupFile);
    }
    catch (IOException e) {
      // a failed backup must not prevent saving
      log.error("Failed to create backup of {}", path, e);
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
