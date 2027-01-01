package main

import (
	"embed"
	"encoding/json"
	"io/fs"
	"log"
	"mime"
	"net/http"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/jonwhittlestone/tools-randoread/handlers"
	"github.com/jonwhittlestone/tools-randoread/internal/dropbox"
	"github.com/jonwhittlestone/tools-randoread/internal/journaldraft"
	"github.com/jonwhittlestone/tools-randoread/internal/mail"
	"github.com/jonwhittlestone/tools-randoread/internal/remarkable"
	"github.com/jonwhittlestone/tools-randoread/internal/state"
	"github.com/jonwhittlestone/tools-randoread/internal/watchitlater"
)

//go:embed static
var staticFiles embed.FS

// Config holds the environment-derived settings needed to wire up the mux.
type Config struct {
	AuthToken         string
	AuthTokenIssuedAt time.Time

	// DataDir is where per-install state (currently just the Dropbox token
	// file) is persisted. It should point at a mounted volume in production
	// so it survives container restarts/redeploys.
	DataDir string

	// DropboxAppKey is public (safe to embed) — it's the OAuth client_id,
	// not a secret. Shared with tools-browsernotes' existing app
	// registration since both read the same vault.
	DropboxAppKey      string
	DropboxRedirectURI string

	// VaultRoot is the Dropbox path (from the account root) to the Obsidian
	// vault, e.g. "/DropsyncFiles/jw-mind".
	VaultRoot string

	// PublicBaseURL is randoread's externally visible URL, including the
	// Traefik path prefix (e.g. "https://howapped.zapto.org/randoread/").
	// Needed to build absolute asset URLs for email images, since an email
	// client has no <base> tag or session to resolve relative ones against.
	PublicBaseURL string

	EmailFrom string
	EmailTo   string
	EmailUser string
	EmailPass string
	SMTPHost  string
	SMTPPort  string

	// RemarkableHost/Port/User/Password connect to the reMarkable tablet's
	// SSH/SFTP server for the "Send to RM2" Clippings feature — see
	// cmd/send-to-remarkable and internal/remarkable, and the
	// 26-remarkable-tablet vault project for how SSH-over-WLAN gets enabled
	// on the tablet in the first place. Left empty, /api/clippings/send-to-
	// remarkable fails at send time (no tablet configured), not at startup.
	RemarkableHost     string
	RemarkableSSHPort  string
	RemarkableUser     string
	RemarkablePassword string

	// WatchitlaterBaseURL/AuthToken connect to the tools-watchitlater
	// instance backing the "Watching It Later 👀" feature — this app's
	// backend calls it server-to-server (see internal/watchitlater), so the
	// browser only ever sees this app's own token, never
	// tools-watchitlater's.
	WatchitlaterBaseURL   string
	WatchitlaterAuthToken string

	// JournalDraftURL/APIKey connect to NanoClaw's one-shot journal-draft
	// endpoint (src/journal-draft.ts in the nanoclaw repo) backing the
	// floating "Send to oh-two" journal input — see the 26-nanoclaw vault
	// project's main.md §05.05, including §05.05.02 "Security" for why
	// this crosses hosts over Tailscale, never the public/LAN interface.
	// Both empty is valid: the feature is opt-in and reports itself
	// unavailable (see internal/journaldraft.Client.Configured) rather than
	// failing at startup.
	JournalDraftURL    string
	JournalDraftAPIKey string

	// CommitHash identifies which commit is actually running — surfaced on
	// /health so a deploy can be confirmed live (see deploy/deploy.sh,
	// which computes it from the local checkout being deployed and passes
	// it as the COMMIT_HASH env var). Empty for local dev (`go run .`),
	// which omits the field from /health rather than showing "".
	CommitHash string
}

