package net.tfassbender.todo.rest;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.Cookie;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import net.tfassbender.todo.auth.AuthMode;
import net.tfassbender.todo.auth.SessionService;
import net.tfassbender.todo.auth.UserContext;
import net.tfassbender.todo.auth.UserStore;
import net.tfassbender.todo.dto.ErrorResponseDto;
import net.tfassbender.todo.dto.UserAccountDto;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Optional;
import java.util.Set;

/**
 * In auth mode "users" every request except the public auth endpoints needs a session token, either in the
 * {@value #SESSION_COOKIE} cookie (web) or as "Authorization: Bearer &lt;token&gt;" (Android app).
 */
@Provider
@Priority(Priorities.AUTHENTICATION)
public class AuthenticationFilter implements ContainerRequestFilter {

  public static final String SESSION_COOKIE = "todo_session";

  private static final Set<String> PUBLIC_PATHS = Set.of( //
          "/auth/status", "/auth/register", "/auth/verify", "/auth/resend-verification", //
          "/auth/login", "/auth/token", "/auth/forgot-password", "/auth/reset-password", //
          "/api/v1/version", "/api/v1/line-types");

  @ConfigProperty(name = "todo.auth.mode", defaultValue = "none")
  AuthMode authMode;

  @Inject
  SessionService sessionService;

  @Inject
  UserStore userStore;

  @Inject
  UserContext userContext;

  @Override
  public void filter(ContainerRequestContext requestContext) {
    if (authMode == AuthMode.NONE) {
      return;
    }

    // a valid token is also resolved on public paths, e.g. so /auth/status can tell who is logged in
    String token = extractToken(requestContext);
    Optional<UserAccountDto> account = sessionService.authenticate(token).flatMap(userStore::findById);
    account.ifPresent(a -> userContext.setAuthenticated(a, token));

    String path = requestContext.getUriInfo().getPath();
    if (account.isEmpty() && !PUBLIC_PATHS.contains(path)) {
      requestContext.abortWith(Response.status(Response.Status.UNAUTHORIZED) //
              .type(MediaType.APPLICATION_JSON) //
              .entity(new ErrorResponseDto("Not logged in")) //
              .build());
    }
  }

  private static String extractToken(ContainerRequestContext requestContext) {
    String authorization = requestContext.getHeaderString(HttpHeaders.AUTHORIZATION);
    if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
      return authorization.substring(7).trim();
    }
    Cookie cookie = requestContext.getCookies().get(SESSION_COOKIE);
    return cookie == null ? null : cookie.getValue();
  }
}
