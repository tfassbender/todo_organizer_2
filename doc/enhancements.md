# Enhancement ideas

Things we might do in the future. None of them is planned as a next step.

## File management
- Subfolders or tags

## Todo semantics
- Due dates (e.g. `@2026-12-24`) with an "overdue" view
- Progress per file (e.g. "3/10 done") in the sidebar
- Cross-file view of all `!` (important) and `?` (question) lines

## Editor
- List view in the web app, like the one in the Android app: each line is a row
  with its icon, and is edited in place
- Folding by headline
- Outline / jump-to-headline panel
- Click to toggle a line as done
- Keyboard shortcut cheat sheet

## Search
- Search the hidden files, too (today only the visible ones)
- Regex search
- Clicking a result jumps to the matching line (today it only opens the file)

## Sync / multi-device
- Push changes over SSE or WebSocket instead of reloading on tab visibility
- Offline support in the web app (PWA)
- Offline mode in the Android app: edit without a connection and sync later
- Line-based 3-way merge: when a file was edited in two places, merge changes that
  don't overlap instead of asking which version to keep

## Android app
- Home screen widgets

## Self-hosting
- Bundle CodeMirror, Font Awesome and SortableJS locally so the app works
  without internet access
- Docker image
