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
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import net.tfassbender.todo.analyzer.TodoFileAnalyzer;
import net.tfassbender.todo.auth.UserContext;
import net.tfassbender.todo.dto.ErrorResponseDto;
import net.tfassbender.todo.dto.TodoFileDto;
import net.tfassbender.todo.dto.TrashDto;
import net.tfassbender.todo.dto.TrashInfoDto;
import net.tfassbender.todo.dto.WorkspaceDto;
import net.tfassbender.todo.dto.WorkspaceRequests;
import net.tfassbender.todo.exception.ApiException;
import net.tfassbender.todo.exception.VersionConflictException;
import net.tfassbender.todo.service.SettingsService;
import net.tfassbender.todo.service.TodoService;
import net.tfassbender.todo.workspace.WorkspaceAccess;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.List;

/**
 * The todo files of a workspace. Viewers can read, editors and owners can also change files.
 */
@Tag(name = "Todos")
@SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
@Path("/api/v1/workspaces/{ws}/todos")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class WorkspaceTodoResource {

  private static final String MOVED_OR_DELETED = "The file was moved or deleted in the meantime";

  @Inject
  TodoService todoService;

  @Inject
  SettingsService settingsService;

  @Inject
  WorkspaceAccess workspaceAccess;

  @Inject
  UserContext userContext;

  @Inject
  TrashResource trashResource;

  /**
   * All files of the workspace in the user's order, with their hidden flag. Hidden files come without content, so
   * listing a workspace doesn't read files nobody looks at. "?no-content" leaves out the content of all files.
   */
  @GET
  @Operation(summary = "List the files of a workspace", description = "In the user's order, with the hidden flag. Hidden files come without content; ?no-content leaves out all content.")
  @APIResponse(responseCode = "200", description = "The files", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TodoFileDto.class, type = org.eclipse.microprofile.openapi.annotations.enums.SchemaType.ARRAY)))
  @APIResponse(responseCode = "404", description = "Workspace not found")
  public List<TodoFileDto> list(@PathParam("ws") String workspaceId, @Context UriInfo uriInfo) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_VIEWER);
    boolean noContent = uriInfo.getQueryParameters().containsKey("no-content");
    String userId = userContext.getUserId();

    List<TodoFileDto> result = new ArrayList<>();
    for (TodoFileDto file : todoService.listTodoFilesWithoutContent(access.directory())) {
      boolean hidden = settingsService.isFileHidden(userId, workspaceId, file.filename);
      TodoFileDto dto = file;
      if (!hidden && !noContent) {
        try {
          dto = TodoFileAnalyzer.addIcon(todoService.readTodoFile(access.directory(), file.filename));
        }
        catch (NoSuchFileException e) {
          continue; // deleted while listing
        }
      }
      dto.hidden = hidden;
      result.add(dto);
    }
    return settingsService.sortFiles(userId, workspaceId, result);
  }

  @GET
  @Path("/{filename}")
  @Operation(summary = "Read a file")
  @APIResponse(responseCode = "200", description = "The file, its version also in the ETag header", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TodoFileDto.class)))
  @APIResponse(responseCode = "404", description = "File or workspace not found")
  public Response get(@PathParam("ws") String workspaceId, @PathParam("filename") String filename) {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_VIEWER);
    try {
      TodoFileDto dto = TodoFileAnalyzer.addIcon(todoService.readTodoFile(access.directory(), filename));
      dto.hidden = settingsService.isFileHidden(userContext.getUserId(), workspaceId, filename);
      return Response.ok(dto).tag(dto.version).build();
    }
    catch (IOException e) {
      throw new ApiException(Response.Status.NOT_FOUND, "Todo file not found: " + filename);
    }
  }

  @POST
  @Path("/{filename}")
  @Consumes(MediaType.WILDCARD) // no request body
  @Operation(summary = "Create a file", description = "Needs editor rights. The new file is visible.")
  @APIResponse(responseCode = "201", description = "Created", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TodoFileDto.class)))
  @APIResponse(responseCode = "403", description = "Viewer only")
  @APIResponse(responseCode = "409", description = "The name is taken")
  public Response create(@PathParam("ws") String workspaceId, @PathParam("filename") String filename) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_EDITOR);
    if (todoService.todoFileExists(access.directory(), filename)) {
      throw new ApiException(Response.Status.CONFLICT, "Todo file already exists: " + filename);
    }

    TodoFileDto dto = new TodoFileDto(filename, "# " + filename + "\n\n<add a todo here>\n");
    todoService.saveTodoFile(access.directory(), dto, userContext.getUserId());
    TodoFileAnalyzer.addIcon(dto);
    // a name can be reused after a delete - the new file starts visible
    settingsService.setFileHidden(userContext.getUserId(), workspaceId, filename, false);
    dto.hidden = false;

    return Response.status(Response.Status.CREATED).entity(dto).tag(dto.version).build();
  }

  /**
   * Replaces the content. With If-Match (the version from GET/PUT) the file is only written if nobody changed it in
   * the meantime; otherwise 409.
   */
  @PUT
  @Path("/{filename}")
  @Consumes(MediaType.TEXT_PLAIN)
  @Operation(summary = "Replace the content of a file", description = "Body: the new content as text/plain. Send If-Match with the version from GET/PUT to detect conflicting edits. Needs editor rights.")
  @APIResponse(responseCode = "200", description = "Saved; the response carries the new version and the recomputed icon", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TodoFileDto.class)))
  @APIResponse(responseCode = "403", description = "Viewer only")
  @APIResponse(responseCode = "404", description = "The file was moved or deleted in the meantime")
  @APIResponse(responseCode = "409", description = "The file was changed in the meantime (If-Match mismatch)", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = ErrorResponseDto.class)))
  public Response update(@PathParam("ws") String workspaceId, @PathParam("filename") String filename, //
                         @HeaderParam(HttpHeaders.IF_MATCH) String ifMatch, String content) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_EDITOR);
    if (!todoService.todoFileExists(access.directory(), filename)) {
      throw new ApiException(Response.Status.NOT_FOUND, MOVED_OR_DELETED);
    }

    try {
      TodoFileDto dto = todoService.updateTodoFile(access.directory(), filename, content == null ? "" : content, parseEntityTag(ifMatch), userContext.getUserId());
      TodoFileAnalyzer.addIcon(dto);
      return Response.ok(dto).tag(dto.version).build();
    }
    catch (VersionConflictException e) {
      return Response.status(Response.Status.CONFLICT).tag(e.currentVersion).entity(new ErrorResponseDto(e.getMessage())).build();
    }
    catch (NoSuchFileException e) {
      throw new ApiException(Response.Status.NOT_FOUND, MOVED_OR_DELETED);
    }
  }

  @DELETE
  @Path("/{filename}")
  @Operation(summary = "Delete a file", description = "Moves it to the trash of the workspace, with its history. Needs editor rights.")
  @APIResponse(responseCode = "200", description = "The entry in the trash - its id is needed to restore the file", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TrashDto.TrashedFile.class)))
  @APIResponse(responseCode = "403", description = "Viewer only")
  @APIResponse(responseCode = "404", description = "Not found")
  public TrashDto.TrashedFile delete(@PathParam("ws") String workspaceId, @PathParam("filename") String filename) throws IOException {
    WorkspaceAccess.Access access = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_EDITOR);
    var positions = settingsService.positionsOf(access.memberIds(), workspaceId, filename);
    TrashInfoDto info;
    try {
      info = todoService.deleteTodoFile(access.directory(), filename, userContext.getUserId(), positions);
    }
    catch (NoSuchFileException e) {
      throw new ApiException(Response.Status.NOT_FOUND, MOVED_OR_DELETED);
    }
    settingsService.removeFile(access.memberIds(), workspaceId, filename);
    return trashResource.toDto(info);
  }

  /**
   * Copies a file within the workspace (under a new name) or into another workspace. Needs read access here and
   * editor rights in the target.
   */
  @POST
  @Path("/{filename}/copy")
  @Operation(summary = "Copy a file", description = "Within the workspace under a new name, or into another workspace. Needs read access here and editor rights in the target.")
  @APIResponse(responseCode = "201", description = "The copy", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TodoFileDto.class)))
  @APIResponse(responseCode = "403", description = "No editor rights in the target")
  @APIResponse(responseCode = "409", description = "The target name is taken")
  public Response copy(@PathParam("ws") String workspaceId, @PathParam("filename") String filename, WorkspaceRequests.Target request) throws IOException {
    WorkspaceAccess.Access source = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_VIEWER);
    WorkspaceAccess.Access target = requireTarget(request, workspaceId);
    TodoFileDto dto = transfer(source, filename, target, request.targetFilename, false);
    settingsService.setFileHidden(userContext.getUserId(), target.workspace().id, request.targetFilename, false);
    return Response.status(Response.Status.CREATED).entity(dto).build();
  }

  /**
   * Renames a file (same workspace) or moves it into another workspace. Needs editor rights in both.
   * A rename keeps every member's hidden flag and order position.
   */
  @POST
  @Path("/{filename}/move")
  @Operation(summary = "Rename or move a file", description = "Same workspace: rename (keeps every member's hidden flag and order). Other workspace: move. Needs editor rights in both.")
  @APIResponse(responseCode = "200", description = "The file at its new place", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TodoFileDto.class)))
  @APIResponse(responseCode = "403", description = "No editor rights")
  @APIResponse(responseCode = "409", description = "The target name is taken")
  public Response move(@PathParam("ws") String workspaceId, @PathParam("filename") String filename, WorkspaceRequests.Target request) throws IOException {
    WorkspaceAccess.Access source = workspaceAccess.require(workspaceId, WorkspaceDto.ROLE_EDITOR);
    WorkspaceAccess.Access target = requireTarget(request, workspaceId);
    TodoFileDto dto = transfer(source, filename, target, request.targetFilename, true);

    if (source.workspace().id.equals(target.workspace().id)) {
      settingsService.renameFile(source.memberIds(), workspaceId, filename, request.targetFilename);
    }
    else {
      settingsService.removeFile(source.memberIds(), workspaceId, filename);
    }
    return Response.ok(dto).build();
  }

  private WorkspaceAccess.Access requireTarget(WorkspaceRequests.Target request, String defaultWorkspace) {
    if (request == null || request.targetFilename == null) {
      throw new ApiException(Response.Status.BAD_REQUEST, "targetFilename is missing");
    }
    String targetWorkspace = request.targetWorkspace == null ? defaultWorkspace : request.targetWorkspace;
    request.targetWorkspace = targetWorkspace;
    request.targetFilename = request.targetFilename.trim();
    return workspaceAccess.require(targetWorkspace, WorkspaceDto.ROLE_EDITOR);
  }

  private TodoFileDto transfer(WorkspaceAccess.Access source, String filename, WorkspaceAccess.Access target, String targetName, boolean move) throws IOException {
    try {
      TodoFileDto dto = todoService.transferTodoFile(source.directory(), filename, target.directory(), targetName, move, userContext.getUserId());
      TodoFileAnalyzer.addIcon(dto);
      dto.hidden = false;
      return dto;
    }
    catch (NoSuchFileException e) {
      throw new ApiException(Response.Status.NOT_FOUND, MOVED_OR_DELETED);
    }
    catch (FileAlreadyExistsException e) {
      throw new ApiException(Response.Status.CONFLICT, "A file named \"" + targetName + "\" already exists there");
    }
  }

  /**
   * Strips the quotes (and a weak prefix) from an entity tag. Returns null for a missing header or "*".
   */
  private static String parseEntityTag(String header) {
    if (header == null || header.isBlank()) {
      return null;
    }
    String tag = header.trim();
    if (tag.equals("*")) {
      return null;
    }
    if (tag.startsWith("W/")) {
      tag = tag.substring(2);
    }
    if (tag.length() >= 2 && tag.startsWith("\"") && tag.endsWith("\"")) {
      tag = tag.substring(1, tag.length() - 1);
    }
    return tag;
  }
}
