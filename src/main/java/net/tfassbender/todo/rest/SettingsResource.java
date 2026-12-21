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
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import net.tfassbender.todo.auth.UserContext;
import net.tfassbender.todo.dto.TodoSettingsDto;
import net.tfassbender.todo.dto.WorkspaceDto;
import net.tfassbender.todo.dto.WorkspaceRequests;
import net.tfassbender.todo.exception.ApiException;
import net.tfassbender.todo.service.SettingsService;
import net.tfassbender.todo.service.TodoService;
import net.tfassbender.todo.workspace.WorkspaceAccess;

/**
 * The current user's view settings: hidden files and workspaces, and the file order in the sidebar.
 * Viewers can hide and order files too - it only changes their own view.
 */
@Tag(name = "Settings")
@SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
@Path("/api/v1/settings")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class SettingsResource {

  @Inject
  SettingsService settingsService;

  @Inject
  WorkspaceAccess workspaceAccess;

  @Inject
  TodoService todoService;

  @Inject
  UserContext userContext;

  @GET
  @Operation(summary = "Read the current user's view settings")
  public TodoSettingsDto get() {
    return settingsService.getSettings(userContext.getUserId());
  }

  /**
   * Hides or shows a file, or a whole workspace when filename is null.
   */
  @PUT
  @Path("/hidden")
  @Operation(summary = "Hide or show a file, or a whole workspace (filename null)", description = "Only changes the current user's view; viewers can do it, too. The personal workspace can't be hidden.")
  public TodoSettingsDto setHidden(WorkspaceRequests.Hidden request) {
    if (request == null) {
      throw new ApiException(Response.Status.BAD_REQUEST, "The request body is missing");
    }
    WorkspaceAccess.Access access = workspaceAccess.require(request.workspaceId, WorkspaceDto.ROLE_VIEWER);
    String userId = userContext.getUserId();

    if (request.filename == null) {
      if (access.workspace().personal) {
        throw new ApiException(Response.Status.BAD_REQUEST, "The personal workspace can't be hidden");
      }
      settingsService.setWorkspaceHidden(userId, request.workspaceId, request.hidden);
    }
    else {
      if (!todoService.todoFileExists(access.directory(), request.filename)) {
        throw new ApiException(Response.Status.NOT_FOUND, "Todo file not found: " + request.filename);
      }
      settingsService.setFileHidden(userId, request.workspaceId, request.filename, request.hidden);
    }
    return get();
  }

  @PUT
  @Path("/view")
  @Operation(summary = "Choose the view the Android app opens files in", description = "editor (styled text, the default) or hybrid (one row per line).")
  @APIResponse(responseCode = "400", description = "Unknown view")
  public TodoSettingsDto setView(WorkspaceRequests.View request) {
    String view = request == null ? null : request.view;
    if (!TodoSettingsDto.VIEW_EDITOR.equals(view) && !TodoSettingsDto.VIEW_HYBRID.equals(view)) {
      throw new ApiException(Response.Status.BAD_REQUEST, "The view must be editor or hybrid");
    }
    settingsService.setPreferredView(userContext.getUserId(), view);
    return get();
  }

  @PUT
  @Path("/order")
  @Operation(summary = "Store the sidebar order of a workspace's files")
  public TodoSettingsDto setOrder(WorkspaceRequests.Order request) {
    if (request == null || request.filenames == null) {
      throw new ApiException(Response.Status.BAD_REQUEST, "filenames is missing");
    }
    workspaceAccess.require(request.workspaceId, WorkspaceDto.ROLE_VIEWER);
    settingsService.setFileOrder(userContext.getUserId(), request.workspaceId, request.filenames);
    return get();
  }
}
