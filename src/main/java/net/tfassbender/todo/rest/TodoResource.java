package net.tfassbender.todo.rest;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import net.tfassbender.todo.analyzer.TodoFileAnalyzer;
import net.tfassbender.todo.dto.ErrorResponseDto;
import net.tfassbender.todo.dto.TodoFileDto;
import net.tfassbender.todo.exception.VersionConflictException;
import net.tfassbender.todo.service.SettingsService;
import net.tfassbender.todo.service.TodoService;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Path("/todos")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class TodoResource {

  @Inject
  TodoService todoService;

  @Inject
  SettingsService settingsService;

  @ConfigProperty(name = "application.version")
  String applicationVersion;

  @GET
  public Response listTodos(@Context UriInfo uriInfo) {
    // The frontend sends "?no-content" without a value, which a boolean @QueryParam would read as false
    List<String> noContentValues = uriInfo.getQueryParameters().get("no-content");
    boolean noContent = noContentValues != null && !noContentValues.contains("false");
    try {
      List<TodoFileDto> files = noContent ? todoService.listTodoFilesWithoutContent() : todoService.listTodoFiles();
      return Response.ok(files).build();
    }
    catch (IOException e) {
      return Response.serverError().entity(new ErrorResponseDto("Failed to read todos: " + e.getMessage())).build();
    }
  }

  @GET
  @Path("/opened")
  public Response listOpenedTodos() {
    try {
      List<String> openedFiles = settingsService.getOpenedFiles();
      if (openedFiles.isEmpty()) {
        return Response.ok(List.of()).build(); // Return empty list if no files are opened
      }

      List<TodoFileDto> todos = todoService.listTodoFiles();
      List<TodoFileDto> openedTodos = filterAndSortTodos(todos, openedFiles);

      return Response.ok(openedTodos).build();
    }
    catch (IOException e) {
      return Response.serverError().entity(new ErrorResponseDto("Failed to read opened todos: " + e.getMessage())).build();
    }
  }

  private static List<TodoFileDto> filterAndSortTodos(List<TodoFileDto> todos, List<String> openedFiles) {
    // Create a map from filename to its index for quick lookup
    Map<String, Integer> filenameOrder = new HashMap<>();
    for (int i = 0; i < openedFiles.size(); i++) {
      filenameOrder.putIfAbsent(openedFiles.get(i), i);
    }

    // Filter and sort based on index in openedFiles
    return todos.stream() //
            .filter(todo -> filenameOrder.containsKey(todo.filename)) //
            .sorted(Comparator.comparingInt(todo -> filenameOrder.get(todo.filename))) //
            .toList();
  }

  @GET
  @Path("/{filename}")
  public Response getTodoFile(@PathParam("filename") String filename) {
    try {
      TodoFileDto dto = todoService.readTodoFile(filename);
      TodoFileAnalyzer.addIcon(dto);
      return Response.ok(dto).tag(dto.version).build();
    }
    catch (IOException e) {
      return Response.status(Response.Status.NOT_FOUND).entity(new ErrorResponseDto("Todo not found: " + e.getMessage())).build();
    }
  }

  @POST
  @Path("/opened/{filename}")
  @Consumes(MediaType.WILDCARD) // no request body
  public Response openTodoFile(@PathParam("filename") String filename) {
    try {
      TodoFileDto dto = todoService.readTodoFile(filename);
      TodoFileAnalyzer.addIcon(dto);

      settingsService.openFile(filename);

      return Response.ok(dto).tag(dto.version).build();
    }
    catch (IOException e) {
      return Response.status(Response.Status.NOT_FOUND).entity(new ErrorResponseDto("Todo file to open not found: " + e.getMessage())).build();
    }
  }

  @DELETE
  @Path("/opened/{filename}")
  public Response closeTodoFile(@PathParam("filename") String filename) {
    settingsService.closeFile(filename);

    return Response.ok().build();
  }

  @PUT
  @Path("/order")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response updateTodoOrder(List<String> filenames) {
    if (filenames == null || filenames.isEmpty()) {
      return Response.status(Response.Status.BAD_REQUEST).entity(new ErrorResponseDto("Filenames list must not be empty")).build();
    }

    // Validate that all filenames exist
    for (String filename : filenames) {
      if (!todoService.todoFileExists(filename)) {
        return Response.status(Response.Status.NOT_FOUND).entity(new ErrorResponseDto("File not found: " + filename)).build();
      }
    }

    settingsService.setOpenedFiles(filenames);

    return Response.ok().build();
  }

  /**
   * Replaces the content of a todo file.
   * <p>
   * If the request carries an If-Match header with the version from a previous GET/PUT, the file is only written
   * if it still has that version. Otherwise the response is 409 Conflict and the file stays unchanged.
   */
  @PUT
  @Path("/{filename}")
  @Consumes(MediaType.TEXT_PLAIN)
  public Response updateTodo(@PathParam("filename") String filename, @HeaderParam(HttpHeaders.IF_MATCH) String ifMatch, String content) {
    if (!todoService.todoFileExists(filename)) {
      return Response.status(Response.Status.NOT_FOUND) //
              .entity(new ErrorResponseDto("Todo file to update not found: " + filename + " - use POST to create a new one.")) //
              .build();
    }

    try {
      TodoFileDto dto = todoService.updateTodoFile(filename, content == null ? "" : content, parseEntityTag(ifMatch));
      TodoFileAnalyzer.addIcon(dto); // analyze the icon to send it back updated

      return Response.ok(dto).tag(dto.version).build();
    }
    catch (VersionConflictException e) {
      return Response.status(Response.Status.CONFLICT).tag(e.currentVersion).entity(new ErrorResponseDto(e.getMessage())).build();
    }
    catch (IOException e) {
      return Response.status(Response.Status.INTERNAL_SERVER_ERROR).entity(new ErrorResponseDto("Failed to update todo: " + e.getMessage())).build();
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

  @POST
  @Path("/{filename}")
  @Consumes(MediaType.WILDCARD) // no request body
  public Response createTodo(@PathParam("filename") String filename) {
    if (filename == null || filename.isBlank()) {
      return Response.status(Response.Status.BAD_REQUEST).entity(new ErrorResponseDto("Filename must not be empty")).build();
    }
    if (todoService.todoFileExists(filename)) {
      return Response.status(Response.Status.CONFLICT).entity(new ErrorResponseDto("Todo file already exists: " + filename)).build();
    }

    try {
      TodoFileDto dto = new TodoFileDto(filename, "# " + filename + "\n\n<add a todo here>\n");
      todoService.saveTodoFile(dto);
      TodoFileAnalyzer.addIcon(dto);

      // add the new file to the opened files in settings
      settingsService.openFile(filename);

      return Response.status(Response.Status.CREATED).entity(dto).tag(dto.version).build();
    }
    catch (IOException e) {
      return Response.status(Response.Status.INTERNAL_SERVER_ERROR).entity(new ErrorResponseDto("Failed to create todo: " + e.getMessage())).build();
    }
  }

  @GET
  @Path("/version")
  public Response getVersion() {
    if (applicationVersion == null || applicationVersion.isBlank()) {
      return Response.status(Response.Status.INTERNAL_SERVER_ERROR).entity(new ErrorResponseDto("Application version is not set")).build();
    }

    // return response in a map, so it's parsed as JSON
    return Response.ok(Map.of("version", applicationVersion)).build();
  }
}
