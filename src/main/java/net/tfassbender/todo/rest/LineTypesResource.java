package net.tfassbender.todo.rest;

import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirements;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import net.tfassbender.todo.analyzer.TodoFileAnalyzer;
import net.tfassbender.todo.dto.LineTypesDto;

/**
 * Public: the rules that classify the lines of a todo file. Clients style lines with them instead of implementing the
 * prefixes themselves.
 */
@Tag(name = "Info")
@Path("/api/v1/line-types")
public class LineTypesResource {

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Operation(summary = "The rules that classify the lines of a todo file", description = "Ordered prefix patterns with examples - style lines with these instead of implementing the prefixes in the client.")
  public LineTypesDto lineTypes() {
    return TodoFileAnalyzer.getLineTypes();
  }
}
