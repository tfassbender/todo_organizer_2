# Plan: User Management, Sharing and Android App

Status: all phases implemented (2026-12-22). Ideas for the future are in
[enhancements.md](enhancements.md). Related: mockups in [mockups/](mockups/).

## Goals

- Keep the tool usable as today's standalone single-user app.
- Optionally run it on a server with multiple users who log in with email and password.
- Let users share todo files through workspaces, with owner, editor and viewer roles.
- Build an Android app that uses the same REST backend, with a UI designed for phones.

## 1. Auth modes

One config switch, two code paths:

- `todo.auth.mode=none`: today's behaviour, with no login. There is one implicit
  user and one default workspace, which is `todos.path` itself, so existing
  installations keep their files where they are.
- `todo.auth.mode=users`: email and password login, self-registration and
  per-user data.
- The current shared-password mode (`todo.auth.password`) is dropped. A single
  person who wants a login on a server uses `users` mode with one account.
- A request-scoped `UserContext` resolves the current user and their workspaces.
  Services stop reading `todos.path` directly.

## 2. Storage layout (no database)

```
<todos.path>/
  .users/
    users.json          # accounts
    sessions.json       # session token hashes
    tokens.json         # email verification / password reset tokens (hashed)
  users/<userId>/
    settings.json       # visibility, order, preferred Android view
  workspaces/<wsId>/
    workspace.json      # name, members with roles
    *.todo
```

- In `none` mode the default workspace is `todos.path` itself, and the settings
  stay in `.settings/todo-settings.json` (migrated to the new settings format).
- All JSON stores are cached in memory, with synchronized writes. Every file
  write is atomic: write a temp file, then `ATOMIC_MOVE`.

## 3. Accounts and registration

- Account fields: id, email, display name, bcrypt hash, emailVerified, created.
- **Admin:** the account whose email matches `todo.admin.email` in
  application.properties. The role is derived from that setting, not stored. The
  admin email can always register (even with registration disabled), and the admin
  account takes over the files that were in `todos.path` in mode `none`.
- Passwords are hashed with bcrypt (`BcryptUtil` from `quarkus-elytron-security-common`).
- **Self-registration** with email, display name and password, behind a
  `todo.registration.enabled` toggle.
- Mail goes through `quarkus-mailer`, with SMTP settings from config (your own mail server).
- **Email verification:** a single-use link is mailed, and login is possible only once verified.
- **Password reset:** a single-use token, stored hashed, with about 1 h expiry.
- Register, login and reset give the same response whether or not the email
  exists, so nobody can probe for accounts. All three are rate-limited.
- Changing the password ends all of that user's sessions.
- Deleting an account deletes every workspace and file the user owns. Members of
  those workspaces lose access.

## 4. Sessions

We chose server-side sessions over stateless JWTs. Revoking a session is trivial,
the design is simpler, and a single server gains nothing from statelessness.

- Login creates a random 256-bit token. The server stores only its SHA-256 hash,
  plus createdAt, lastUsed and a device label.
- **Sliding expiry:** every authenticated request moves the expiry forward.
  `todo.session.idle-timeout` is configurable, defaults to 14 days, and has no
  absolute cap. The token value itself is not replaced on each request, because
  that would race with parallel requests such as autosave and reload.
- `lastUsed` is written to disk lazily (e.g. at most once a minute per session).
- Web: the token is in an `HttpOnly; Secure; SameSite=Strict` cookie.
- Android: the token is sent as `Authorization: Bearer <token>` and stored
  encrypted with the Android Keystore.
- Logout deletes one session hash. "Log out all devices" deletes all of them.

## 5. Workspaces and sharing

- A workspace is a directory with members. Every user has a **personal
  workspace**, which cannot be hidden or shared as a whole and is shown without
  a label.
- Roles:
  - **owner:** manages members, renames or deletes the workspace, and has all editor rights.
  - **editor:** creates, edits, copies, moves and deletes files.
  - **viewer:** read-only.
- **Adding members** is direct: no acceptance step, no mail and no invite links.
  Only existing accounts can be added. The workspace simply appears for the new
  member.
- **Finding users:** an exact email match only, returning that one account or
  nothing. No partial or free-text search, and it is rate-limited. Members are
  shown by display name.
- API paths: `/api/v1/workspaces/{ws}/todos/{filename}`.
- **Concurrent edits:** GET returns an ETag and PUT sends `If-Match`, so a stale
  save gets `409 Conflict`. A line-based 3-way merge for non-overlapping edits is
  an idea for the future. Real-time co-editing is out of scope.

## 6. Visibility (replaces open/close)

- Each user's settings hold `hiddenFiles` (workspace + filename),
  `hiddenWorkspaces` and the sidebar order.
- Hidden files and workspaces don't appear in the sidebar. New files are visible
  by default.
- In **"Show hidden"** mode the sidebar lists everything, with a checkbox per
  file and workspace (checked = shown).
- Renaming a file keeps every member's hidden flag, because the server updates
  the members' settings.
- Migration: files that are not in today's `openedFiles` become hidden, so
  nothing visibly changes.

## 7. Copy, move, rename, delete

