# tools-randoread

A small Go webservice that reads notes from a Dropbox-synced Obsidian vault
(`jw-mind`) and renders them in the browser, styled with a "Dark Moss"
GitHub-like dark theme.

## Features

- **Daily 📅** — fetches today's daily note
  (`periodic/daily/YYYY-MM-DD-[W]WW-ddd.md`). Title shown is the bare
  filename.
- **Rando ♻** — fetches a random note from anywhere in the vault, clickable
  any time. Picks one note per day and keeps serving that same note until
  4pm Europe/London, when the next click picks a new one (persisted to
  survive restarts). Excludes Dropbox "conflicted copy" duplicates,
  Excalidraw drawings (`*.excalidraw.md`), and anything under `templates/`.
  Title shown is the vault-relative path (e.g. `books / 2026 / main`). The
  full recursive vault listing this needs is slow (many paginated Dropbox
  round trips), so it's cached in memory for 24h and shared with Clipped —
  only the first pick after a cold start or cache expiry pays that cost.
- **Rando Clipped 🎠** — same one-per-day/4pm-reset behavior as Rando, but
  candidates come from `Clippings/` only. Gates independently of Rando (its
  own persisted pick). Title still reads `Clippings / name` since it's
  formatted relative to the true vault root, not the Clippings subfolder.
  Also shows the "Date Clipped:" heading, like Most Recently Clipped does.
- **Most Recently Clipped ✂️** — fetches the most recently modified article
  from the vault's `Clippings/` folder, any time (shares Rando's listing
  cache and file filters). Rendered with a "Date Clipped: yyyy-mm-dd hh:mm"
  heading (Europe/London time) showing when it was last modified.
- **Clippings list + Send to RM2** — the "Clippings" segment of the
  `Clippings / {article}` breadcrumb (shown above Clipped/Rando Clipped
  notes) is a link to a table of every clipping from the last 3 months,
  newest first (`GET /api/clippings`). Always refetches fresh from Dropbox
  on click — deliberately *not* using the 24h vault-list cache Rando/Clipped
  share — showing an animated `.`/`..`/`...` loading state on the breadcrumb
  link while it loads. Each row has a **Send to RM2** button
  (`POST /api/clippings/send-to-remarkable`) that converts that clipping's
  markdown to a self-contained EPUB (images embedded, not left as remote
  URLs — see `internal/epub`) at a comfortable, generous default text size,
  and delivers it straight to the reMarkable tablet over SFTP, registered in
  My Files as **✂️ RANDOREAD CLIP: {title}** (see `internal/remarkable`, and
  `main-remarkable.md` in the `26-remarkable-tablet` vault project for how
  tablet delivery works). The button's label reflects progress
  ("Sending…" → "Sent ✓" / an error message).
- **Email this note** (burger menu, ☰) — emails the currently displayed note
  as an HTML-embedded message to `jon@howapped.com` (configurable), images
  included.
