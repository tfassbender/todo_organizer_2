package net.tfassbender.todo.workspace;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import net.tfassbender.todo.auth.AuthMode;
import net.tfassbender.todo.auth.UserContext;
import net.tfassbender.todo.dto.WorkspaceDto;
import net.tfassbender.todo.exception.ApiException;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Checks the current user's role in a workspace. Roles rank viewer &lt; editor &lt; owner.
 * <p>
 * A workspace the user is not a member of answers 404, the same as one that doesn't exist, so ids can't be probed.
 * In auth mode "none" the default workspace is the only one, and the implicit user owns it.
 */
@ApplicationScoped
public class WorkspaceAccess {

  private static final Map<String, Integer> RANK = Map.of( //
          WorkspaceDto.ROLE_VIEWER, 1, //
          WorkspaceDto.ROLE_EDITOR, 2, //
          WorkspaceDto.ROLE_OWNER, 3);

  @ConfigProperty(name = "todo.auth.mode", defaultValue = "none")
  AuthMode authMode;

  @Inject
  UserContext userContext;

  @Inject
  WorkspaceService workspaceService;

  /**
   * A workspace together with the current user's role in it.
   */
  public record Access(WorkspaceDto workspace, String role, Path directory) {

    public boolean canEdit() {
      return atLeast(role, WorkspaceDto.ROLE_EDITOR);
    }

    public boolean isOwner() {
      return WorkspaceDto.ROLE_OWNER.equals(role);
    }

    /**
     * The users whose settings refer to files of the workspace; [null] in auth mode "none".
     */
    public List<String> memberIds() {
      if (workspace.members.isEmpty()) {
        return Collections.singletonList(null);
      }
      return workspace.members.stream().map(m -> m.userId).toList();
    }
  }

  public static boolean isValidRole(String role) {
    return role != null && RANK.containsKey(role);
  }

  public static boolean atLeast(String role, String minRole) {
    return RANK.getOrDefault(role, 0) >= RANK.get(minRole);
  }

  /**
   * @throws ApiException 404 if the user is no member, 403 if the role is below minRole
   */
  public Access require(String workspaceId, String minRole) {
    Access access = find(workspaceId);
    if (!atLeast(access.role(), minRole)) {
      String message = WorkspaceDto.ROLE_OWNER.equals(minRole) //
              ? "Only the owner of the workspace can do this" //
              : "You can only view this workspace";
      throw new ApiException(Response.Status.FORBIDDEN, message);
    }
    return access;
  }

  /**
   * All workspaces of the current user, the personal one first.
   */
  public List<Access> mine() {
    if (authMode == AuthMode.NONE) {
      return List.of(defaultAccess());
    }
    String userId = userContext.getUserId();
    return workspaceService.workspacesOf(userId).stream() //
            .map(ws -> new Access(ws, roleIn(ws, userId), workspaceService.directoryOf(ws.id))) //
            .sorted((a, b) -> {
              if (a.workspace().personal != b.workspace().personal) return a.workspace().personal ? -1 : 1;
              return a.workspace().name.compareToIgnoreCase(b.workspace().name);
            }) //
            .toList();
  }

  private Access find(String workspaceId) {
    if (authMode == AuthMode.NONE) {
      if (WorkspaceService.DEFAULT_ID.equals(workspaceId)) {
        return defaultAccess();
      }
      throw notFound();
    }

    String userId = userContext.getUserId();
    WorkspaceDto ws = workspaceService.get(workspaceId).orElseThrow(WorkspaceAccess::notFound);
    String role = roleIn(ws, userId);
    if (role == null) {
      throw notFound();
    }
    return new Access(ws, role, workspaceService.directoryOf(ws.id));
  }

  private Access defaultAccess() {
    WorkspaceDto ws = new WorkspaceDto();
    ws.id = WorkspaceService.DEFAULT_ID;
    ws.name = "Personal";
    ws.personal = true;
    return new Access(ws, WorkspaceDto.ROLE_OWNER, workspaceService.directoryOf(ws.id));
  }

  private static String roleIn(WorkspaceDto ws, String userId) {
    return ws.members.stream().filter(m -> m.userId.equals(userId)).map(m -> m.role).findFirst().orElse(null);
  }

  private static ApiException notFound() {
    return new ApiException(Response.Status.NOT_FOUND, "Workspace not found");
  }
}