// newMux wires up all routes and wraps them in the token-auth middleware.
// RequireToken only guards /api/ routes (see handlers.isPublicPath), so
// wrapping the whole mux is safe: /health and static assets pass through.
func newMux(cfg Config) http.Handler {
	mux := http.NewServeMux()

	mux.HandleFunc("GET /health", func(w http.ResponseWriter, r *http.Request) {
		body, _ := json.Marshal(struct { //nolint:errcheck
			Status string `json:"status"`
			Commit string `json:"commit,omitempty"`
		}{Status: "ok", Commit: cfg.CommitHash})
		w.Header().Set("Content-Type", "application/json")
		w.Write(body) //nolint:errcheck
	})

	auth := handlers.NewAuth(cfg.AuthToken, cfg.AuthTokenIssuedAt, nil)
	mux.HandleFunc("GET /api/auth", auth.HandleValidate)

	tokenStore := dropbox.NewStore(filepath.Join(cfg.DataDir, "dropbox_tokens.json"))
	dropboxClient := dropbox.NewClient(cfg.DropboxAppKey, tokenStore)
	dropboxConnect := handlers.NewDropboxConnect(dropboxClient, cfg.DropboxRedirectURI, cfg.PublicBaseURL)
	mux.HandleFunc("GET /api/dropbox/auth", dropboxConnect.HandleAuth)
	mux.HandleFunc("GET /api/dropbox/callback", dropboxConnect.HandleCallback)
	mux.HandleFunc("GET /api/dropbox/status", dropboxConnect.HandleStatus)
	mux.HandleFunc("POST /api/dropbox/disconnect", dropboxConnect.HandleDisconnect)

	assetHandler := handlers.NewAssetHandler(dropboxClient, cfg.VaultRoot)
	mux.Handle("GET /api/asset", assetHandler)

	// A full recursive vault listing is slow (many paginated Dropbox round
	// trips) and doesn't need to be fresher than this — Daily/Rando/Clipped
	// all share one cache, warmed by whichever gets used first. Daily needs
	// it too now, to resolve embeds vault-wide instead of assuming assets/.
	vaultListCache := dropbox.NewCachedLister(dropboxClient, vaultListCacheTTL)
	if !testing.Testing() {
		// Avoid firing real Dropbox network calls from unit tests, which
		// build a mux with a fake app key/no tokens via this same path.
		go warmVaultListCache(vaultListCache, cfg.VaultRoot)
	}

	dailyHandler := handlers.NewDailyHandler(dropboxClient, vaultListCache, cfg.VaultRoot, nil)
	dailyHandler.AuthToken = cfg.AuthToken
	mux.Handle("GET /api/daily", dailyHandler)
	dailyHandler.Uploader = dropboxClient
	mux.HandleFunc("POST /api/daily/checkbox", dailyHandler.HandleCheckbox)

	randoPinStore := state.NewPinStore(filepath.Join(cfg.DataDir, "rando_pin.json"))
	randoHandler := handlers.NewRandoHandler(dropboxClient, vaultListCache, cfg.VaultRoot, randoPinStore, nil, nil)
	randoHandler.AuthToken = cfg.AuthToken
	mux.Handle("GET /api/rando", randoHandler)

	// "Rando Clipped" — same random-pick-once-a-day behavior as Rando, but
	// scoped to Clippings/. Its own pin file so the two gate independently.
	randoClippedPinStore := state.NewPinStore(filepath.Join(cfg.DataDir, "rando_clipped_pin.json"))
	randoClippedHandler := handlers.NewRandoHandler(dropboxClient, vaultListCache, cfg.VaultRoot, randoClippedPinStore, nil, nil)
	randoClippedHandler.ListPath = cfg.VaultRoot + handlers.ClippingsSubpath
	randoClippedHandler.ShowDateClippedHeading = true
	randoClippedHandler.AuthToken = cfg.AuthToken
	mux.Handle("GET /api/rando-clipped", randoClippedHandler)

	clippedHandler := handlers.NewClippedHandler(dropboxClient, vaultListCache, cfg.VaultRoot, nil)
	clippedHandler.AuthToken = cfg.AuthToken
	// Uncached, so a clipping saved since the vault listing was cached shows
	// up straight away (05.14). Clippings/ is small enough to list per tap.
	clippedHandler.ClippingsLister = dropboxClient
	mux.Handle("GET /api/clipped", clippedHandler)

	// Deliberately wired with dropboxClient directly, not vaultListCache —
	// every click on the Clippings breadcrumb link should refetch fresh
	// from Dropbox rather than serving a stale (up to 24h old) listing.
	clippingsListHandler := handlers.NewClippingsListHandler(dropboxClient, cfg.VaultRoot, nil)
	mux.Handle("GET /api/clippings", clippingsListHandler)

	remarkableCfg := remarkable.Config{Host: cfg.RemarkableHost, Port: cfg.RemarkableSSHPort, User: cfg.RemarkableUser, Password: cfg.RemarkablePassword}
	sendToRemarkable := func(epubPath, title string) (*remarkable.UploadResult, error) {
		return remarkable.SendEpub(remarkableCfg, epubPath, title)
	}
	clippingsSendHandler := handlers.NewClippingsSendHandler(dropboxClient, dropboxClient, cfg.VaultRoot, sendToRemarkable)
	mux.Handle("POST /api/clippings/send-to-remarkable", clippingsSendHandler)

	smtpConfig := mail.Config{Host: cfg.SMTPHost, Port: cfg.SMTPPort, Username: cfg.EmailUser, Password: cfg.EmailPass}
	sendFunc := func(subject, html string) error {
		return mail.Send(smtpConfig, cfg.EmailFrom, cfg.EmailTo, subject, html)
	}
	emailHandler := handlers.NewEmailHandler(dropboxClient, cfg.VaultRoot, cfg.PublicBaseURL, cfg.AuthToken, sendFunc)
	mux.Handle("POST /api/email", emailHandler)

	watchitlaterClient := watchitlater.NewClient(cfg.WatchitlaterBaseURL, cfg.WatchitlaterAuthToken)
	watchingHandler := handlers.NewWatchingHandler(watchitlaterClient)
	watchingHandler.AuthToken = cfg.AuthToken
	// Where each video got to, so the phone and the web resume from it (05.16.02, D50).
	watchingHandler.Positions = state.NewPositionStore(filepath.Join(cfg.DataDir, "watching_positions.json"), 50)
	mux.Handle("GET /api/watching", watchingHandler)
	mux.HandleFunc("POST /api/watching/emoji", watchingHandler.HandleEmoji)
	mux.HandleFunc("POST /api/watching/position", watchingHandler.HandlePosition)
	mux.HandleFunc("POST /api/watching/next", watchingHandler.HandleNext)
	mux.HandleFunc("GET /api/watching/next/status", watchingHandler.HandleNextStatus)
	mux.HandleFunc("GET /api/watching/video", watchingHandler.HandleVideo)
	mux.HandleFunc("GET /api/watching/thumbnail", watchingHandler.HandleThumbnail)
	mux.HandleFunc("GET /api/watching/hls/{file}", watchingHandler.HandleHLS)
	mux.HandleFunc("GET /api/watching/history", watchingHandler.HandleHistory)
	mux.HandleFunc("POST /api/watching/stage/{videoID}", watchingHandler.HandleStage)

	// Per-video notes (main-randoread.md 05.02) — Dropbox is used directly
	// (not vaultListCache) for the notes folder itself, so a just-saved note
	// is immediately visible to the next lookup; vaultListCache is reused
	// for embed resolution and the related-note fuzzy search, same as
	// Rando/Clipped already do.
	watchingNotesHandler := handlers.NewWatchingNotesHandler(watchitlaterClient, dropboxClient, vaultListCache, cfg.VaultRoot)
	watchingNotesHandler.AuthToken = cfg.AuthToken
	mux.HandleFunc("GET /api/watching/note", watchingNotesHandler.HandleGet)
	mux.HandleFunc("POST /api/watching/note", watchingNotesHandler.HandleSave)
	mux.HandleFunc("POST /api/watching/note/checkbox", watchingNotesHandler.HandleSetCheckbox)
	mux.HandleFunc("GET /api/watching/note/search", watchingNotesHandler.HandleSearch)
	mux.HandleFunc("POST /api/watching/note/related", watchingNotesHandler.HandleAddRelated)
	mux.HandleFunc("GET /api/watching/note/related-preview", watchingNotesHandler.HandleRelatedPreview)
	mux.HandleFunc("POST /api/watching/note/related-save", watchingNotesHandler.HandleSaveRelated)

	journalDraftClient := journaldraft.NewClient(cfg.JournalDraftURL, cfg.JournalDraftAPIKey)
	journalDraftHandler := handlers.NewJournalDraftHandler(dropboxClient, journalDraftClient, cfg.VaultRoot, nil)
	mux.HandleFunc("GET /api/journal/status", journalDraftHandler.HandleStatus)
	mux.HandleFunc("POST /api/journal/draft", journalDraftHandler.HandleDraft)

	journalApplyHandler := handlers.NewJournalApplyHandler(dropboxClient, vaultListCache, cfg.VaultRoot, nil)
	journalApplyHandler.AuthToken = cfg.AuthToken
	mux.HandleFunc("POST /api/journal/apply", journalApplyHandler.HandleApply)

	// Go's built-in MIME table and the debian:bookworm-slim runtime image
	// (no /etc/mime.types) both lack .webmanifest, so FileServer would
	// sniff it as text/plain — register it so Chrome accepts the PWA
	// manifest (main-randoread.md 05.03).
	if err := mime.AddExtensionType(".webmanifest", "application/manifest+json"); err != nil {
		log.Fatal(err)
	}

	staticFS, err := fs.Sub(staticFiles, "static")
	if err != nil {
		log.Fatal(err)
	}
	mux.Handle("GET /", http.FileServer(http.FS(staticFS)))

	return auth.RequireToken(mux)
}

