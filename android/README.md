# TODO – Android app

The native Android client of the TODO server: log in, the files of all workspaces, and two ways to edit a file. The
agreed design is in `../doc/mockups` (B: text editor, C: list view).

This is a **separate Gradle build** (not part of the server's build): open `android/` in Android Studio. Kotlin,
Compose + Material 3, minSdk 31, targetSdk 36. English, dark only. Online only (no offline editing yet).

## Commands

Run from `android/` (with Android Studio's JDK, e.g. `JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"`):

```sh
./gradlew installDebug           # debug app (…todo.debug, "TODO (Debug)") on the emulator / device
./gradlew testDebugUnitTest      # unit tests
./gradlew lintDebug
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
```

The debug app prefills the server address with the local dev server (`./gradlew quarkusDev` in the repo root). The
emulator reaches it at `http://10.0.2.2:4711/` (the default). On a real device run `adb reverse tcp:4711 tcp:4711`
and build with `-PdevServerUrl=http://localhost:4711/`. Plain HTTP only works for these local hosts in debug builds;
the release build talks HTTPS only.

## Structure

`com.tfassbender.todo`:

- `domain/` – plain Kotlin, unit-tested:
  - `LineTypes` – the line type rules **loaded from the server** (`GET /api/v1/line-types`, the server's
    `line-types.json`). The app has no own copy of the prefixes. The unit tests read
    `../src/main/resources/line-types.json` and check every example, so the app can't drift from the server.
  - `PrefixToggle` – the prefix buttons, same behavior as `toggleLinePrefix()` of the web editor.
  - `TodoSearch`, `FileOrder` – the search over the loaded files, and reordering in the drawer.
  - `TodoLines` – a file as lines with indentation, type and text for the list view. Only edited lines are written
    again, so viewing a file never changes it.
- `data/` – `remote/TodoApi` (OkHttp, kotlinx.serialization; the contract is `../doc/api/openapi.yaml`),
  `SessionStore` (DataStore: server address, session token, the view files open in, collapsed workspaces, the last open file) and `TokenCipher` (the token is
  encrypted with an AES key of the Android Keystore).
- `ui/` – `SessionViewModel` (server address → login → ready, account requests), `setup/` (connect, login, offline),
  `main/` (`TodoViewModel`, the drawer with the files, the text editor, the list view, the file dialogs, and the
  full-screen pages for search, a workspace, the settings, the history of a file and the trash), `theme/`.
- `AppContainer` – manual dependency injection.

Behavior worth knowing:

- **Saving** works like the web app: every change is saved after 0.7 s with the file's `version` as `If-Match`. A
  409 opens the conflict dialog (keep mine / load theirs), a 404 means the file was moved or deleted (the text stays
  so it can be copied), a network error retries every 5 s. Switching files and leaving the app save first; coming
  back reloads the open file if it wasn't edited here.
- **Refresh**: pull down in the editor or the drawer, the button in the drawer, or the ⋮ menu (`refreshAll()`): saves,
  then loads the open file and the file list again.
- **Login**: `/auth/token` returns a Bearer token. A 401 on any request ends the session and shows the login again.
  Registration and password reset open the web pages in the browser (they need the mail links anyway). With
  `todo.auth.mode=none` there is no login.
- **Views**: a setting of the device (`OpenMode`) decides in which view a file opens: like the previous file (default),
  text or list. The button next to the ⋮ menu switches; "Open all files in this view" in that menu changes the setting.
- **Files**: the ⋮ button (or a long press) opens the menu; a long press and drag reorders the files of a workspace.
  Renaming or moving the open file saves it first and holds `saveMutex`, so no save can hit the old name.
- **Requests that save are never cancelled**: the server may store a cancelled `PUT`, and without its new version the
  next save would end in a false conflict. `saveJob` only covers the waiting time.
- **Leaving the session** (log out, change password, change server, ...) goes through `leaving()` in `MainScreen`: it
  saves first and asks if that fails. Every connection has its own token (`Connection` in `SessionViewModel`), so a
  token is never sent to another server. Changing the server ends the session on the old one once the new one answers.
- **Viewers** get a read-only editor without the prefix bar. CodeMirror-like gotcha: `readOnly` only blocks typing,
  so `TodoViewModel` also ignores programmatic changes for viewers.
- The drawer is our own `SideDrawer`: Material's `ModalNavigationDrawer` left a strip of the closed drawer on screen.

## Release

1. Signing: `signing/` (gitignored, the repo is public) contains the keystore and `keystore.properties` with
   `storeFile`, `storePassword`, `keyAlias` and `keyPassword` - the same setup as the owner's other apps. Every update
   must be signed with the same key. Without `signing/` the release build is unsigned.
2. Raise `version` in `../gradle.properties` (server and app share it, versionCode is derived from it), then `./gradlew assembleRelease`.
3. Update the server, too: it is released with the same version (the app needs at least 3.0.0).
