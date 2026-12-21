# Bugs and Enhancements

Findings from the code analysis of version 2.1.1 (2026-12-21). Nothing here is
implemented yet. Check an item off when it is done.

## Bugs

- [ ] **Recent edits are lost when switching files.** `selectFile()` replaces the
  editor content without flushing the pending 300 ms save, so keystrokes typed
  just before clicking another file are never saved.
  Fix: call `debouncedSave.flush()` at the start of `selectFile()` (and `closeFile()`).
  (`file_handling.js`)
- [ ] **`console.warning` does not exist.** The catch block in `loadFileList()`
  throws a `TypeError`, so the error modal never appears.
  Fix: `console.warn`. (`file_handling.js`)
- [ ] **Some fetch URLs don't encode the filename.** `selectFile()`,
  `sendContentToBackend()` and `reloadCurrentFile()` build `/todos/${filename}`
  without `encodeURIComponent`, so a filename containing `#`, `?` or `%` breaks.
  (`file_handling.js`)
- [ ] **Search results are built with `innerHTML` without escaping.** A todo line
  or filename containing `<b>` or `<img …>` is rendered as HTML.
  Fix: escape the text before highlighting, or build the result with DOM nodes.
  (`search.js`)
- [ ] **Opening an already-open file adds a duplicate** to `openedFiles` in the
  settings. (`TodoResource.openTodoFile`)

## Security

- [ ] **Path traversal.** The filename comes from the URL and goes straight into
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

- [ ] **Last write wins.** Two devices editing the same file overwrite each
  other without a conflict check.
  Idea: send an ETag or version with GET, and send `If-Match` on PUT (409 on mismatch).
- [ ] **Writes are not atomic.** `Files.writeString` truncates and then writes,
  so a crash mid-write can leave a truncated file.
  Fix: write to a temp file, then `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`.
- [ ] **No backups or history.** Each save overwrites the previous content.
- [ ] **`SettingsService` is not thread-safe.** It mutates a shared list from
  concurrent requests without synchronization.
- [ ] **`GET /todos?no-content` reads every file anyway.** It reads and analyzes
  all file contents and only then clears them.

## Housekeeping

- [ ] Remove the unused `flexmark-all` dependency (only jar bloat).
- [ ] Upgrade Quarkus 3.8.1 to the current LTS.
- [ ] `escapeRegex` is defined twice as a global (`code_mirror_editor.js` and `search.js`).
- [ ] Drag-and-drop reads the new order from `span.textContent`. Use the
  `data-filename` attribute instead.
- [ ] The line-type rules are duplicated in Java (`TodoFileAnalyzer`) and
  JS (`addHighlighting()`). An Android app would add a third copy. Consider
  having the backend return line types, or a shared spec with tests.

## Tests

- [ ] Add RestAssured and `quarkus-junit5`, then write API tests for `TodoResource`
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
