package net.tfassbender.todo.service;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.tfassbender.todo.auth.UserStore;
import net.tfassbender.todo.dto.TodoFileDto;
import net.tfassbender.todo.dto.TodoSettingsDto;
import net.tfassbender.todo.dto.TrashInfoDto;
import net.tfassbender.todo.storage.AtomicFiles;
import net.tfassbender.todo.storage.JsonFiles;
import net.tfassbender.todo.workspace.WorkspaceService;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Each user's view settings (hidden files and workspaces, file order), cached in memory and written back on every
 * change.
 * <p>
 * The user id is null for the implicit user of auth mode "none", whose settings stay in
 * .settings/todo-settings.json. In mode "users" they are in users/&lt;userId&gt;/settings.json.
 * <p>
 * Settings files of version 2 hold "openedFiles" instead. They are migrated when loaded: files of the personal
 * workspace that were not open become hidden, and the open files keep their order.
 * <p>
 * All access goes through synchronized methods; callers only get copies.
 */
@ApplicationScoped
public class SettingsService {

  private static final Logger log = LoggerFactory.getLogger(SettingsService.class);

  private static final String DEFAULT_SETTINGS_FILE = ".settings/todo-settings.json";

  @ConfigProperty(name = "todos.path")
  String todosPath;

  @Inject
  UserStore userStore;

  @Inject
  WorkspaceService workspaceService;

  @Inject
  TodoService todoService;

  /**
   * By user id; the key "" stands for the implicit user (null).
   */
  private final Map<String, TodoSettingsDto> settingsByUser = new HashMap<>();

  public synchronized TodoSettingsDto getSettings(String userId) {
    TodoSettingsDto settings = settings(userId);
    TodoSettingsDto copy = new TodoSettingsDto();
    settings.hiddenFiles.forEach((ws, files) -> copy.hiddenFiles.put(ws, List.copyOf(files)));
    copy.hiddenWorkspaces = List.copyOf(settings.hiddenWorkspaces);
    settings.fileOrder.forEach((ws, files) -> copy.fileOrder.put(ws, List.copyOf(files)));
    copy.preferredView = settings.preferredView;
    return copy;
  }

  public synchronized boolean isFileHidden(String userId, String workspaceId, String filename) {
    return settings(userId).hiddenFiles.getOrDefault(workspaceId, List.of()).contains(filename);
  }

  public synchronized boolean isWorkspaceHidden(String userId, String workspaceId) {
    return settings(userId).hiddenWorkspaces.contains(workspaceId);
  }

  public synchronized void setFileHidden(String userId, String workspaceId, String filename, boolean hidden) {
    List<String> hiddenFiles = settings(userId).hiddenFiles.computeIfAbsent(workspaceId, k -> new ArrayList<>());
    boolean changed = hidden ? addIfAbsent(hiddenFiles, filename) : hiddenFiles.remove(filename);
    if (changed) {
      saveSettings(userId);
    }
  }

  public synchronized void setWorkspaceHidden(String userId, String workspaceId, boolean hidden) {
    List<String> hiddenWorkspaces = settings(userId).hiddenWorkspaces;
    boolean changed = hidden ? addIfAbsent(hiddenWorkspaces, workspaceId) : hiddenWorkspaces.remove(workspaceId);
    if (changed) {
      saveSettings(userId);
    }
  }

  public synchronized void setPreferredView(String userId, String view) {
    settings(userId).preferredView = view;
    saveSettings(userId);
  }

  /**
   * Stores the sidebar order of a workspace's files (duplicates are dropped).
   */
  public synchronized void setFileOrder(String userId, String workspaceId, List<String> filenames) {
    settings(userId).fileOrder.put(workspaceId, new ArrayList<>(new LinkedHashSet<>(filenames)));
    saveSettings(userId);
  }

  /**
   * Sorts files by the user's order for the workspace; files without a position come last, by name.
   */
  public synchronized List<TodoFileDto> sortFiles(String userId, String workspaceId, List<TodoFileDto> files) {
    List<String> order = settings(userId).fileOrder.getOrDefault(workspaceId, List.of());
    return files.stream().sorted((a, b) -> {
      int ia = order.indexOf(a.filename);
      int ib = order.indexOf(b.filename);
      if (ia >= 0 && ib >= 0) return Integer.compare(ia, ib);
      if (ia >= 0) return -1;
      if (ib >= 0) return 1;
      return a.filename.compareTo(b.filename);
    }).toList();
  }

  /**
   * Keeps every member's hidden flag and order position when a file is renamed within a workspace.
   */
  public synchronized void renameFile(Collection<String> userIds, String workspaceId, String oldName, String newName) {
    for (String userId : userIds) {
      TodoSettingsDto settings = settings(userId);
      boolean changed = replaceIn(settings.hiddenFiles.get(workspaceId), oldName, newName);
      changed |= replaceIn(settings.fileOrder.get(workspaceId), oldName, newName);
      if (changed) {
        saveSettings(userId);
      }
    }
  }

  /**
   * Where a file is in the users' lists, to restore that after it was deleted. By user id, "" for the implicit user.
   */
  public synchronized Map<String, TrashInfoDto.Position> positionsOf(Collection<String> userIds, String workspaceId, String filename) {
    Map<String, TrashInfoDto.Position> positions = new HashMap<>();
    for (String userId : userIds) {
      TrashInfoDto.Position position = new TrashInfoDto.Position();
      position.hidden = isFileHidden(userId, workspaceId, filename);
      position.order = settings(userId).fileOrder.getOrDefault(workspaceId, List.of()).indexOf(filename);
      positions.put(key(userId), position);
    }
    return positions;
  }

