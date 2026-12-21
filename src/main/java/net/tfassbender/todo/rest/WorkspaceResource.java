package net.tfassbender.todo.rest;

import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirements;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import net.tfassbender.todo.auth.AuthMode;
import net.tfassbender.todo.auth.RateLimiter;
import net.tfassbender.todo.auth.UserContext;
import net.tfassbender.todo.auth.UserStore;
import net.tfassbender.todo.dto.UserAccountDto;
import net.tfassbender.todo.dto.WorkspaceDto;
import net.tfassbender.todo.dto.WorkspaceRequests;
import net.tfassbender.todo.dto.WorkspaceViewDto;
import net.tfassbender.todo.exception.ApiException;
import net.tfassbender.todo.service.SettingsService;
import net.tfassbender.todo.workspace.WorkspaceAccess;
import net.tfassbender.todo.workspace.WorkspaceService;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

/**
 * Workspaces and their members. Sharing needs auth mode "users"; in mode "none" there is only the default workspace.
 */
@Tag(name = "Workspaces")
@SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
@Path("/api/v1/workspaces")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class WorkspaceResource {

  @ConfigProperty(name = "todo.auth.mode", defaultValue = "none")
  AuthMode authMode;

  @Inject
  WorkspaceAccess workspaceAccess;

  @Inject
  WorkspaceService workspaceService;

  @Inject
  SettingsService settingsService;

  @Inject
  UserStore userStore;

  @Inject
  UserContext userContext;

  @Inject
  RateLimiter rateLimiter;

  @GET
  @Operation(summary = "List the user's workspaces", description = "The personal workspace first, then by name. In auth mode none only the workspace default.")
  public List<WorkspaceViewDto> list() {
    return workspaceAccess.mine().stream().map(this::toView).toList();
  }

  @GET
  @Path("/{ws}")
  @Operation(summary = "Read a workspace with its members")
  @APIResponse(responseCode = "404", description = "Not found or no member")
  public WorkspaceViewDto get(@PathParam("ws") String workspaceId) {
    return toView(workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_VIEWER));
  }

  @POST
  @Operation(summary = "Create a shared workspace", description = "The current user becomes owner. Auth mode users only.")
  @APIResponse(responseCode = "201", description = "Created", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = WorkspaceViewDto.class)))
  public Response create(WorkspaceRequests.Name request) {
    requireUsersMode();
    String name = validateName(request == null ? null : request.name);
    WorkspaceDto ws = workspaceService.createWorkspace(name, userContext.getUserId());
    return Response.status(Response.Status.CREATED).entity(toView(workspaceAccess.require(ws.id, WorkspaceDto.ROLE_OWNER))).build();
  }

  @PUT
  @Path("/{ws}")
  @Operation(summary = "Rename a workspace", description = "Owner only; not the personal workspace.")
  public WorkspaceViewDto rename(@PathParam("ws") String workspaceId, WorkspaceRequests.Name request) {
    WorkspaceAccess.Access access = requireSharedWorkspace(workspaceId);
    workspaceService.rename(workspaceId, validateName(request == null ? null : request.name));
    return toView(workspaceAccess.require(access.workspace().id, WorkspaceDto.ROLE_OWNER));
  }

  /**
   * Deletes the workspace with all its files. The members lose access.
   */
  @DELETE
  @Path("/{ws}")
  @Operation(summary = "Delete a workspace with all its files", description = "Owner only. All members lose access.")
  @APIResponse(responseCode = "204", description = "Deleted")
  @APIResponse(responseCode = "403", description = "Not the owner")
  public Response delete(@PathParam("ws") String workspaceId) {
    WorkspaceAccess.Access access = requireSharedWorkspace(workspaceId);
    try {
      workspaceService.deleteWorkspace(workspaceId);
    }
    catch (IOException e) {
      throw new ApiException(Response.Status.INTERNAL_SERVER_ERROR, "Failed to delete the workspace: " + e.getMessage());
    }
    settingsService.removeWorkspace(access.workspace().members.stream().map(m -> m.userId).toList(), workspaceId);
    return Response.noContent().build();
  }

  /**
   * Adds an existing account by its exact email address. There is no invitation: the workspace just appears for the
   * new member.
   */
  @POST
  @Path("/{ws}/members")
  @Operation(summary = "Add a member by exact email address", description = "Owner only. The account must exist; the workspace just appears for the new member. Rate-limited.")
  @APIResponse(responseCode = "201", description = "The workspace with the new member", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = WorkspaceViewDto.class)))
  @APIResponse(responseCode = "404", description = "No account with this email")
  @APIResponse(responseCode = "409", description = "Already a member")
  @APIResponse(responseCode = "429", description = "Too many lookups")
  public Response addMember(@PathParam("ws") String workspaceId, WorkspaceRequests.AddMember request) {
    requireSharedWorkspace(workspaceId);
    if (!rateLimiter.tryAcquire("member-lookup:" + userContext.getUserId(), 30, Duration.ofMinutes(15))) {
      throw ApiException.tooManyRequests();
    }
    String role = request == null ? null : request.role;
    if (!WorkspaceAccess.isValidRole(role)) {
      throw new ApiException(Response.Status.BAD_REQUEST, "The role must be owner, editor or viewer");
    }

    UserAccountDto user = userStore.findByEmail(request.email) //
            .filter(u -> u.emailVerified) //
            .orElseThrow(() -> new ApiException(Response.Status.NOT_FOUND, "There is no account with this email address"));
    if (workspaceService.roleOf(workspaceId, user.id).isPresent()) {
      throw new ApiException(Response.Status.CONFLICT, user.displayName + " is already a member");
    }

    workspaceService.setMember(workspaceId, user.id, role);
    return Response.status(Response.Status.CREATED).entity(get(workspaceId)).build();
  }

  @PUT
  @Path("/{ws}/members/{userId}")
  @Operation(summary = "Change the role of a member", description = "Owner only. The last owner can't give up the role.")
  @APIResponse(responseCode = "409", description = "The workspace would have no owner")
  public WorkspaceViewDto changeRole(@PathParam("ws") String workspaceId, @PathParam("userId") String userId, WorkspaceRequests.Role request) {
    WorkspaceAccess.Access access = requireSharedWorkspace(workspaceId);
    String role = request == null ? null : request.role;
    if (!WorkspaceAccess.isValidRole(role)) {
      throw new ApiException(Response.Status.BAD_REQUEST, "The role must be owner, editor or viewer");
    }
    requireMember(access, userId);
    if (!WorkspaceDto.ROLE_OWNER.equals(role)) {
      requireAnotherOwner(access, userId);
    }

    workspaceService.setMember(workspaceId, userId, role);
    return get(workspaceId);
  }

  /**
   * Removes a member (owner), or leaves the workspace (any member, with their own user id).
   */
  @DELETE
  @Path("/{ws}/members/{userId}")
  @Operation(summary = "Remove a member, or leave the workspace", description = "Owners remove others; every member can remove themselves (leave). The last owner can't leave.")
  @APIResponse(responseCode = "204", description = "Removed")
  @APIResponse(responseCode = "409", description = "The workspace would have no owner")
  public Response removeMember(@PathParam("ws") String workspaceId, @PathParam("userId") String userId) {
    requireUsersMode();
    boolean leaving = userId.equals(userContext.getUserId());
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, leaving ? WorkspaceDto.ROLE_VIEWER : WorkspaceDto.ROLE_OWNER);
    if (access.workspace().personal) {
      throw new ApiException(Response.Status.BAD_REQUEST, "The personal workspace can't be shared");
    }
    requireMember(access, userId);
    requireAnotherOwner(access, userId);

    workspaceService.removeMember(workspaceId, userId);
    settingsService.removeWorkspace(List.of(userId), workspaceId);
    return Response.noContent().build();
  }

  private WorkspaceViewDto toView(WorkspaceAccess.Access access) {
    WorkspaceViewDto view = new WorkspaceViewDto();
    view.id = access.workspace().id;
    view.name = access.workspace().name;
    view.personal = access.workspace().personal;
    view.role = access.role();
    view.hidden = settingsService.isWorkspaceHidden(userContext.getUserId(), view.id);
    for (WorkspaceDto.Member member : access.workspace().members) {
      String displayName = userStore.findById(member.userId).map(u -> u.displayName).orElse("(deleted account)");
      view.members.add(new WorkspaceViewDto.MemberView(member.userId, displayName, member.role));
    }
    view.members.sort((a, b) -> a.displayName.compareToIgnoreCase(b.displayName));
    return view;
  }

  private WorkspaceAccess.Access requireSharedWorkspace(String workspaceId) {
    requireUsersMode();
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_OWNER);
    if (access.workspace().personal) {
      throw new ApiException(Response.Status.BAD_REQUEST, "The personal workspace can't be shared, renamed or deleted");
    }
    return access;
  }

  private static void requireMember(WorkspaceAccess.Access access, String userId) {
    if (access.workspace().members.stream().noneMatch(m -> m.userId.equals(userId))) {
      throw new ApiException(Response.Status.NOT_FOUND, "Not a member of this workspace");
    }
  }

  /**
   * A workspace must keep at least one owner.
   */
  private static void requireAnotherOwner(WorkspaceAccess.Access access, String userId) {
    boolean otherOwner = access.workspace().members.stream() //
            .anyMatch(m -> !m.userId.equals(userId) && WorkspaceDto.ROLE_OWNER.equals(m.role));
    boolean isOwner = access.workspace().members.stream() //
            .anyMatch(m -> m.userId.equals(userId) && WorkspaceDto.ROLE_OWNER.equals(m.role));
    if (isOwner && !otherOwner) {
      throw new ApiException(Response.Status.CONFLICT, "The workspace needs another owner first - or delete it");
    }
  }

  private void requireUsersMode() {
    if (authMode != AuthMode.USERS) {
      throw new ApiException(Response.Status.NOT_FOUND, "Sharing needs user management (todo.auth.mode=users)");
    }
  }

  private static String validateName(String name) {
    String trimmed = name == null ? "" : name.trim();
    if (trimmed.isEmpty() || trimmed.length() > 100) {
      throw new ApiException(Response.Status.BAD_REQUEST, "Please enter a name (at most 100 characters)");
    }
    return trimmed;
  }
}
