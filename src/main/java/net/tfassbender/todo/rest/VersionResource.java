package net.tfassbender.todo.rest;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Map;

/**
 * Public: the application version (shown in the settings modal).
 */
@Path("/api/v1/version")
public class VersionResource {

  @ConfigProperty(name = "application.version")
  String applicationVersion;

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  public Map<String, String> version() {
    return Map.of("version", applicationVersion);
  }
}
