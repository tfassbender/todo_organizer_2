package net.tfassbender.todo.service;

import jakarta.enterprise.context.ApplicationScoped;
import net.tfassbender.todo.analyzer.TodoFileAnalyzer;
import net.tfassbender.todo.dto.TodoFileDto;
import net.tfassbender.todo.exception.InvalidFilenameException;
import net.tfassbender.todo.exception.VersionConflictException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

@ApplicationScoped
public class TodoService {

  private static final Logger log = LoggerFactory.getLogger(TodoService.class);

  public static final String FILE_EXTENSION = ".todo";
  public static final String BACKUP_DIRECTORY = ".backup";

  @ConfigProperty(name = "todos.path")
  String todosPath;

  /**
   * Guards the read-compare-write sequence of a save, so two concurrent saves can't both pass the version check.
   */
  private final Object writeLock = new Object();

  public List<TodoFileDto> listTodoFiles() throws IOException {
    return listTodoFilenames().stream() //
            .map(filename -> {
              try {
                return readTodoFile(filename);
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
  public List<TodoFileDto> listTodoFilesWithoutContent() throws IOException {
    return listTodoFilenames().stream().map(filename -> new TodoFileDto(filename, null)).toList();
  }

  private List<String> listTodoFilenames() throws IOException {
    Path path = todosDirectory();

    if (!Files.exists(path) || !Files.isDirectory(path)) {
      throw new IOException("Invalid todos path: " + path);
    }

    try (Stream<Path> files = Files.list(path)) {
      return files.filter(Files::isRegularFile) //
              .map(p -> p.getFileName().toString()) //
              .filter(name -> name.toLowerCase().endsWith(FILE_EXTENSION)) //
              .map(name -> name.substring(0, name.length() - FILE_EXTENSION.length())) //
              .sorted() //
              .toList();
    }
  }

  public TodoFileDto readTodoFile(String filename) throws IOException {
    Path path = resolveTodoFile(filename);

    if (!Files.exists(path) || !Files.isRegularFile(path)) {
      throw new IOException("File not found: " + filename);
    }

    TodoFileDto dto = new TodoFileDto(filename, Files.readString(path));
    dto.version = computeVersion(dto.content);
    return dto;
  }

  /**
   * Writes the file unconditionally (used to create new files).
   */
  public void saveTodoFile(TodoFileDto todoFileDto) throws IOException {
    synchronized (writeLock) {
      Path path = resolveTodoFile(todoFileDto.filename);
      backupBeforeOverwrite(path);
      writeAtomically(path, todoFileDto.content);
      todoFileDto.version = computeVersion(todoFileDto.content);
    }
  }

  /**
   * Replaces the content of an existing file.
   *
   * @param expectedVersion the version the client based its edit on, or null to skip the conflict check
   * @throws VersionConflictException if the file on disk no longer has the expected version
   */
  public TodoFileDto updateTodoFile(String filename, String content, String expectedVersion) throws IOException, VersionConflictException {
    synchronized (writeLock) {
      TodoFileDto current = readTodoFile(filename);
      if (expectedVersion != null && !expectedVersion.equals(current.version)) {
        throw new VersionConflictException("The file " + filename + " was changed in the meantime (e.g. on another device).", current.version);
      }

      TodoFileDto updated = new TodoFileDto(filename, content);
      if (!content.equals(current.content)) {
        Path path = resolveTodoFile(filename);
        backupBeforeOverwrite(path);
        writeAtomically(path, content);
      }
      updated.version = computeVersion(content);
      return updated;
    }
  }

  public boolean todoFileExists(String filename) {
    Path path = resolveTodoFile(filename);
    return Files.exists(path) && Files.isRegularFile(path);
  }

  /**
   * Resolves the path of a todo file and makes sure it is a plain file directly inside the todos directory.
   *
   * @throws InvalidFilenameException if the filename is empty, contains path separators or control characters, or
   *                                  would point outside the todos directory
   */
  public Path resolveTodoFile(String filename) {
    validateFilename(filename);

    Path todosDir = todosDirectory();
    Path path;
    try {
      path = todosDir.resolve(filename + FILE_EXTENSION).normalize();
    }
    catch (InvalidPathException e) {
      // e.g. characters that the file system doesn't allow, like '?' or ':' on Windows
      throw new InvalidFilenameException("Invalid filename: " + filename);
    }
    if (!path.startsWith(todosDir) || !todosDir.equals(path.getParent())) {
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

  private Path todosDirectory() {
    return Paths.get(todosPath).toAbsolutePath().normalize();
  }

  /**
   * Writes to a temporary file first and moves it over the target, so a crash can't leave a truncated file behind.
   */
  private static void writeAtomically(Path path, String content) throws IOException {
    // the temp file starts with a dot and doesn't end with .todo, so it never shows up in the file list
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

  /**
   * Keeps the state of the file as it was before the first change of the day in .backup/yyyy-MM-dd/.
   * Old backup directories are removed at startup by {@code TodoStartupInitializer}.
   */
  private void backupBeforeOverwrite(Path path) {
    if (!Files.exists(path)) {
      return;
    }

    Path backupFile = todosDirectory().resolve(BACKUP_DIRECTORY).resolve(LocalDate.now().toString()).resolve(path.getFileName());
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
