package net.tfassbender.todo.startup;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import net.tfassbender.todo.auth.AuthMode;
import net.tfassbender.todo.auth.SessionService;
import net.tfassbender.todo.auth.UserStore;
import net.tfassbender.todo.dto.UserAccountDto;
import net.tfassbender.todo.service.SettingsService;
import net.tfassbender.todo.service.TodoService;
import net.tfassbender.todo.storage.AtomicFiles;
import net.tfassbender.todo.workspace.WorkspaceService;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.stream.Stream;

@ApplicationScoped
public class TodoStartupInitializer {

  private static final Logger log = LoggerFactory.getLogger(TodoStartupInitializer.class);

  @ConfigProperty(name = "todos.path")
  String todosPath;

  @ConfigProperty(name = "todos.backup.days", defaultValue = "30")
  int backupDays;

  @ConfigProperty(name = "todo.auth.mode", defaultValue = "none")
  AuthMode authMode;

  @ConfigProperty(name = "todo.auth.password")
  java.util.Optional<String> legacyPassword;

  @ConfigProperty(name = "todo.admin.email")
  java.util.Optional<String> adminEmail;

  @Inject
  SettingsService settingsService;

  @Inject
  WorkspaceService workspaceService;

  @Inject
  UserStore userStore;

  @Inject
  SessionService sessionService;

  void onStartup(@Observes StartupEvent startupEvent) {
    Path todosDir = Paths.get(todosPath);
    createDirectory(todosDir);
    createDirectory(todosDir.resolve(".settings"));

    log.info("Auth mode: {}", authMode.name().toLowerCase());
    if (legacyPassword.filter(p -> !p.isBlank()).isPresent()) {
      log.warn("todo.auth.password is no longer supported and is ignored. Use todo.auth.mode=users to require a login.");
    }
    if (authMode == AuthMode.NONE) {
      removeMissingOpenedFiles(null, WorkspaceService.DEFAULT_ID);
    }
    else {
      if (adminEmail.filter(e -> !e.isBlank()).isEmpty()) {
        log.warn("todo.admin.email is not set: there is no admin, and the todo files in {} belong to nobody", todosPath);
      }
      sessionService.removeExpiredSessions();
      for (UserAccountDto account : userStore.all()) {
        removeMissingOpenedFiles(account.id, account.personalWorkspaceId);
      }
    }

    workspaceService.allWorkspaceDirectories().forEach(dir -> removeOldBackups(dir.resolve(TodoService.BACKUP_DIRECTORY)));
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

  /**
   * Drops opened files that no longer exist from the user's settings.
   */
  private void removeMissingOpenedFiles(String userId, String workspaceId) {
    Path dir = workspaceService.directoryOf(workspaceId);
    settingsService.removeOpenedFilesIf(userId, file -> {
      Path filePath = dir.resolve(file + TodoService.FILE_EXTENSION);
      boolean exists = Files.exists(filePath);
      if (!exists) {
        log.warn("Opened file does not exist: {} - removing it from the settings", filePath.toAbsolutePath());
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
          AtomicFiles.deleteRecursively(dayDir);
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
}
