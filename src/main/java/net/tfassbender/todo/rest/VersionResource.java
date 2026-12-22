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
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Map;

/**
 * Public: the application version (shown in the settings modal).
 */
@Tag(name = "Info")
@Path("/api/v1/version")
public class VersionResource {

  /** The project version of the Gradle build (gradle.properties). */
  @ConfigProperty(name = "quarkus.application.version")
  String applicationVersion;

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Operation(summary = "The application version")
  public Map<String, String> version() {
    return Map.of("version", applicationVersion);
  }
}