  /**
   * Puts a restored file back to its place in the lists of the users who are still members.
   */
  public synchronized void restorePositions(Collection<String> userIds, String workspaceId, String filename, Map<String, TrashInfoDto.Position> positions) {
    for (String userId : userIds) {
      TrashInfoDto.Position position = positions.get(key(userId));
      if (position == null) {
        continue;
      }
      TodoSettingsDto settings = settings(userId);
      if (position.hidden) {
        addIfAbsent(settings.hiddenFiles.computeIfAbsent(workspaceId, k -> new ArrayList<>()), filename);
      }
      if (position.order >= 0) {
        List<String> order = settings.fileOrder.computeIfAbsent(workspaceId, k -> new ArrayList<>());
        order.remove(filename);
        order.add(Math.min(position.order, order.size()), filename);
      }
      saveSettings(userId);
    }
  }

  /**
   * Forgets a file that was deleted or moved to another workspace.
   */
  public synchronized void removeFile(Collection<String> userIds, String workspaceId, String filename) {
    for (String userId : userIds) {
      TodoSettingsDto settings = settings(userId);
      boolean changed = settings.hiddenFiles.getOrDefault(workspaceId, new ArrayList<>()).remove(filename);
      changed |= settings.fileOrder.getOrDefault(workspaceId, new ArrayList<>()).remove(filename);
      if (changed) {
        saveSettings(userId);
      }
    }
  }

  /**
   * Forgets a deleted workspace, or one the user left.
   */
  public synchronized void removeWorkspace(Collection<String> userIds, String workspaceId) {
    for (String userId : userIds) {
      TodoSettingsDto settings = settings(userId);
      boolean changed = settings.hiddenFiles.remove(workspaceId) != null;
      changed |= settings.fileOrder.remove(workspaceId) != null;
      changed |= settings.hiddenWorkspaces.remove(workspaceId);
      if (changed) {
        saveSettings(userId);
      }
    }
  }

  /**
   * Copies the settings of the implicit user (auth mode "none") to an account, when that account takes over the
   * default workspace.
   */
  public synchronized void migrateDefaultSettingsTo(String userId) {
    TodoSettingsDto defaults = settings(null);
    TodoSettingsDto migrated = new TodoSettingsDto();
    defaults.hiddenFiles.forEach((ws, files) -> migrated.hiddenFiles.put(ws, new ArrayList<>(files)));
    migrated.hiddenWorkspaces = new ArrayList<>(defaults.hiddenWorkspaces);
    defaults.fileOrder.forEach((ws, files) -> migrated.fileOrder.put(ws, new ArrayList<>(files)));
    migrated.preferredView = defaults.preferredView;
    settingsByUser.put(key(userId), migrated);
    saveSettings(userId);
  }

  public synchronized void deleteSettingsOf(String userId) {
    settingsByUser.remove(key(userId));
    try {
      AtomicFiles.deleteRecursively(file(userId).getParent());
    }
    catch (IOException e) {
      log.error("Failed to delete the settings of user {}", userId, e);
    }
  }

  private TodoSettingsDto settings(String userId) {
    TodoSettingsDto cached = settingsByUser.get(key(userId));
    if (cached != null) {
      return cached;
    }

    TodoSettingsDto settings = loadSettings(userId);
    if (settings.hiddenFiles == null) settings.hiddenFiles = new HashMap<>();
    if (settings.hiddenWorkspaces == null) settings.hiddenWorkspaces = new ArrayList<>();
    if (settings.fileOrder == null) settings.fileOrder = new HashMap<>();
    if (settings.preferredView == null) settings.preferredView = TodoSettingsDto.VIEW_EDITOR;
    settingsByUser.put(key(userId), settings);

    if (settings.openedFiles != null) {
      migrateOpenedFiles(userId, settings);
    }
    return settings;
  }

  /**
   * Version 2 stored the open files: everything else in the personal workspace becomes hidden.
   */
  private void migrateOpenedFiles(String userId, TodoSettingsDto settings) {
    String workspaceId = personalWorkspaceOf(userId);
    if (workspaceId == null) {
      settings.openedFiles = null;
      return;
    }
    try {
      List<String> opened = new ArrayList<>(new LinkedHashSet<>(settings.openedFiles));
      List<String> hidden = todoService.listTodoFilesWithoutContent(workspaceService.directoryOf(workspaceId)).stream() //
              .map(f -> f.filename) //
              .filter(name -> !opened.contains(name)) //
              .toList();
      settings.hiddenFiles.put(workspaceId, new ArrayList<>(hidden));
      settings.fileOrder.put(workspaceId, opened);
      settings.openedFiles = null;
      saveSettings(userId);
      log.info("Migrated the settings of {}: {} open files, {} hidden", userId == null ? "mode none" : "user " + userId, opened.size(), hidden.size());
    }
    catch (IOException e) {
      // keep openedFiles, so the migration runs again next time
      log.error("Failed to migrate the settings of {}", userId, e);
    }
  }

  private String personalWorkspaceOf(String userId) {
    if (userId == null) {
      return WorkspaceService.DEFAULT_ID;
    }
    return userStore.findById(userId).map(a -> a.personalWorkspaceId).orElse(null);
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

  private static boolean addIfAbsent(List<String> list, String value) {
    if (list.contains(value)) {
      return false;
    }
    list.add(value);
    return true;
  }

  private static boolean replaceIn(List<String> list, String oldValue, String newValue) {
    if (list == null) {
      return false;
    }
    int index = list.indexOf(oldValue);
    if (index < 0) {
      return false;
    }
    list.set(index, newValue);
    return true;
  }
}
