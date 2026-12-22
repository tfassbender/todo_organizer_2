package net.tfassbender.todo.rest;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import net.tfassbender.todo.analyzer.TodoFileAnalyzer;
import net.tfassbender.todo.auth.UserContext;
import net.tfassbender.todo.auth.UserStore;
import net.tfassbender.todo.dto.TodoFileDto;
import net.tfassbender.todo.dto.TrashDto;
import net.tfassbender.todo.dto.TrashInfoDto;
import net.tfassbender.todo.dto.WorkspaceDto;
import net.tfassbender.todo.exception.ApiException;
import net.tfassbender.todo.service.SettingsService;
import net.tfassbender.todo.service.TodoService;
import net.tfassbender.todo.service.TrashStore;
import net.tfassbender.todo.workspace.WorkspaceAccess;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirements;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.io.IOException;
import java.nio.file.NoSuchFileException;

/**
 * The deleted files of a workspace. Viewers can look at them, editors can also restore them.
 */
@Tag(name = "Trash")
@SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
@Path("/api/v1/workspaces/{ws}/trash")
@Produces(MediaType.APPLICATION_JSON)
public class TrashResource {

  private static final String NOT_FOUND = "The file isn't in the trash any more";

  @Inject
  TodoService todoService;

  @Inject
  TrashStore trashStore;

  @Inject
  SettingsService settingsService;

  @Inject
  WorkspaceAccess workspaceAccess;

  @Inject
  UserContext userContext;

  @Inject
  UserStore userStore;

  @GET
  @Operation(summary = "List the deleted files of a workspace", description = "Newest first, without content. After keepDays they are removed for good.")
  @APIResponse(responseCode = "200", description = "The deleted files", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TrashDto.class)))
  @APIResponse(responseCode = "404", description = "Workspace not found")
  public TrashDto list(@PathParam("ws") String workspaceId) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_VIEWER);
    TrashDto trash = new TrashDto();
    trash.keepDays = trashStore.keepDays();
    trash.files = todoService.listTrash(access.directory()).stream().map(this::toDto).toList();
    return trash;
  }

  @GET
  @Path("/{id}")
  @Operation(summary = "Read a deleted file")
  @APIResponse(responseCode = "200", description = "The deleted file with its content", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TrashDto.TrashedFile.class)))
  @APIResponse(responseCode = "404", description = "Not found")
  public TrashDto.TrashedFile get(@PathParam("ws") String workspaceId, @PathParam("id") String id) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_VIEWER);
    try {
      TrashInfoDto info = todoService.findTrashed(access.directory(), id);
      TrashDto.TrashedFile dto = toDto(info);
      dto.content = todoService.readTrashed(access.directory(), info);
      return dto;
    }
    catch (NoSuchFileException e) {
      throw new ApiException(Response.Status.NOT_FOUND, NOT_FOUND);
    }
  }

  @POST
  @Path("/{id}/restore")
  @Consumes(MediaType.WILDCARD) // no request body
  @Operation(summary = "Restore a deleted file", description = "With its history. If the name is taken by now, the file gets another one, see the filename in the response. Needs editor rights.")
  @APIResponse(responseCode = "200", description = "The restored file", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TodoFileDto.class)))
  @APIResponse(responseCode = "403", description = "Viewer only")
  @APIResponse(responseCode = "404", description = "Not found")
  public TodoFileDto restore(@PathParam("ws") String workspaceId, @PathParam("id") String id) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_EDITOR);
    try {
      TrashInfoDto info = todoService.findTrashed(access.directory(), id);
      TodoFileDto dto = todoService.restoreTrashed(access.directory(), id);
      settingsService.restorePositions(access.memberIds(), workspaceId, dto.filename, info.positions);
      // whoever restores a file wants to see it
      settingsService.setFileHidden(userContext.getUserId(), workspaceId, dto.filename, false);
      TodoFileAnalyzer.addIcon(dto);
      dto.hidden = false;
      return dto;
    }
    catch (NoSuchFileException e) {
      throw new ApiException(Response.Status.NOT_FOUND, NOT_FOUND);
    }
  }

  TrashDto.TrashedFile toDto(TrashInfoDto info) {
    TrashDto.TrashedFile dto = new TrashDto.TrashedFile();
    dto.id = info.id;
    dto.filename = info.filename;
    dto.deletedAt = info.deletedAt;
    dto.deletedBy = userStore.displayNameOf(info.deletedBy);
    return dto;
  }
}
