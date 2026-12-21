# Bugs and Enhancements

Findings from the code analysis of version 2.1.1 (2026-12-21). Check an item off
when it is done.

## Bugs

- [x] **Recent edits are lost when switching files.** `selectFile()` replaces the
  editor content without flushing the pending 300 ms save, so keystrokes typed
  just before clicking another file are never saved.
  Fix: call `debouncedSave.flush()` at the start of `selectFile()` (and `closeFile()`).
  (`file_handling.js`)
- [x] **`console.warning` does not exist.** The catch block in `loadFileList()`
  throws a `TypeError`, so the error modal never appears.
  Fix: `console.warn`. (`file_handling.js`)
- [x] **Some fetch URLs don't encode the filename.** `selectFile()`,
  `sendContentToBackend()` and `reloadCurrentFile()` build `/todos/${filename}`
  without `encodeURIComponent`, so a filename containing `#`, `?` or `%` breaks.
  (`file_handling.js`)
- [x] **Search results are built with `innerHTML` without escaping.** A todo line
  or filename containing `<b>` or `<img …>` is rendered as HTML.
  Fix: escape the text before highlighting, or build the result with DOM nodes.
  (`search.js`)
- [x] **Opening an already-open file adds a duplicate** to `openedFiles` in the
  settings. (`TodoResource.openTodoFile`)

## Security

- [x] **Path traversal.** The filename comes from the URL and goes straight into
  `Paths.get(todosPath, filename + ".todo")`. A name like `../../x` can read or
  write `.todo` files outside the todos directory. Authentication is off by
  default, so this is open to anyone who can reach the port.
  Fix: resolve the path, `normalize()` it, and reject it unless it
  `startsWith(todosDir)`. Also reject `/`, `\` and control characters in filenames.
  (`TodoService`)
- [ ] **Weak auth cookie.** The cookie holds the plaintext password and lasts
  100 years. It has no `SameSite` or `Secure` flag. The password comparison is
  not constant-time, and login attempts are not rate-limited.
  Superseded by the token-based auth in [user-management-and-android-plan.md](user-management-and-android-plan.md).

## Robustness

- [x] **Last write wins.** Two devices editing the same file overwrite each
  other without a conflict check.
  Done: `version` / `ETag` on GET and PUT, `If-Match` on PUT (409 on mismatch), and
  a conflict modal in the frontend (keep mine / load theirs).
- [x] **Writes are not atomic.** `Files.writeString` truncates and then writes,
  so a crash mid-write can leave a truncated file.
  Fix: write to a temp file, then `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`.
- [x] **No backups or history.** Each save overwrites the previous content.
  Done: daily backup of the state before the first change of the day in
  `.backup/yyyy-MM-dd/`, kept for `todos.backup.days` (default 30). Full history
  (e.g. git-backed) is still an idea, see below.
- [x] **`SettingsService` is not thread-safe.** It mutates a shared list from
  concurrent requests without synchronization.
- [x] **`GET /todos?no-content` reads every file anyway.** It reads and analyzes
  all file contents and only then clears them. (Worse: the valueless `?no-content`
  was parsed as `false`, so the content was never even cleared.)

## Housekeeping

- [x] Remove the unused `flexmark-all` dependency (only jar bloat).
- [x] Upgrade Quarkus 3.8.1 to the current LTS (3.33.5; extensions renamed to
  `quarkus-rest` / `quarkus-rest-jackson`, Gradle wrapper 8.14).
- [x] `escapeRegex` is defined twice as a global (`code_mirror_editor.js` and `search.js`).
- [x] Drag-and-drop reads the new order from `span.textContent`. Use the
  `data-filename` attribute instead.
- [x] The line-type rules are duplicated in Java (`TodoFileAnalyzer`) and
  JS (`addHighlighting()`). An Android app would add a third copy. Consider
  having the backend return line types, or a shared spec with tests.
  Done: `line-types.json` holds the rules and examples, served at `/api/v1/line-types`.

## Tests

- [x] Add RestAssured and `quarkus-junit5`, then write API tests for `TodoResource`
  (CRUD, open/close, order, error responses, path traversal rejection).

## Enhancement ideas

### Data safety
- Atomic writes, a backup per save or per day, git-backed history
- Conflict detection with ETags (see Robustness)

### File management
- Rename and delete files
- Subfolders or tags
- Archive or trash instead of hard delete

### Todo semantics
- Due dates (e.g. `@2026-12-24`) with an "overdue" view
- Progress per file (e.g. "3/10 done") in the sidebar
- Cross-file view of all `!` (important) and `?` (question) lines

### Editor
- Folding by headline
- Outline / jump-to-headline panel
- Click to toggle a line as done
- Keyboard shortcut cheat sheet

### Search
- Search all files (backend endpoint), not only opened ones
- Regex search
- Clicking a result jumps to the matching line (today it only opens the file)

### Sync / multi-device
- Push changes over SSE or WebSocket instead of reloading on tab visibility
- Offline support (PWA)

### Self-hosting
- Bundle CodeMirror, Font Awesome and SortableJS locally so the app works
  without internet access
- Docker image
