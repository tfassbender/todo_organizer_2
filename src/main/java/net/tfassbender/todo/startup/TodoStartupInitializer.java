package net.tfassbender.todo.startup;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import net.tfassbender.todo.service.SettingsService;
import net.tfassbender.todo.service.TodoService;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

@ApplicationScoped
public class TodoStartupInitializer {

  private static final Logger log = LoggerFactory.getLogger(TodoStartupInitializer.class);

  @ConfigProperty(name = "todos.path")
  String todosPath;

  @ConfigProperty(name = "todos.backup.days", defaultValue = "30")
  int backupDays;

  @Inject
  SettingsService settingsService;

  void onStartup(@Observes StartupEvent startupEvent) {
    Path todosDir = Paths.get(todosPath);
    Path todosSettingsDir = todosDir.resolve(".settings");

    createDirectory(todosDir);
    createDirectory(todosSettingsDir);
    initAndValidateSettings();
    removeOldBackups(todosDir.resolve(TodoService.BACKUP_DIRECTORY));
  }

  private void createDirectory(Path directory) {
    try {
      if (Files.notExists(directory)) {
        Files.createDirectories(directory);
        log.info("Created directory at: {}", directory.toAbsolutePath());
      }
      else {
        log.info("Directory already exists: {}", directory.toAbsolutePath());
      }
    }
    catch (IOException e) {
      log.error("Failed to create directory: {}", e.getMessage());
    }
  }

  private void initAndValidateSettings() {
    // for each opened file, check if it exists (and if not, remove it from the list)
    settingsService.removeOpenedFilesIf(file -> {
      Path filePath = Paths.get(todosPath, file + TodoService.FILE_EXTENSION);
      boolean exists = Files.exists(filePath);
      if (!exists) {
        log.warn("Opened file does not exist: {} - removing it from settings file", filePath.toAbsolutePath());
      }
      return !exists;
    });
  }

  /**
   * Deletes the daily backup directories (.backup/yyyy-MM-dd) that are older than todos.backup.days.
   */
  private void removeOldBackups(Path backupDir) {
    if (!Files.isDirectory(backupDir)) {
      return;
    }

    LocalDate oldestToKeep = LocalDate.now().minusDays(backupDays);
    try (Stream<Path> dayDirs = Files.list(backupDir)) {
      for (Path dayDir : dayDirs.filter(Files::isDirectory).toList()) {
        if (isOlderThan(dayDir, oldestToKeep)) {
          deleteRecursively(dayDir);
          log.info("Removed old backup: {}", dayDir);
        }
      }
    }
    catch (IOException e) {
      log.error("Failed to remove old backups in {}", backupDir, e);
    }
  }

  private static boolean isOlderThan(Path dayDir, LocalDate date) {
    try {
      return LocalDate.parse(dayDir.getFileName().toString()).isBefore(date);
    }
    catch (DateTimeParseException e) {
      return false; // not a backup directory - leave it alone
    }
  }

  private static void deleteRecursively(Path dir) throws IOException {
    List<Path> paths;
    try (Stream<Path> walk = Files.walk(dir)) {
      paths = walk.sorted(Comparator.reverseOrder()).toList();
    }
    for (Path path : paths) {
      Files.delete(path);
    }
  }
}
