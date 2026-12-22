# Deployment

How to run the server with accounts (`todo.auth.mode=users`) behind a Cloudflare
Tunnel (`cloudflared`). For a single user on a trusted network, `todo.auth.mode=none`
still works without any of this.

## Build and start

```bash
./gradlew quarkusBuild
cd build/quarkus-app && java -jar quarkus-run.jar
```

`scripts/start-server.sh` / `stop-server.sh` wrap the start in the background.
The settings below go into `build/quarkus-app/config/application.properties`
(next to `quarkus-run.jar`, not in git). They override the defaults in
`src/main/resources/application.properties`.

## Production config

`config/application.properties.example` explains the settings for one user and for several users.
This is a config with accounts behind the tunnel:

```properties
todos.path=/home/todo/.todos

# --- accounts ---
todo.auth.mode=users
# the account with this email is the admin and owns the files that are already in todos.path
todo.admin.email=you@example.com
# let others create accounts themselves (the admin email can always register)
todo.registration.enabled=false
todo.session.idle-timeout=14d
# the address users open - used for the links in mails
todo.public-url=https://todo.example.com

# --- Cloudflare Tunnel ---
# only cloudflared on this machine may connect; nobody can reach the app around the tunnel
quarkus.http.host=127.0.0.1
# take the client IP from the headers Cloudflare adds (needed for the rate limits),
# but only from cloudflared - otherwise anyone could fake their IP in a header
quarkus.http.proxy.proxy-address-forwarding=true
quarkus.http.proxy.allow-x-forwarded=true
quarkus.http.proxy.trusted-proxies=127.0.0.1,0:0:0:0:0:0:0:1

# --- mail (SMTP) ---
quarkus.mailer.from=TODO <todo@example.com>
quarkus.mailer.host=smtp.example.com
quarkus.mailer.port=587
quarkus.mailer.start-tls=REQUIRED
quarkus.mailer.username=todo@example.com
quarkus.mailer.password=...
```

Notes:

- **HTTPS:** Cloudflare terminates HTTPS, and `cloudflared` talks plain HTTP to
  `localhost:4711`. The browser still sees HTTPS, so the session cookie keeps its
  `Secure` flag (`todo.session.cookie-secure=true`, the default).
- **`quarkus.http.host=127.0.0.1`** matters: if the port were reachable directly,
  someone could bypass the tunnel and send fake `X-Forwarded-For` headers. If
  `cloudflared` runs on another machine or in a container, bind to that network
  instead and put its address into `trusted-proxies`.
- **Caching:** the static files are sent with `Cache-Control: no-cache`, so Cloudflare checks
  for a new version before it delivers them. For styles and scripts it tells the browser to
  keep them for 4 hours, though (its "Browser Cache TTL"). If the page looks broken after an
  update, press Ctrl+F5. After updating from version 2, also purge the Cloudflare cache once
  (Caching > Configuration > Purge Everything). A cache rule "Bypass cache" for the hostname
  should avoid both.
- **Mail:** without working SMTP nobody can confirm their email address and log
  in. To test the setup, `quarkus.mailer.mock=true` logs the mails (including the
  links) instead of sending them.

## Cloudflare Tunnel

The tunnel only has to forward the hostname to the local port, e.g. in
`~/.cloudflared/config.yml`:

```yaml
tunnel: <tunnel-id>
credentials-file: /home/todo/.cloudflared/<tunnel-id>.json
ingress:
  - hostname: todo.example.com
    service: http://localhost:4711
  - service: http_status:404
```

Optional: in the Cloudflare dashboard, a rate-limiting rule for `/auth/*` adds a
second layer in front of the app's own limits.

## First start with accounts

1. Stop the server, add the config above, start it again. The log shows
   `Auth mode: users`. It warns if `todo.admin.email` is missing or the old
   `todo.auth.password` is still set (that one is ignored now).
2. Open `https://todo.example.com/register.html` and register with the admin email.
   The admin account takes over the existing `.todo` files and the list of open
   files, so after confirming the email and logging in everything looks as before.
3. Turn on `todo.registration.enabled` if others may create accounts. Each new
   account starts with an empty personal workspace.

## Data on disk

```
<todos.path>/
  *.todo                 # the admin's personal workspace (the files from mode "none")
  .history/              # earlier versions of those files
  .trash/                # deleted files, with their history
  .backup/               # only from versions before 3.0: daily backups, removed when they get old
  .settings/             # settings of mode "none", metadata of the default workspace
  .users/                # users.json, sessions.json, tokens.json (passwords and tokens only hashed)
  users/<userId>/        # per-user settings
  workspaces/<id>/       # personal workspaces of all other users (*.todo, .history/, .trash/, workspace.json)
```

Back up the whole `todos.path` directory. Everything is plain files; writes are
atomic (temp file + rename), so copying it while the server runs is fine.

## Switching back to mode "none"

Set `todo.auth.mode=none`: the app shows the files in `todos.path` again (the
admin's workspace) without a login. The other users' files stay untouched in
`workspaces/`.
