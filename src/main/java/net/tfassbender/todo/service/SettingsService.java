package net.tfassbender.todo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import net.tfassbender.todo.dto.TodoSettingsDto;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;

/**
 * Holds the settings in memory and writes them back on every change.
 * <p>
 * All access goes through synchronized methods, because requests are handled concurrently. Callers never get the
 * internal list, only copies.
 */
@ApplicationScoped
public class SettingsService {

  private static final Logger log = LoggerFactory.getLogger(SettingsService.class);

  private static final String SETTINGS_FILE = ".settings/todo-settings.json";

  @ConfigProperty(name = "todos.path")
  String todosPath;

  private final ObjectMapper objectMapper = new ObjectMapper();

  private TodoSettingsDto settings;

  public synchronized List<String> getOpenedFiles() {
    return List.copyOf(settings().openedFiles);
  }

  /**
   * Adds the file to the end of the opened files, unless it is already open.
   */
  public synchronized void openFile(String filename) {
    if (!settings().openedFiles.contains(filename)) {
      settings().openedFiles.add(filename);
      saveSettings();
    }
  }

  public synchronized void closeFile(String filename) {
    if (settings().openedFiles.remove(filename)) {
      saveSettings();
    }
  }

  /**
   * Replaces the opened files with the given order (duplicates are dropped).
   */
  public synchronized void setOpenedFiles(List<String> filenames) {
    settings().openedFiles = new ArrayList<>(new LinkedHashSet<>(filenames));
    saveSettings();
  }

  public synchronized void removeOpenedFilesIf(Predicate<String> filter) {
    // also drop duplicates that older versions could write
    List<String> cleaned = new ArrayList<>(new LinkedHashSet<>(settings().openedFiles));
    cleaned.removeIf(filter);
    settings().openedFiles = cleaned;
    saveSettings();
  }

  private TodoSettingsDto settings() {
    if (settings == null) {
      settings = loadSettings();
      if (settings.openedFiles == null) {
        settings.openedFiles = new ArrayList<>();
      }
    }
    return settings;
  }

  private TodoSettingsDto loadSettings() {
    File settingsFile = new File(todosPath, SETTINGS_FILE);

    if (settingsFile.exists()) {
      try {
        return objectMapper.readValue(settingsFile, TodoSettingsDto.class);
      }
      catch (Exception e) {
        log.error("Failed to load settings from {}", settingsFile.getAbsolutePath(), e);
      }
    }

    return new TodoSettingsDto();
  }

  private void saveSettings() {
    Path settingsFile = Path.of(todosPath, SETTINGS_FILE);

    try {
      Path tempFile = Files.createTempFile(settingsFile.getParent(), "todo-settings", ".tmp");
      try {
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(tempFile.toFile(), settings);
        try {
          Files.move(tempFile, settingsFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        catch (AtomicMoveNotSupportedException e) {
          Files.move(tempFile, settingsFile, StandardCopyOption.REPLACE_EXISTING);
        }
      }
      finally {
        Files.deleteIfExists(tempFile);
      }
      log.debug("Settings saved to {}", settingsFile.toAbsolutePath());
    }
    catch (Exception e) {
      log.error("Failed to save settings to {}", settingsFile.toAbsolutePath(), e);
    }
  }
}
