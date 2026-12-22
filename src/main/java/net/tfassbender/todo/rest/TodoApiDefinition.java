package net.tfassbender.todo.rest;

import jakarta.ws.rs.core.Application;
import org.eclipse.microprofile.openapi.annotations.OpenAPIDefinition;
import org.eclipse.microprofile.openapi.annotations.enums.SecuritySchemeIn;
import org.eclipse.microprofile.openapi.annotations.enums.SecuritySchemeType;
import org.eclipse.microprofile.openapi.annotations.info.Info;
import org.eclipse.microprofile.openapi.annotations.security.SecurityScheme;
import org.eclipse.microprofile.openapi.annotations.security.SecuritySchemes;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * Top-level OpenAPI description (served at /api/v1/openapi, also written to doc/api/ by the build).
 * No @ApplicationPath: the resources keep their paths.
 */
@OpenAPIDefinition( //
        info = @Info(title = "TODO Organizer API", version = "1", description = """
                REST API of the TODO organizer, used by the web frontend and the Android app.

                **Auth modes.** With `todo.auth.mode=none` there is no login and exactly one workspace, `default`. \
                With `todo.auth.mode=users` every endpoint except the public ones needs a session: the web app gets \
                an HttpOnly cookie from `POST /auth/login`, apps get a token from `POST /auth/token` and send it as \
                `Authorization: Bearer <token>`. Sessions expire after `todo.session.idle-timeout` without requests. \
                `GET /auth/status` tells which mode is active.

                **Files** are identified by workspace id and filename (without the `.todo` extension). \
                Filenames must not contain `/`, `\\` or control characters.

                **Conflicts.** GET and PUT return the file's `version` (also as `ETag`). Send it back in `If-Match` \
                on PUT: if someone changed the file in the meantime, the answer is 409 and nothing is written.

                **Errors** come as `{"errorMessage": "..."}`. Workspaces the user is no member of answer 404, \
                too low a role 403, too many attempts 429."""), //
        tags = { //
                @Tag(name = "Auth", description = "Accounts and sessions (auth mode users)"), //
                @Tag(name = "Workspaces", description = "Workspaces and their members"), //
                @Tag(name = "Todos", description = "The todo files of a workspace"), //
                @Tag(name = "History", description = "Earlier versions of a file"), //
                @Tag(name = "Trash", description = "The deleted files of a workspace"), //
                @Tag(name = "Settings", description = "The current user's view: hidden files and workspaces, file order"), //
                @Tag(name = "Info", description = "Public information: version and line type rules")})
@SecuritySchemes({ //
        @SecurityScheme(securitySchemeName = TodoApiDefinition.BEARER, type = SecuritySchemeType.HTTP, scheme = "bearer", //
                description = "Token from POST /auth/token (apps)"), //
        @SecurityScheme(securitySchemeName = TodoApiDefinition.COOKIE, type = SecuritySchemeType.APIKEY, //
                in = SecuritySchemeIn.COOKIE, apiKeyName = AuthenticationFilter.SESSION_COOKIE, //
                description = "Session cookie from POST /auth/login (web)")})
public class TodoApiDefinition extends Application {

  public static final String BEARER = "bearer";
  public static final String COOKIE = "cookie";
}