// defaultVaultRoot matches tools-browsernotes' DEFAULT_VAULT_ROOT — both
// services read the same Dropbox-synced Obsidian vault.
const defaultVaultRoot = "/DropsyncFiles/jw-mind"

// vaultListCacheTTL controls how long a recursive vault listing is reused
// before Rando/Clipped re-list Dropbox. Doesn't need to be fresher than this
// for a personal vault that changes gradually over a day.
const vaultListCacheTTL = 24 * time.Hour

// warmVaultListCache pre-populates the cache at startup so the very first
// Rando/Clipped click isn't the one paying for a slow recursive listing.
// Best-effort: if Dropbox isn't connected yet, this just fails silently —
// the next real click (or the next server restart) tries again.
func warmVaultListCache(cache *dropbox.CachedLister, vaultRoot string) {
	if _, err := cache.ListFolder(vaultRoot, true); err != nil {
		log.Printf("vault list cache warmup (vault root) failed, will retry on next request: %v", err)
	}
	if _, err := cache.ListFolder(vaultRoot+handlers.ClippingsSubpath, true); err != nil {
		log.Printf("vault list cache warmup (Clippings) failed, will retry on next request: %v", err)
	}
}

const (
	defaultPublicBaseURL = "https://howapped.zapto.org/randoread/"
	defaultEmailTo       = "jon@howapped.com"
	defaultSMTPHost      = "smtp.gmail.com"
	defaultSMTPPort      = "587"

	// defaultRemarkableHost/Port/User match the reMarkable's own GPLv3
	// Compliance screen — see main-remarkable.md in the
	// 26-remarkable-tablet vault project. Only REMARKABLE_PASSWORD has no
	// sane default (it's a secret, and also device-specific).
	defaultRemarkableHost    = "192.168.0.147"
	defaultRemarkableSSHPort = "22"
	defaultRemarkableUser    = "root"

	defaultWatchitlaterBaseURL = "https://howapped.zapto.org/watchitlater/"
)

