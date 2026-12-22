package net.tfassbender.todo.workspace;

import jakarta.enterprise.context.ApplicationScoped;
import net.tfassbender.todo.dto.WorkspaceDto;
import net.tfassbender.todo.service.HistoryStore;
import net.tfassbender.todo.service.TodoService;
import net.tfassbender.todo.service.TrashStore;
import net.tfassbender.todo.storage.AtomicFiles;
import net.tfassbender.todo.storage.JsonFiles;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Knows where each workspace's files are and who its members are.
 * <p>
 * The workspace {@value #DEFAULT_ID} is todos.path itself: in auth mode "none" it is the only workspace, in mode
 * "users" it becomes the personal workspace of the first account, so existing files stay where they are. Its metadata
 * is in .settings/workspace.json. Every other workspace is the directory workspaces/&lt;id&gt;/ with a workspace.json.
 */
@ApplicationScoped
public class WorkspaceService {

  public static final String DEFAULT_ID = "default";
  private static final String WORKSPACES_DIR = "workspaces";
  private static final String METADATA_FILE = "workspace.json";
  private static final Pattern ID_PATTERN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

  @ConfigProperty(name = "todos.path")
  String todosPath;

  private Map<String, WorkspaceDto> workspaces;

  /**
   * @throws IllegalArgumentException for ids that are neither {@value #DEFAULT_ID} nor a UUID - they never come
   *                                  from this service, so they must not be turned into paths
   */
  public Path directoryOf(String workspaceId) {
    if (DEFAULT_ID.equals(workspaceId)) {
      return root();
    }
    if (workspaceId == null || !ID_PATTERN.matcher(workspaceId).matches()) {
      throw new IllegalArgumentException("Invalid workspace id: " + workspaceId);
    }
    return root().resolve(WORKSPACES_DIR).resolve(workspaceId);
  }

  /**
   * @return a copy - change a workspace with the methods of this service
   */
  public synchronized Optional<WorkspaceDto> get(String workspaceId) {
    return Optional.ofNullable(workspaces().get(workspaceId)).map(WorkspaceService::copy);
  }

  public synchronized List<WorkspaceDto> workspacesOf(String userId) {
    return workspaces().values().stream() //
            .filter(ws -> ws.members.stream().anyMatch(m -> m.userId.equals(userId))) //
            .map(WorkspaceService::copy) //
            .toList();
  }

  public synchronized Optional<String> roleOf(String workspaceId, String userId) {
    return get(workspaceId).flatMap(ws -> ws.members.stream().filter(m -> m.userId.equals(userId)).map(m -> m.role).findFirst());
  }

  /**
   * Creates a new, empty personal workspace for the user.
   */
  public synchronized WorkspaceDto createPersonalWorkspace(String userId) {
    WorkspaceDto ws = newPersonalWorkspace(UUID.randomUUID().toString(), userId);
    try {
      Files.createDirectories(directoryOf(ws.id));
    }
    catch (IOException e) {
      throw new UncheckedIOException("Failed to create workspace directory", e);
    }
    save(ws);
    return copy(ws);
  }

  /**
   * Creates a shared (non-personal) workspace with the user as owner.
   */
  public synchronized WorkspaceDto createWorkspace(String name, String ownerId) {
    WorkspaceDto ws = new WorkspaceDto();
    ws.id = UUID.randomUUID().toString();
    ws.name = name;
    ws.personal = false;
    ws.members.add(new WorkspaceDto.Member(ownerId, WorkspaceDto.ROLE_OWNER));
    try {
      Files.createDirectories(directoryOf(ws.id));
    }
    catch (IOException e) {
      throw new UncheckedIOException("Failed to create workspace directory", e);
    }
    save(ws);
    return copy(ws);
  }

  public synchronized void rename(String workspaceId, String name) {
    WorkspaceDto ws = existing(workspaceId);
    ws.name = name;
    save(ws);
  }

  /**
   * Adds the user as member, or changes the role of an existing member.
   */
  public synchronized void setMember(String workspaceId, String userId, String role) {
    WorkspaceDto ws = existing(workspaceId);
    ws.members.removeIf(m -> m.userId.equals(userId));
    ws.members.add(new WorkspaceDto.Member(userId, role));
    save(ws);
  }

  public synchronized void removeMember(String workspaceId, String userId) {
    WorkspaceDto ws = existing(workspaceId);
    if (ws.members.removeIf(m -> m.userId.equals(userId))) {
      save(ws);
    }
  }

  private WorkspaceDto existing(String workspaceId) {
    WorkspaceDto ws = workspaces().get(workspaceId);
    if (ws == null) {
      throw new IllegalArgumentException("Unknown workspace: " + workspaceId);
    }
    return ws;
  }

  private static WorkspaceDto copy(WorkspaceDto ws) {
    WorkspaceDto c = new WorkspaceDto();
    c.id = ws.id;
    c.name = ws.name;
    c.personal = ws.personal;
    ws.members.forEach(m -> c.members.add(new WorkspaceDto.Member(m.userId, m.role)));
    return c;
  }

  /**
   * Makes todos.path itself the personal workspace of the user (the first account), so the files of a former
   * single-user installation stay where they are.
   */
  public synchronized WorkspaceDto adoptDefaultWorkspace(String userId) {
    if (workspaces().containsKey(DEFAULT_ID)) {
      throw new IllegalStateException("The default workspace already has an owner");
    }
    WorkspaceDto ws = newPersonalWorkspace(DEFAULT_ID, userId);
    save(ws);
    return copy(ws);
  }

  public synchronized boolean isDefaultWorkspaceAdopted() {
    return workspaces().containsKey(DEFAULT_ID);
  }

  /**
   * Deletes a workspace with all its files. For the default workspace only the todo files, their history,
   * trash, backups and metadata are
   * deleted, because its directory also holds the data of all users.
   */
  public synchronized void deleteWorkspace(String workspaceId) throws IOException {
    Path dir = directoryOf(workspaceId);
    if (DEFAULT_ID.equals(workspaceId)) {
      try (Stream<Path> files = Files.list(dir)) {
        for (Path file : files.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().endsWith(TodoService.FILE_EXTENSION)).toList()) {
          Files.delete(file);
        }
      }
      AtomicFiles.deleteRecursively(dir.resolve(TodoService.BACKUP_DIRECTORY));
      AtomicFiles.deleteRecursively(dir.resolve(HistoryStore.HISTORY_DIRECTORY));
      AtomicFiles.deleteRecursively(dir.resolve(TrashStore.TRASH_DIRECTORY));
      Files.deleteIfExists(defaultMetadataFile());
    }
    else {
      AtomicFiles.deleteRecursively(dir);
    }
    workspaces().remove(workspaceId);
  }

  /**
   * All directories that hold todo files (for maintenance like removing old backups).
   */
  public List<Path> allWorkspaceDirectories() {
    List<Path> dirs = new ArrayList<>();
    dirs.add(root());
    Path workspacesDir = root().resolve(WORKSPACES_DIR);
    if (Files.isDirectory(workspacesDir)) {
      try (Stream<Path> list = Files.list(workspacesDir)) {
        list.filter(Files::isDirectory).forEach(dirs::add);
      }
      catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
    return dirs;
  }

  private static WorkspaceDto newPersonalWorkspace(String id, String userId) {
    WorkspaceDto ws = new WorkspaceDto();
    ws.id = id;
    ws.name = "Personal";
    ws.personal = true;
    ws.members.add(new WorkspaceDto.Member(userId, WorkspaceDto.ROLE_OWNER));
    return ws;
  }

  private void save(WorkspaceDto ws) {
    Path file = DEFAULT_ID.equals(ws.id) ? defaultMetadataFile() : directoryOf(ws.id).resolve(METADATA_FILE);
    try {
      JsonFiles.write(file, ws);
    }
    catch (IOException e) {
      throw new UncheckedIOException("Failed to write " + file, e);
    }
    workspaces().put(ws.id, ws);
  }

  private Map<String, WorkspaceDto> workspaces() {
    if (workspaces == null) {
      Map<String, WorkspaceDto> loaded = new HashMap<>();
      try {
        WorkspaceDto defaultWs = JsonFiles.read(defaultMetadataFile(), WorkspaceDto.class, () -> null);
        if (defaultWs != null) {
          loaded.put(DEFAULT_ID, defaultWs);
        }
        for (Path dir : allWorkspaceDirectories()) {
          Path metadata = dir.resolve(METADATA_FILE);
          if (!dir.equals(root()) && Files.exists(metadata)) {
            WorkspaceDto ws = JsonFiles.read(metadata, WorkspaceDto.class, () -> null);
            loaded.put(ws.id, ws);
          }
        }
      }
      catch (IOException e) {
        throw new UncheckedIOException("Failed to read the workspaces", e);
      }
      workspaces = loaded;
    }
    return workspaces;
  }

  private Path defaultMetadataFile() {
    return root().resolve(".settings").resolve(METADATA_FILE);
  }

  private Path root() {
    return Path.of(todosPath).toAbsolutePath().normalize();
  }
}
