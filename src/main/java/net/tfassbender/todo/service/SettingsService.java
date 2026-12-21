package net.tfassbender.todo.service;

import jakarta.enterprise.context.ApplicationScoped;
import net.tfassbender.todo.dto.TodoSettingsDto;
import net.tfassbender.todo.storage.AtomicFiles;
import net.tfassbender.todo.storage.JsonFiles;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Holds each user's settings in memory and writes them back on every change.
 * <p>
 * The user id is null for the implicit user of auth mode "none", whose settings stay in
 * .settings/todo-settings.json. In mode "users" they are in users/&lt;userId&gt;/settings.json.
 * <p>
 * All access goes through synchronized methods, because requests are handled concurrently. Callers never get the
 * internal list, only copies.
 */
@ApplicationScoped
public class SettingsService {

  private static final Logger log = LoggerFactory.getLogger(SettingsService.class);

  private static final String DEFAULT_SETTINGS_FILE = ".settings/todo-settings.json";

  @ConfigProperty(name = "todos.path")
  String todosPath;

  /**
   * By user id; the key "" stands for the implicit user (null).
   */
  private final Map<String, TodoSettingsDto> settingsByUser = new HashMap<>();

  public synchronized List<String> getOpenedFiles(String userId) {
    return List.copyOf(settings(userId).openedFiles);
  }

  /**
   * Adds the file to the end of the opened files, unless it is already open.
   */
  public synchronized void openFile(String userId, String filename) {
    TodoSettingsDto settings = settings(userId);
    if (!settings.openedFiles.contains(filename)) {
      settings.openedFiles.add(filename);
      saveSettings(userId);
    }
  }

  public synchronized void closeFile(String userId, String filename) {
    if (settings(userId).openedFiles.remove(filename)) {
      saveSettings(userId);
    }
  }

  /**
   * Replaces the opened files with the given order (duplicates are dropped).
   */
  public synchronized void setOpenedFiles(String userId, List<String> filenames) {
    settings(userId).openedFiles = new ArrayList<>(new LinkedHashSet<>(filenames));
    saveSettings(userId);
  }

  public synchronized void removeOpenedFilesIf(String userId, Predicate<String> filter) {
    TodoSettingsDto settings = settings(userId);
    // also drop duplicates that older versions could write
    List<String> cleaned = new ArrayList<>(new LinkedHashSet<>(settings.openedFiles));
    cleaned.removeIf(filter);
    if (!cleaned.equals(settings.openedFiles)) {
      settings.openedFiles = cleaned;
      saveSettings(userId);
    }
  }

  /**
   * Copies the settings of the implicit user (auth mode "none") to an account, when that account takes over the
   * default workspace.
   */
  public synchronized void migrateDefaultSettingsTo(String userId) {
    TodoSettingsDto defaults = settings(null);
    TodoSettingsDto migrated = new TodoSettingsDto();
    migrated.openedFiles = new ArrayList<>(defaults.openedFiles);
    settingsByUser.put(userId, migrated);
    saveSettings(userId);
  }

  public synchronized void deleteSettingsOf(String userId) {
    settingsByUser.remove(userId);
    try {
      AtomicFiles.deleteRecursively(file(userId).getParent());
    }
    catch (IOException e) {
      log.error("Failed to delete the settings of user {}", userId, e);
    }
  }

  private TodoSettingsDto settings(String userId) {
    return settingsByUser.computeIfAbsent(key(userId), k -> {
      TodoSettingsDto settings = loadSettings(userId);
      if (settings.openedFiles == null) {
        settings.openedFiles = new ArrayList<>();
      }
      return settings;
    });
  }

  private TodoSettingsDto loadSettings(String userId) {
    Path file = file(userId);
    try {
      return JsonFiles.read(file, TodoSettingsDto.class, TodoSettingsDto::new);
    }
    catch (IOException e) {
      log.error("Failed to load settings from {}", file.toAbsolutePath(), e);
      return new TodoSettingsDto();
    }
  }

  private void saveSettings(String userId) {
    Path file = file(userId);
    try {
      JsonFiles.write(file, settingsByUser.get(key(userId)));
      log.debug("Settings saved to {}", file.toAbsolutePath());
    }
    catch (IOException e) {
      log.error("Failed to save settings to {}", file.toAbsolutePath(), e);
    }
  }

  private Path file(String userId) {
    if (userId == null) {
      return Path.of(todosPath, DEFAULT_SETTINGS_FILE);
    }
    // user ids are UUIDs created by the server, never input from a request
    return Path.of(todosPath, "users", userId, "settings.json");
  }

  private static String key(String userId) {
    return userId == null ? "" : userId;
  }
}