func mustEnv(key string) string {
	v := os.Getenv(key)
	if v == "" {
		log.Fatalf("%s environment variable is required", key)
	}
	return v
}

func loadConfig() Config {
	issuedAt, err := time.Parse(time.RFC3339, mustEnv("AUTH_TOKEN_ISSUED_AT"))
	if err != nil {
		log.Fatalf("invalid AUTH_TOKEN_ISSUED_AT: %v", err)
	}

	dataDir := os.Getenv("DATA_DIR")
	if dataDir == "" {
		dataDir = "data"
	}
	if err := os.MkdirAll(dataDir, 0o700); err != nil {
		log.Fatalf("failed to create DATA_DIR %q: %v", dataDir, err)
	}

	vaultRoot := os.Getenv("VAULT_ROOT")
	if vaultRoot == "" {
		vaultRoot = defaultVaultRoot
	}

	publicBaseURL := os.Getenv("PUBLIC_BASE_URL")
	if publicBaseURL == "" {
		publicBaseURL = defaultPublicBaseURL
	}

	emailTo := os.Getenv("EMAIL_TO")
	if emailTo == "" {
		emailTo = defaultEmailTo
	}

	emailUser := os.Getenv("EMAIL_USER")

	emailFrom := os.Getenv("EMAIL_FROM")
	if emailFrom == "" {
		emailFrom = emailUser
	}

	smtpHost := os.Getenv("SMTP_HOST")
	if smtpHost == "" {
		smtpHost = defaultSMTPHost
	}

	smtpPort := os.Getenv("SMTP_PORT")
	if smtpPort == "" {
		smtpPort = defaultSMTPPort
	}

	remarkableHost := os.Getenv("REMARKABLE_HOST")
	if remarkableHost == "" {
		remarkableHost = defaultRemarkableHost
	}

	remarkableSSHPort := os.Getenv("REMARKABLE_SSH_PORT")
	if remarkableSSHPort == "" {
		remarkableSSHPort = defaultRemarkableSSHPort
	}

	remarkableUser := os.Getenv("REMARKABLE_USER")
	if remarkableUser == "" {
		remarkableUser = defaultRemarkableUser
	}

	watchitlaterBaseURL := os.Getenv("WATCHITLATER_BASE_URL")
	if watchitlaterBaseURL == "" {
		watchitlaterBaseURL = defaultWatchitlaterBaseURL
	}

	return Config{
		AuthToken:             mustEnv("AUTH_TOKEN"),
		AuthTokenIssuedAt:     issuedAt,
		DataDir:               dataDir,
		DropboxAppKey:         os.Getenv("DROPBOX_APP_KEY"),
		DropboxRedirectURI:    os.Getenv("DROPBOX_REDIRECT_URI"),
		VaultRoot:             vaultRoot,
		PublicBaseURL:         publicBaseURL,
		EmailFrom:             emailFrom,
		EmailTo:               emailTo,
		EmailUser:             emailUser,
		EmailPass:             os.Getenv("EMAIL_PASS"),
		SMTPHost:              smtpHost,
		SMTPPort:              smtpPort,
		RemarkableHost:        remarkableHost,
		RemarkableSSHPort:     remarkableSSHPort,
		RemarkableUser:        remarkableUser,
		RemarkablePassword:    os.Getenv("REMARKABLE_PASSWORD"),
		WatchitlaterBaseURL:   watchitlaterBaseURL,
		WatchitlaterAuthToken: os.Getenv("WATCHITLATER_AUTH_TOKEN"),
		JournalDraftURL:       os.Getenv("JOURNAL_DRAFT_URL"),
		JournalDraftAPIKey:    os.Getenv("JOURNAL_DRAFT_API_KEY"),
		CommitHash:            os.Getenv("COMMIT_HASH"),
	}
}

func main() {
	cfg := loadConfig()

	port := os.Getenv("PORT")
	if port == "" {
		port = "8080"
	}

	log.Printf("randoread listening on :%s", port)
	log.Fatal(http.ListenAndServe(":"+port, newMux(cfg)))
}