- `POST .../todos/{filename}/move` with body `{ targetWorkspace, targetFilename }`
  covers renaming (same workspace) and moving (another workspace).
- `POST .../todos/{filename}/copy` with the same body covers copying within a
  workspace (under a new name) and copying across workspaces.
- Rights:
  - Copy needs read access to the source (viewer is enough) and editor in the target.
  - Move and delete need editor in the affected workspace(s).
- A name that's already taken returns `409`. The dialog then suggests
  "name (copy)" or asks for a new name.
- Moving out of a shared workspace asks for confirmation ("N members will lose access").
- A member who saves a file that was moved or deleted in the meantime gets `404`
  and sees "File was moved or deleted".

## 8. Web frontend

- Login, registration, verification and password-reset pages.
- **Sidebar:** personal files at the top without a label, then one collapsible
  group per shared workspace. A group header shows the workspace name, a ⚙
  button (owner) and 👁 when you are a viewer.
- **File menu** (⋮ / right click): Rename, Copy…, Move to…, Share…, Hide, Delete.
  "Share…" is "Move to…" with "new workspace" preselected, in one dialog
  together with adding members.
- **Workspace dialog:** rename, members (by display name), add a member by
  exact email, roles, leave, delete.
- **Viewer mode:** the editor is read-only and the prefix toolbar is hidden.
- Drag-and-drop reorders files within a group. Moving between groups goes only
  through "Move to…", so files are never shared by accident.

## 9. API preparation for Android

- Fix path traversal, atomic writes and ETags first (see [bugs.md](bugs.md)).
- Versioned API under `/api/v1`, with OpenAPI (`quarkus-smallrye-openapi`) as the
  contract for the app.
- RestAssured tests for the auth, workspace and todo endpoints.
- Consider returning line types from the backend, so the prefix rules aren't
  copied a third time (Java, JS, Kotlin).

## 10. Android app

- Kotlin + Jetpack Compose, Retrofit/OkHttp, DataStore, Android Keystore for the token.
- Login with a server URL, then the file list (the same grouping and visibility
  as the web sidebar).
- **Main view: styled text editor** ([mockup B](mockups/android-b-text-editor.png)).
  It has line numbers, colored raw text with visible prefixes, and a prefix
  toolbar (`/ ! ? // > /- #`) above the keyboard. This keeps the technical
  overview of the original web version.
- **Optional view: hybrid list** ([mockup C](mockups/android-c-hybrid.png)).
  Each line is an icon row. Tapping a row opens an inline edit card with type
  chips and indent, outdent and delete buttons.
- Both views are in the MVP. A setting on the device picks the view a file
  opens in (default: the same view as the previous file), and a button in the
  top bar switches.
- [Mockup A](mockups/android-a-list.png) (a pure list with swipe actions) was
  rejected and is kept for reference.
- Online only for the MVP. Offline editing and sync are an idea for the future.

## Phases

1. **Fixes and foundation:** the bug and security fixes, atomic writes, ETags,
   RestAssured tests. *(done)*
2. **Backend users mode:** workspace-aware storage, `UserContext`, accounts,
   sessions, registration and mails, migration of the existing settings. *(done:
   the admin account (`todo.admin.email`) owns the existing files and settings; `/auth/login` sets the
   cookie, `/auth/token` returns a Bearer token for the app; the settings keep the
   `openedFiles` format until visibility arrives in phase 4)*
3. **Web auth:** login, register and reset pages, plus deployment docs
   (reverse proxy with HTTPS, SMTP config). *(done: account section in the
   settings modal, expired sessions keep unsaved edits, deployment with
   cloudflared in [deployment.md](deployment.md))*
4. **Sharing:** workspaces, members, roles, visibility, copy/move, conflict handling in the UI.
   *(done; the API moved to `/api/v1` in this step and the old `/todos` endpoints
   were removed, so phase 5 only adds OpenAPI)*
5. **API cleanup:** `/api/v1` and OpenAPI. *(done: spec at `/api/v1/openapi` and in
   [api/openapi.yaml](api/openapi.yaml); line type rules with examples at
   `/api/v1/line-types`)*
6. **Android MVP:** login, file list, editor view, hybrid view, view setting.
   *(done: [android/README.md](../android/README.md))*
7. **Android feature parity:** everything the web app can do that the MVP left out.
   Files: rename, copy, move, share, delete, reorder. Workspaces: create, rename,
   delete, members (add by email, roles, remove), leave, hide/show. Search across
   the visible files. Account: change password, log out on all devices, delete
   account. Small things: collapsible workspace groups, changing the server while
   logged in. *(done; only registration and password reset still open the web pages)*
8. **Trash and history:** in the server and both apps. *(done: see `HistoryStore` and
   `TrashStore` in CLAUDE.md)* The other ideas of this phase (offline mode, 3-way
   merge, Android widgets) are no longer planned and moved to
   [enhancements.md](enhancements.md).
9. **Web design rework:** a new styling for the whole web app (sidebar, editor
   chrome, dialogs, login pages, mobile layout). *(done: the look of the
   Android app, shared colors in `theme.css`; file name and save status above the editor,
   search at the top of the sidebar, drawer closes after choosing a file)*
