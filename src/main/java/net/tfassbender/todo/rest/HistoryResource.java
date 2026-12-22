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
import net.tfassbender.todo.dto.FileHistoryDto;
import net.tfassbender.todo.dto.FileVersionDto;
import net.tfassbender.todo.dto.TodoFileDto;
import net.tfassbender.todo.dto.WorkspaceDto;
import net.tfassbender.todo.exception.ApiException;
import net.tfassbender.todo.service.TodoService;
import net.tfassbender.todo.workspace.WorkspaceAccess;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirements;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.List;

/**
 * The earlier versions of a file. Viewers can look at them, editors can also restore one.
 */
@Tag(name = "History")
@SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
@Path("/api/v1/workspaces/{ws}/todos/{filename}/history")
@Produces(MediaType.APPLICATION_JSON)
public class HistoryResource {

  private static final String NOT_FOUND = "The file or this version doesn't exist any more";

  @Inject
  TodoService todoService;

  @Inject
  WorkspaceAccess workspaceAccess;

  @Inject
  UserContext userContext;

  @Inject
  UserStore userStore;

  @GET
  @Operation(summary = "List the earlier versions of a file", description = "Newest first, without content and without the current state. A version is kept when an editing session begins (after a pause of 10 minutes, or when another user goes on).")
  @APIResponse(responseCode = "200", description = "The versions", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = FileVersionDto.class, type = SchemaType.ARRAY)))
  @APIResponse(responseCode = "404", description = "File or workspace not found")
  public List<FileVersionDto> list(@PathParam("ws") String workspaceId, @PathParam("filename") String filename) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_VIEWER);
    try {
      return todoService.listVersions(access.directory(), filename).stream().map(this::toDto).toList();
    }
    catch (NoSuchFileException e) {
      throw new ApiException(Response.Status.NOT_FOUND, NOT_FOUND);
    }
  }

  @GET
  @Path("/{version}")
  @Operation(summary = "Read an earlier version")
  @APIResponse(responseCode = "200", description = "The version with its content", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = FileVersionDto.class)))
  @APIResponse(responseCode = "404", description = "File, version or workspace not found")
  public FileVersionDto get(@PathParam("ws") String workspaceId, @PathParam("filename") String filename, @PathParam("version") String versionId) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_VIEWER);
    try {
      FileVersionDto dto = todoService.listVersions(access.directory(), filename).stream() //
              .filter(v -> v.id.equals(versionId)).findFirst().map(this::toDto) //
              .orElseThrow(() -> new NoSuchFileException(versionId));
      dto.content = todoService.readVersion(access.directory(), filename, versionId);
      return dto;
    }
    catch (NoSuchFileException e) {
      throw new ApiException(Response.Status.NOT_FOUND, NOT_FOUND);
    }
  }

  @POST
  @Path("/{version}/restore")
  @Consumes(MediaType.WILDCARD) // no request body
  @Operation(summary = "Restore an earlier version", description = "The current content becomes a version first, so this can be undone. Needs editor rights.")
  @APIResponse(responseCode = "200", description = "The file with the restored content", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TodoFileDto.class)))
  @APIResponse(responseCode = "403", description = "Viewer only")
  @APIResponse(responseCode = "404", description = "File, version or workspace not found")
  public Response restore(@PathParam("ws") String workspaceId, @PathParam("filename") String filename, @PathParam("version") String versionId) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_EDITOR);
    try {
      TodoFileDto dto = todoService.restoreVersion(access.directory(), filename, versionId, userContext.getUserId());
      TodoFileAnalyzer.addIcon(dto);
      return Response.ok(dto).tag(dto.version).build();
    }
    catch (NoSuchFileException e) {
      throw new ApiException(Response.Status.NOT_FOUND, NOT_FOUND);
    }
  }

  private FileVersionDto toDto(FileHistoryDto.Version version) {
    FileVersionDto dto = new FileVersionDto();
    dto.id = version.id;
    dto.savedAt = version.savedAt;
    dto.author = userStore.displayNameOf(version.userId);
    return dto;
  }
}
