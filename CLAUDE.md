# CLAUDE.md

Guidance for Claude Code when working in this repository.

## What this is

A single-user, self-hosted TODO editor. Quarkus REST backend serving plain `.todo`
text files from a directory on disk, plus a vanilla-JS frontend built around
CodeMirror 5. No database, no build step for the frontend, no framework.

## Build & run

```bash
./gradlew quarkusBuild                   # build
./gradlew quarkusDev                     # dev mode, live reload, port 4711
./gradlew test                           # JUnit 5 + RestAssured tests
cd build/quarkus-app && java -jar quarkus-run.jar
```

Use the wrapper (Gradle 8.14): Quarkus 3.33 does not build with older Gradle versions
such as a system-wide 8.7.

The version of the server **and** the app is `version` in `gradle.properties` - bump it there on
release. Both apps show it in their settings.

Android app: a separate Gradle build in `android/` (own wrapper, Android Studio's JDK);
commands and structure are in `android/README.md`. It loads the line type rules from the
server and its unit tests read `src/main/resources/line-types.json`, so a rule change is
tested there as well.

`scripts/start-server.sh` / `scripts/stop-server.sh` wrap the production start.
The app listens on `http://localhost:4711`.

Frontend files are static resources under `src/main/resources/META-INF/resources/`
and are served directly — a browser reload is enough in dev mode, no rebuild.

## Configuration

`src/main/resources/application.properties` holds the defaults. In production the
values are overridden by `build/quarkus-app/config/application.properties`
(not in git). `config/application.properties.example` explains the settings for both modes
and is part of the release zip - keep it up to date.

- `todos.path` — directory holding the `.todo` files. Settings live in
  `<todos.path>/.settings/todo-settings.json`.
- `todo.auth.mode` — `none` (no login, `todos.path` is the only workspace) or
  `users` (email/password accounts). `todo.auth.password` is gone; it only logs a warning.
- `todo.admin.email` — in `users` mode the account with this email is the admin.
  The role is not stored but derived from this setting. The admin email can always
  register, and the admin account takes over the files already in `todos.path`.
- `todo.registration.enabled` — self-registration for everyone else in `users` mode.
- `todo.session.idle-timeout` (default `14d`), `todo.session.cookie-secure`,
  `todo.public-url` (links in mails), `quarkus.mailer.*` (SMTP; mocked in dev/test).
- `todos.backup.days` — how long earlier versions (`.history/`) and deleted files
  (`.trash/`) are kept.

## Architecture

**Backend** (`src/main/java/net/tfassbender/todo/`)

The REST API is under `/api/v1` (plus `/auth`):

- `rest/WorkspaceResource` — `/api/v1/workspaces`: list (personal first, with the
  user's role and members' display names), create, rename, delete, members (add
  by exact email, change role, remove/leave). Sharing is 404 in mode `none`.
- `rest/WorkspaceTodoResource` — `/api/v1/workspaces/{ws}/todos`: list (with
  `hidden` flag, hidden files without content, in the user's order), read, create,
  update (`PUT`, body `text/plain`, `If-Match`), delete, `/{file}/copy`,
  `/{file}/move` (rename = move within the workspace).
- `rest/HistoryResource` — `…/todos/{file}/history`: list, read and restore earlier
  versions. `rest/TrashResource` — `/api/v1/workspaces/{ws}/trash`: list, read and
  restore deleted files. Viewers can read both, restoring needs editor rights.
- `rest/SettingsResource` — `/api/v1/settings`: hidden files/workspaces and
  the sidebar order of the current user. `rest/VersionResource` — `/api/v1/version`,
  `rest/LineTypesResource` — `/api/v1/line-types` (both public).
- OpenAPI: `rest/TodoApiDefinition` (info, tags, security schemes) plus
  `@Operation`/`@APIResponse` on every endpoint. Served at `/api/v1/openapi`
  (public), Swagger UI in dev mode at `/q/swagger-ui`. Every build writes
  `doc/api/openapi.yaml|json` — commit them with API changes, they are the
  contract for the Android app.
- `workspace/WorkspaceAccess` — role check for every workspace request
  (viewer < editor < owner). Non-members get 404, too low a role 403.
- `rest/AuthenticationResource` — `/auth/*`: status (public, tells the frontend the
  mode), register, verify, resend-verification, login (cookie), token (Bearer, for
  the app), logout, logout-all, forgot/reset/change-password, change-name, delete-account.
  Everything but `status` is 404 in mode `none`.
- `rest/AuthenticationFilter` — in mode `users`, resolves the session from the
  `todo_session` cookie or `Authorization: Bearer` into the request-scoped
  `auth/UserContext`; 401 except for the public auth paths and `/api/v1/version`.
- `auth/` — `AccountService` (registration, verification, login, reset, deletion;
  enumeration-safe answers), `UserStore`, `SessionService` (hashed tokens, sliding
  expiry), `OneTimeTokenService`, `RateLimiter` (in memory), `MailService`.
- `workspace/WorkspaceService` — workspace metadata (name, members with roles) and
  the id → directory mapping. Workspace `default` is `todos.path` itself (the only
  one in mode `none`; in mode `users` the admin's personal workspace). Others are
  `workspaces/<uuid>/` with a `workspace.json`. A personal workspace can't be
  shared, renamed, hidden or deleted; every workspace keeps at least one owner.
- `storage/` — `AtomicFiles` and `JsonFiles`: every store writes temp file + move.
- `TodoService` takes the workspace directory as a parameter and never reads
  `todos.path`.
- `service/TodoService` — file I/O. A todo's *filename* never carries the
  `.todo` extension anywhere in the API or the frontend; the service adds it.
  Every path goes through `resolveTodoFile()`, which rejects `/`, `\`, control
  characters and anything that resolves outside `todos.path` (400 via
  `InvalidFilenameExceptionMapper`). Writes are atomic (temp file + move).
  `version` is a hash of the content, used for conflict detection.
- `service/HistoryStore` — versions in `<workspace>/.history/<file>.todo/`. Not every
  save is a version: the old content is kept when an editing session begins (10 minutes
  without a change, another user, or after an hour). The file's modification time is the
  time of the last edit. The history follows renames, moves and the trash.
  `service/TrashStore` — deleted files in `<workspace>/.trash/<id>/`, with their history
  and their place in the members' lists. Both are only called by `TodoService`, under its
  write lock, and drop expired entries when used and at startup.
- `service/SettingsService` — per-user view settings: `hiddenFiles` and `fileOrder`
  per workspace, `hiddenWorkspaces`. New files are visible. User id `null` = mode
  `none` (`.settings/todo-settings.json`), otherwise `users/<id>/settings.json`.
  Settings files of version 2 (`openedFiles`) are migrated when loaded: files that
  were not open become hidden. Rename/delete/move update all members' settings.
  Synchronized; never hands out its lists.
- `analyzer/TodoFileAnalyzer` — classifies each line with the rules from
  `src/main/resources/line-types.json` and picks the file icon (important >
  question > todo > done). Pure static utility, unit tested against the examples
  in the JSON.
- `startup/TodoStartupInitializer` — creates directories, removes expired sessions
  and old backups.

**Frontend** (`src/main/resources/META-INF/resources/`)

Six plain scripts sharing globals, loaded in order and with no module system:

- `code_mirror_editor.js` — creates the CodeMirror instance, exposes it as
  `window.cm` / `editor`, owns `toggleLinePrefix()` and `addHighlighting()`,
  and auto-saves on change through a 300 ms debounce.
- `file_handling.js` — state (`workspaces`, `filesByWorkspace`, `currentFile` with
  `workspaceId` + `filename`, `showHidden`), `loadWorkspaces()`, the sidebar (one
  group per workspace, the personal one first, "Edit visibility" mode with
  checkboxes), select, save, drag-and-drop within a group (SortableJS), viewer mode
  (`applyEditPermission()`: read-only editor + banner), the header above the editor
  (`renderFileHeader()`, `showSaveStatus()`). Change `hasUnsavedChanges` only through
  `setUnsavedChanges()`, so the save status stays correct. The last open file is kept per
  user in `sessionStorage` / `localStorage` and opened again at startup.
- `file_actions.js` — workspace menu (new file, show/hide all, edit) and file menu (⋮ / right click: rename, copy, move, share, hide,
  delete), the rename/copy/move/share dialog, new-workspace and workspace dialogs.
- `history.js` — history of a file (a second, read-only CodeMirror in place of the real
  editor, so nothing in it can be saved by accident; `diffLines()` is the same algorithm as
  the app's `LineDiff`) and the trash dialog. `closeHistory()` before another file is shown.
- `functions.js` — other modals (new file, error, conflict, settings, account),
  sidebar collapse, toolbar buttons. Ask with `showConfirmModal()`, never with the
  browser's `confirm()` / `alert()`. `showToast()` shows short messages, e.g. with "Undo".
- `search.js` — client-side search over the visible files of all workspaces.

At startup `file_handling.js` asks `/auth/status`; in mode `users` without a session
it redirects to `login.html`, otherwise it shows the account section in the settings
modal (`showAccount()` in `functions.js`) and loads the files.

Auth pages (mode `users`): `login.html`, `register.html`, `verify.html` and
`reset-password.html` share `theme.css`, `auth.css` and `auth.js` (the page is chosen by
`<body data-page>`). The mails link to `verify.html?token=` and
`reset-password.html?token=`.

CodeMirror, Font Awesome and SortableJS come from CDNs in `index.html`.

## Todo file format

Line type is decided by the line's prefix. The rules exist **once**, in
`src/main/resources/line-types.json`: ordered regex patterns (a subset that works
the same in Java, JS and Kotlin), the prefix a client writes for each type, the CSS
class per type, and example lines with their expected type. `TodoFileAnalyzer` (icons) reads the file; the web editor
(`addHighlighting()`) and the Android app load it from `/api/v1/line-types`.
`TodoFileAnalyzerTest` checks every example - add one when you add a rule.

| Prefix | Meaning |
|--------|---------|
| `# ` … `#### ` | headlines, levels 1–4 |
| `! ` | important |
| `? ` | question |
| `/ ` | done |
| `// ` | comment |
| `/- ` | struck |
| `//- ` | struck comment |
| `> ` | result / answer |
| anything else | open todo |

Styling: `theme.css` holds the colors (CSS variables, the same as `AppColors` in the
Android app), buttons (`.primary`, `.danger`, `.ghost`) and fields, and is shared by all
pages. On top of it, `editor_highlighting.css` has the CodeMirror theme `todo` and the line
types, `styles.css` the rest of the editor page and `auth.css` the account pages. Use the
variables instead of new color values.

## Conventions

- Java 17, two-space indent, `settings/java_format.xml` is the IntelliJ profile.
- DTOs are public-field classes serialized by Jackson — keep them that way,
  records would change the JSON contract handling.
- Errors go back as `ErrorResponseDto` with an `errorMessage` field; the frontend
  reads that field in `parseJsonResponse()` and shows the error modal.
- Escape filenames in CSS selectors with `CSS.escape()` — they may contain spaces.
- Tests: JUnit 5. `TodoFileAnalyzerTest` (unit), `WorkspaceTodoResourceTest` and
  `OpenApiTest` (mode `none`), `UsersModeTest`, `RegistrationDisabledTest` and `SharingTest` (mode
  `users`, mails via `MockMailbox`). Each `@QuarkusTest` runs against its own temp directory through
  a test profile.

## Gotchas

- Saving is implicit. Every editor change triggers a `PUT` after 300 ms; there is
  no save button and `Ctrl-S` is deliberately a no-op.
- The `PUT .../todos/{filename}` response carries the recomputed icon — the frontend
  relies on that to refresh the sidebar icon. A 404 on save means the file was
  moved or deleted by someone else; the text stays in the editor.
- CodeMirror's `readOnly` only blocks typing. Code that changes the document
  through the API (`toggleLinePrefix()`, shortcuts) must check it itself.
- Conflict detection: GET/PUT return the file's `version` (also as `ETag`). A PUT
  with `If-Match` gets 409 if the file changed in the meantime; without `If-Match`
  it overwrites. The frontend runs saves one after another (`pendingSaves`) so each
  PUT carries the version from the previous one, and on 409 shows the conflict
  modal (keep mine / load theirs).
- Switching, renaming, moving or deleting a file flushes the pending save first
  (`flushSaves()`).
- On Windows `Files.move` ignores a rename that only changes the case, so
  `TodoService.transferTodoFile()` goes through a temporary name.
- Mobile layout: below 768 px (`@media (max-width: 768px)` in `styles.css` and
  `editor_highlighting.css`) the sidebar becomes an overlay drawer opened via the
  collapse/expand buttons; it closes after choosing a file or tapping beside it. `@media (hover: none)` keeps the file menu button
  visible on touch screens. The prefix-toggle toolbar is on by default for touch
  devices (`showTouchButtons` in `localStorage`).
- Expired session: `parseJsonResponse()` calls `handleUnauthorized()` on 401. Without
  unsaved changes it redirects to the login page; with unsaved changes
  (`hasUnsavedChanges`) it shows a modal to log in in a new tab
  (`login.html?then=close`), so the edits stay in the editor and are saved with
  the next change. `reloadCurrentFile()` retries the save instead of reloading
  while `hasUnsavedChanges` is set.
- Static files are served with `Cache-Control: no-cache` (revalidated on every load), because
  the frontend has no versioned file names - keep it that way. `max-age=0` isn't enough:
  Cloudflare then delivers old files after an update. Behind Cloudflare, browsers may still keep
  styles and scripts for 4 hours (see `doc/deployment.md`).
- Leaving the tab flushes the pending save; returning reloads the current file
  (`visibilitychange` / `pageshow` in `file_handling.js`), because the file may
  have been edited on another device.

## Project documentation

`doc/` holds working notes that are not code:

- `doc/deployment.md` — production config for mode `users` behind cloudflared
  (bind to 127.0.0.1, trusted proxy headers, SMTP), first start, data layout.
- `doc/bugs.md` — known bugs and risks from the code analysis. Check items off or
  remove them when fixed.
- `doc/enhancements.md` — ideas for the future, not planned as next steps.
- `doc/user-management-and-android-plan.md` — the agreed concept for auth modes,
  sessions, workspaces/sharing and the Android app, with implementation phases.
- `doc/mockups/` — Android UI mockup screenshots: `android-b-text-editor.png`
  is the main view, `android-c-hybrid.png` the optional view,
  `android-a-list.png` a rejected variant kept for reference.