- Obsidian-flavored markdown rendering: relative embeds (`![[file.png]]`,
  `![[note.pdf]]`) resolve by looking the filename up in a full recursive
  vault listing — matching how Obsidian itself resolves them vault-wide,
  not by assuming a fixed folder (needed because not everything lives in
  `assets/`; e.g. tools-browsernotes' reMarkable sync drops handwritten-note
  PDFs in `_remarkable-emails-via-browsernotes/`). Images render as `<img>`;
  PDFs render as an inline `<object>` with a fallback link. Standard
  markdown links/images render normally, bare URLs autolink, GFM
  tables/tasklists supported. Obsidian Web Clipper frontmatter renders as
  "🔗 View original | example.com" (clickable link, then its base domain so
  it's clear where it leads) followed by the article's title as a heading,
  instead of raw YAML.
- No static files are generated anywhere — Daily/Rando/Clipped all fetch and
  render a note's own markdown straight from Dropbox on every request, so
  text edits show up on the very next fetch. The one exception: resolving
  an embed's filename to a path uses the same 24h-cached vault listing as
  Rando/Clipped (see above — a fresh listing takes ~45s, so this is a
  deliberate trade-off). A *brand-new* file referenced by a *brand-new*
  embed may not resolve until that cache refreshes or the server restarts;
  embeds referencing files that already existed in the vault are unaffected.
- Sticky header (all four buttons stay visible, divided from the content
  below by a horizontal rule) with an independently scrolling,
  darker-background reading area. The active section has a white outline,
  and the URL hash (`#daily` / `#rando` / `#rando-clipped` / `#clipped`)
  reflects it — reloading, bookmarking, or sharing the URL restores the same
  view.

## Usage

Visit `https://howapped.zapto.org/randoread` — you'll see a login screen
unless already authenticated.

To log in, visit:

```
https://howapped.zapto.org/randoread/?token=<token>
```

The token is stored in browser localStorage and is valid for 90 days from
issue. See `04 Development` in `main-randoread.md` for the current login
link.

## Connecting Dropbox

Dropbox access is self-service — no token files need to be placed on the
server. Open the burger menu (☰) → "Connect Dropbox" and authorize access;
the service stores a refresh token on the server (`data/dropbox_tokens.json`)
and renews it automatically. "Disconnect Dropbox" clears it.

This reuses tools-browsernotes' existing Dropbox app registration (same
vault, same app key) — only a redirect URI needs to be added once in the
[Dropbox App Console](https://www.dropbox.com/developers/apps):
`https://howapped.zapto.org/randoread/api/dropbox/callback`.

## Send to reMarkable (CLI)

`cmd/send-to-remarkable` is a standalone terminal tool (not wired into the
web UI) that uploads an EPUB to a reMarkable tablet over SFTP and registers
it in xochitl's document store, so it shows up properly in **My Files**
(with title/author/cover — xochitl paginates it on import) rather than
sitting invisibly in the tablet's `/home/root/`.

Requires SSH over WLAN already enabled on the tablet (one-time setup over
USB — see `main-remarkable.md` in the `26-remarkable-tablet` vault project
for the step-by-step guide and how this document-store schema was reverse
engineered from a live device).

```bash
go build -o bin/send-to-remarkable ./cmd/send-to-remarkable
REMARKABLE_PASSWORD=<tablet root password> ./bin/send-to-remarkable path/to/book.epub

# optional flags: -host (default 192.168.0.147), -port (22), -user (root),
# -title (default: filename without extension)
```

## Local development

Requires Go 1.22+.

```bash
cp .env.example .env   # fill in AUTH_TOKEN etc.
make run               # starts on :8080 (PORT env var to override)
make test              # go test ./...
```

This repo lives in a Dropbox-synced folder. Avoid running `make build`
from a Dropbox-synced checkout of this repo — the compiled binary would get
synced across machines. It's fine from CI or the copy rsynced to
doylestonex during deploy.

### Architecture

```
main.go                — mux wiring, go:embed static/, env config
handlers/               — one file per HTTP concern (auth, daily, rando,
                          clipped, clippings list + send-to-remarkable,
                          asset, email, dropbox connect)
internal/dropbox/       — Dropbox HTTP API client (OAuth2+PKCE, download,
                          list_folder), no third-party SDK
internal/markdown/      — goldmark-based renderer + Obsidian preprocessing
internal/note/          — vault path/title formatting
internal/state/         — Rando's "note of the day" pin (JSON file)
internal/mail/          — SMTP sending
internal/epub/          — markdown-to-EPUB conversion (size presets,
                          embedded images) for Clippings' Send to RM2
internal/remarkable/    — SFTP upload + xochitl document-store registration,
                          shared by Send to RM2 and the CLI below
cmd/send-to-remarkable/ — standalone CLI, not part of the web server
static/                 — vanilla JS/CSS single-page app, no build step
```

Third-party Go dependencies: `goldmark` (markdown rendering, pure Go);
`golang.org/x/crypto/ssh` + `github.com/pkg/sftp` (Send to RM2 + the CLI —
pinned to versions requiring Go 1.15+ so they don't force a bump of this
repo's `go 1.22.2` toolchain pin, which the Dockerfile/CI also pin to);
`github.com/bmaupin/go-epub` (EPUB generation for Send to RM2, also pinned
clear of any toolchain bump). Everything else is stdlib.

## Android app

`android-app/` is a native Kotlin + Jetpack Compose client of this server's
JSON API, sideloaded onto a phone (never on the Play Store). It covers the
reading sections (Daily, Rando, Rando Clipped, Most Recently Clipped),
Clippings with Send to RM2, the oh-two bar with photo attach and paste, and
Watching it Later (Media3 HLS player with MP4 fallback, emoji tags, Next,
history, and the video's notes with autosave, ticks and linked notes).
Sharing one photo to randoread from another app opens Daily with the photo
attached in the oh-two bar, ready for its caption.

Prerequisites: JDK 17+, the Android SDK (`platform-tools`, `platforms;android-36`),
and a phone with wireless debugging. Copy `android-app/local.mk.example` to
`android-app/local.mk` (gitignored) and set `PHONE` and `TOKEN`.

```bash
cd android-app
make doctor          # JDK, SDK, local.mk, phone, build output outside Dropbox
make test            # JVM unit tests: API client, state machines, HTML rendering
make install-phone   # connect, build, install and start on the phone
make login-phone     # log in with TOKEN via the randoread://login deep link
make help            # every target
```

Build output goes to `~/.cache/tools-randoread-android`, outside Dropbox.

```
 Compose screens ──draw──▶ state machines (Journal, Watching, NotesPane…)
                                │  pure JVM, unit-tested
                                ▼
                        RandoreadApi (OkHttp + kotlinx.serialization)
                                │  Bearer token
                                ▼
                  this Go server's /api/*  (contract-tested against
                                            test/fixtures/api/*.json)
```

## Deploying

```bash
make deploy   # rsyncs to doylestonex, builds+restarts via podman, updates Traefik
```

Requires SSH access to `doylestonex` (see `~/.ssh/config`) and a `.env` file
already present at `/home/admin/www/tools-randoread/.env` on the host.

`deploy/deploy.sh` computes `COMMIT_HASH` from the local checkout being
deployed (appending `-dirty` if there are uncommitted changes) and passes it
through so `GET /health` reports which commit is actually live —
`{"status":"ok","commit":"b2b5173"}`. Not set for local dev (`go run .` /
`make run`); the field is simply omitted then.

## Environment variables

See `.env.example`. Notable ones:

- `AUTH_TOKEN` / `AUTH_TOKEN_ISSUED_AT` — the login token and when it was
  issued (90-day expiry computed from this).
- `DROPBOX_APP_KEY` / `DROPBOX_REDIRECT_URI` — public OAuth client ID and
  callback URL (see "Connecting Dropbox" above).
- `VAULT_ROOT` — Dropbox path to the vault (defaults to
  `/DropsyncFiles/jw-mind`).
- `PUBLIC_BASE_URL` — randoread's externally visible URL, used to build
  absolute image URLs in emails.
- `EMAIL_USER` / `EMAIL_PASS` / `SMTP_HOST` / `SMTP_PORT` / `EMAIL_TO` /
  `EMAIL_FROM` — outbound mail settings (Gmail app password by default).
- `DATA_DIR` — where the Dropbox token file persists (mounted volume in
  production).
- `REMARKABLE_HOST` / `REMARKABLE_SSH_PORT` / `REMARKABLE_USER` /
  `REMARKABLE_PASSWORD` — tablet SSH/SFTP connection for Clippings' Send to
  RM2 (see "Send to reMarkable (CLI)" above; same tablet, same credentials).
