package net.tfassbender.todo.rest;

import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirements;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import io.vertx.core.http.HttpServerRequest;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import net.tfassbender.todo.auth.AccountService;
import net.tfassbender.todo.auth.AuthMode;
import net.tfassbender.todo.auth.RateLimiter;
import net.tfassbender.todo.auth.SessionService;
import net.tfassbender.todo.auth.UserContext;
import net.tfassbender.todo.auth.UserStore;
import net.tfassbender.todo.dto.AuthRequests;
import net.tfassbender.todo.dto.UserAccountDto;
import net.tfassbender.todo.dto.UserDto;
import net.tfassbender.todo.exception.ApiException;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Account endpoints of auth mode "users". In mode "none" only /auth/status answers, everything else is 404.
 * <p>
 * The web app logs in with /auth/login and gets an HttpOnly cookie. Other clients (the Android app) use /auth/token
 * and send the token as "Authorization: Bearer &lt;token&gt;".
 */
@Tag(name = "Auth")
@Path("/auth")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class AuthenticationResource {

  private static final Duration RATE_WINDOW_SHORT = Duration.ofMinutes(15);
  private static final Duration RATE_WINDOW_LONG = Duration.ofHours(1);
  /**
   * Browsers cap cookie lifetimes at 400 days. The server decides about expiry (sliding idle timeout), so the cookie
   * itself can live that long.
   */
  private static final long COOKIE_MAX_AGE_SECONDS = Duration.ofDays(400).toSeconds();

  @ConfigProperty(name = "todo.auth.mode", defaultValue = "none")
  AuthMode authMode;

  @ConfigProperty(name = "todo.session.cookie-secure", defaultValue = "true")
  boolean cookieSecure;

  @Inject
  AccountService accountService;

  @Inject
  SessionService sessionService;

  @Inject
  RateLimiter rateLimiter;

  @Inject
  UserContext userContext;

  @Inject
  UserStore userStore;

  @Context
  HttpServerRequest httpRequest;

  /**
   * Public: tells the frontend which auth mode is active and who is logged in.
   */
  @GET
  @Path("/status")
  @Operation(summary = "Auth mode and the logged-in user (public)", description = "authMode is none or users; in mode users also registrationOpen and user (null if not logged in).")
  public Map<String, Object> status() {
    Map<String, Object> status = new HashMap<>();
    status.put("authMode", authMode.name().toLowerCase());
    if (authMode == AuthMode.USERS) {
      status.put("registrationOpen", accountService.isRegistrationOpen());
      UserAccountDto account = userContext.getAccount();
      status.put("user", account == null ? null : accountService.toDto(account));
    }
    return status;
  }

  @POST
  @Path("/register")
  @Operation(summary = "Register an account", description = "Sends a confirmation mail. Answers the same whether or not the email already has an account.")
  @APIResponse(responseCode = "202", description = "Accepted")
  @APIResponse(responseCode = "403", description = "Registration is disabled")
  @APIResponse(responseCode = "429", description = "Too many attempts")
  public Response register(AuthRequests.Register request) {
    requireUsersMode();
    limit("register-ip:" + clientIp(), 5, RATE_WINDOW_LONG);
    AuthRequests.Register body = request == null ? new AuthRequests.Register() : request;

    accountService.register(body.email, body.displayName, body.password);

    // the same answer whether or not the email already has an account
    return message(Response.Status.ACCEPTED, "Please check your mails and confirm your email address.");
  }

  @POST
  @Path("/verify")
  @Operation(summary = "Confirm the email address with the token from the mail")
  @APIResponse(responseCode = "400", description = "Invalid or expired token")
  public Response verify(AuthRequests.Token request) {
    requireUsersMode();
    limit("token-ip:" + clientIp(), 20, RATE_WINDOW_LONG);

    accountService.verifyEmail(request == null ? null : request.token);
    return message(Response.Status.OK, "Your email address is confirmed. You can log in now.");
  }

  @POST
  @Path("/resend-verification")
  @Operation(summary = "Send the confirmation mail again")
  @APIResponse(responseCode = "202", description = "Accepted (also for unknown emails)")
  public Response resendVerification(AuthRequests.Email request) {
    requireUsersMode();
    String email = request == null ? null : UserStore.normalizeEmail(request.email);
    limit("mail-ip:" + clientIp(), 5, RATE_WINDOW_LONG);
    limit("mail-email:" + email, 3, RATE_WINDOW_LONG);

    accountService.resendVerification(email);
    return message(Response.Status.ACCEPTED, "If there is an unconfirmed account for this address, we sent a new link.");
  }

  /**
   * Web login: the session token is set as an HttpOnly cookie and not returned in the body.
   */
  @POST
  @Path("/login")
  @Operation(summary = "Log in (web)", description = "Sets the HttpOnly session cookie; the body is the user.")
  @APIResponse(responseCode = "200", description = "Logged in", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = UserDto.class)))
  @APIResponse(responseCode = "401", description = "Wrong email or password")
  @APIResponse(responseCode = "403", description = "Email not confirmed yet")
  @APIResponse(responseCode = "429", description = "Too many failed attempts")
  public Response login(AuthRequests.Login request) {
    String token = doLogin(request);
    return Response.ok(currentUser(token)).header("Set-Cookie", sessionCookie(token, COOKIE_MAX_AGE_SECONDS)).build();
  }

  /**
   * App login: the session token is returned in the body, to be sent as a Bearer token.
   */
  @POST
  @Path("/token")
  @Operation(summary = "Log in (apps)", description = "Returns {token, user}. Send the token as Authorization: Bearer.")
  @APIResponse(responseCode = "401", description = "Wrong email or password")
  @APIResponse(responseCode = "403", description = "Email not confirmed yet")
  @APIResponse(responseCode = "429", description = "Too many failed attempts")
  public Response token(AuthRequests.Login request) {
    String token = doLogin(request);
    return Response.ok(Map.of("token", token, "user", currentUser(token))).build();
  }

  @POST
  @Path("/logout")
  @Consumes(MediaType.WILDCARD) // no request body
  @Operation(summary = "End this session")
  @SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
  public Response logout() {
    requireUsersMode();
    sessionService.deleteSession(userContext.getSessionToken());
    return Response.ok().header("Set-Cookie", sessionCookie("", 0)).build();
  }

  /**
   * Ends the sessions on all devices, including this one.
   */
  @POST
  @Path("/logout-all")
  @Consumes(MediaType.WILDCARD) // no request body
  @Operation(summary = "End all sessions of the user, including this one")
  @SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
  public Response logoutAll() {
    requireUsersMode();
    sessionService.deleteAllSessionsOf(userContext.getUserId());
    return Response.ok().header("Set-Cookie", sessionCookie("", 0)).build();
  }

  @POST
  @Path("/forgot-password")
  @Operation(summary = "Send a password reset link (valid for one hour)")
  @APIResponse(responseCode = "202", description = "Accepted (also for unknown emails)")
  public Response forgotPassword(AuthRequests.Email request) {
    requireUsersMode();
    String email = request == null ? null : UserStore.normalizeEmail(request.email);
    limit("mail-ip:" + clientIp(), 5, RATE_WINDOW_LONG);
    limit("mail-email:" + email, 3, RATE_WINDOW_LONG);

    accountService.forgotPassword(email);
    return message(Response.Status.ACCEPTED, "If there is an account for this address, we sent a link to reset the password.");
  }

  @POST
  @Path("/reset-password")
  @Operation(summary = "Set a new password with the token from the mail", description = "Ends all sessions.")
  @APIResponse(responseCode = "400", description = "Invalid or expired token, or password too short")
  public Response resetPassword(AuthRequests.ResetPassword request) {
    requireUsersMode();
    limit("token-ip:" + clientIp(), 20, RATE_WINDOW_LONG);
    AuthRequests.ResetPassword body = request == null ? new AuthRequests.ResetPassword() : request;

    accountService.resetPassword(body.token, body.password);
    return message(Response.Status.OK, "Your password was changed. Please log in again on all devices.");
  }

  @POST
  @Path("/change-name")
  @Operation(summary = "Change the display name", description = "The name the other members of shared workspaces see. The sessions stay valid.")
  @SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
  @APIResponse(responseCode = "200", description = "The user with the new name", content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = UserDto.class)))
  @APIResponse(responseCode = "400", description = "The name is empty or longer than 100 characters")
  public Response changeName(AuthRequests.DisplayName request) {
    requireUsersMode();
    return Response.ok(accountService.changeDisplayName(userContext.getAccount(), request == null ? null : request.displayName)).build();
  }

  /**
   * Changes the password and ends all sessions, including this one.
   */
  @POST
  @Path("/change-password")
  @Operation(summary = "Change the password", description = "Ends all sessions, including this one.")
  @SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
  @APIResponse(responseCode = "403", description = "The current password is wrong")
  public Response changePassword(AuthRequests.ChangePassword request) {
    requireUsersMode();
    limit("password-user:" + userContext.getUserId(), 10, RATE_WINDOW_SHORT);
    AuthRequests.ChangePassword body = request == null ? new AuthRequests.ChangePassword() : request;

    accountService.changePassword(userContext.getAccount(), body.currentPassword, body.newPassword);
    return Response.ok(Map.of("message", "Your password was changed. Please log in again on all devices.")) //
            .header("Set-Cookie", sessionCookie("", 0)) //
            .build();
  }

  /**
   * Deletes the account and every workspace it owns, with all files.
   */
  @POST
  @Path("/delete-account")
  @Operation(summary = "Delete the account", description = "Deletes the personal workspace and the shared workspaces the user is the only owner of.")
  @SecurityRequirements({@SecurityRequirement(name = TodoApiDefinition.BEARER), @SecurityRequirement(name = TodoApiDefinition.COOKIE)})
  @APIResponse(responseCode = "403", description = "The password is wrong")
  @APIResponse(responseCode = "409", description = "The admin can't be deleted while other accounts exist")
  public Response deleteAccount(AuthRequests.Password request) {
    requireUsersMode();
    limit("password-user:" + userContext.getUserId(), 10, RATE_WINDOW_SHORT);

    accountService.deleteAccount(userContext.getAccount(), request == null ? null : request.password);
    return Response.ok().header("Set-Cookie", sessionCookie("", 0)).build();
  }

  private String doLogin(AuthRequests.Login request) {
    requireUsersMode();
    AuthRequests.Login body = request == null ? new AuthRequests.Login() : request;
    String email = UserStore.normalizeEmail(body.email);
    // only failed logins count, so logging in on many devices never locks anyone out
    String ipKey = "login-ip:" + clientIp();
    String emailKey = "login-email:" + email;
    if (rateLimiter.isBlocked(ipKey, 50, RATE_WINDOW_SHORT) || rateLimiter.isBlocked(emailKey, 10, RATE_WINDOW_SHORT)) {
      throw ApiException.tooManyRequests();
    }

    String deviceLabel = body.deviceLabel != null ? body.deviceLabel : httpRequest.getHeader("User-Agent");
    try {
      return accountService.login(email, body.password, deviceLabel);
    }
    catch (ApiException e) {
      if (e.status.getStatusCode() == Response.Status.UNAUTHORIZED.getStatusCode()) {
        rateLimiter.recordFailure(ipKey);
        rateLimiter.recordFailure(emailKey);
      }
      throw e;
    }
  }

  private UserDto currentUser(String token) {
    return sessionService.authenticate(token).flatMap(userStore::findById).map(accountService::toDto).orElseThrow();
  }

  private String sessionCookie(String value, long maxAgeSeconds) {
    return AuthenticationFilter.SESSION_COOKIE + "=" + value //
            + "; Path=/; HttpOnly; SameSite=Strict; Max-Age=" + maxAgeSeconds //
            + (cookieSecure ? "; Secure" : "");
  }

  private void requireUsersMode() {
    if (authMode != AuthMode.USERS) {
      throw new ApiException(Response.Status.NOT_FOUND, "User management is disabled (todo.auth.mode=none)");
    }
  }

  private void limit(String key, int maxAttempts, Duration window) {
    if (!rateLimiter.tryAcquire(key, maxAttempts, window)) {
      throw ApiException.tooManyRequests();
    }
  }

  private String clientIp() {
    // with quarkus.http.proxy.proxy-address-forwarding=true this is the client's address behind the reverse proxy
    return httpRequest.remoteAddress() == null ? "unknown" : httpRequest.remoteAddress().hostAddress();
  }

  private static Response message(Response.Status status, String message) {
    return Response.status(status).entity(Map.of("message", message)).build();
  }
}
