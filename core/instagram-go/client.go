package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"
	"sync"
	"time"

	"github.com/rs/zerolog"
	"go.mau.fi/util/exhttp"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/mautrix-meta/pkg/messagix/cookies"
	"go.mau.fi/mautrix-meta/pkg/messagix/types"
)

type clientConfig struct {
	Session *session `json:"session"`
	Locale  string   `json:"locale"`
	// "messenger" for Facebook Messenger; Instagram otherwise.
	Platform string `json:"platform"`
	// Where the core keeps its databases (Messenger's encrypted device store goes there).
	Directory  string          `json:"directory"`
	RawSession json.RawMessage `json:"-"`
}

// session is everything Messenfeur keeps for a signed-in Instagram account. The Rust core
// stores it encrypted and gives it back at the next start. It is secret.
type session struct {
	Cookies  *cookies.Cookies              `json:"cookies"`
	Native   *types.InstagramNativeSession `json:"native"`
	Device   *types.InstagramLoginDevice   `json:"device,omitempty"`
	FBID     int64                         `json:"fbid,string"`
	IGID     string                        `json:"igid"`
	Username string                        `json:"username"`
	Name     string                        `json:"name"`
	SeqID    int64                         `json:"seq_id,omitempty"`
	SeqTime  int64                         `json:"seq_time_ms,omitempty"`
	State    json.RawMessage               `json:"state,omitempty"`
	// The request limiter's recent history, so a restart does not reset it.
	Limits *limiterState `json:"limits,omitempty"`
}

type client struct {
	emitter emitter
	log     zerolog.Logger

	// lock serializes connect, disconnect and sign-in state. It is never taken by event
	// handlers: instameow calls them synchronously while connecting.
	lock      sync.Mutex
	sessionMu sync.Mutex // guards session
	session   *session
	device    *types.InstagramLoginDevice
	threadsMu sync.Mutex // guards threads

	login      *instameow.Client
	loginState *loginState
	// A sign-in lives across calls: Instagram's approval polling keeps running between them.
	loginCtx  context.Context
	loginStop context.CancelCauseFunc
	loginMu   sync.Mutex

	messaging *instameow.Client
	cancel    context.CancelFunc
	threads   map[string]*threadRef
	// Profile ids (IGIDs) of the people seen in threads, by messaging FBID: blocking and
	// group membership take them.
	igids map[string]string

	stickers stickerCache

	// Threads where a "typing" went out, so a stop is sent only after a start.
	typingMu sync.Mutex
	typingIn map[string]bool

	// Every request to Instagram goes through it.
	limiter *limiter
	// inbox: what the person has paged through, and the threads whose latest messages the
	// core already has (thread id → time of its latest stored message, ms).
	inboxMu    sync.Mutex
	cursors    map[string]*folderCursor
	known      map[string]int64
	background context.Context
}

// folderCursor is where the next page of a mailbox folder starts.
type folderCursor struct {
	next string
	more bool
}

// threadRef keeps the identifiers a thread is addressed by in different requests.
type threadRef struct {
	ID       string // used to send
	ThreadID string // used to mark read
	FBID     string // the thread's messaging id, which some real-time events carry
	Key      int64  // the thread's key, for the web upload
}

func newClient(config clientConfig, emitter emitter) *client {
	c := &client{
		emitter: emitter,
		log:     newLogger(),
		session: config.Session,
		threads: map[string]*threadRef{},
		igids:   map[string]string{},
		limiter: newLimiter(),
		cursors: map[string]*folderCursor{},
		known:   map[string]int64{},

		typingIn: map[string]bool{},
	}
	if config.Session != nil {
		c.device = config.Session.Device
		c.limiter.restore(config.Session.Limits)
	}
	c.limiter.onPause = func(until time.Time, reason string) {
		c.log.Warn().Time("until", until).Str("reason", reason).Msg("Paused requests to Instagram")
		c.emitter.emit(map[string]any{"type": "paused", "until_ms": until.UnixMilli(), "reason": reason})
		c.saveSession()
	}
	return c
}

func (c *client) logger() *zerolog.Logger { return &c.log }

func (c *client) close() {
	c.lock.Lock()
	defer c.lock.Unlock()
	c.stopLocked()
}

// requestCost is how many requests to Instagram a method makes, and whether it waits for
// the limiter. Signing in and out is counted but never held back.
func requestCost(method string) (cost int, wait bool) {
	switch method {
	case "login.submit", "logout":
		return 1, false
	case "login.cancel", "disconnect", "reconnect", "typing", "thread.theme":
		// Typing takes its slot itself, only when one is free at once (see setTyping); a
		// thread's theme is read later as background work.
		return 0, false
	case "connect":
		return 3, true
	case "mark_read", "send_media", "share.load":
		return 2, true
	default:
		return 1, true
	}
}

// limited runs a method through the limiter and lets it learn from Instagram's answer.
func (c *client) limited(ctx context.Context, method string, run func() (any, error)) (any, error) {
	cost, wait := requestCost(method)
	if wait {
		if err := c.limiter.wait(ctx, interactive, cost); err != nil {
			return nil, err
		}
	} else if cost > 0 {
		c.limiter.record(cost)
	}
	result, err := run()
	c.limiter.observe(err)
	return result, err
}

// callData runs a method that carries bytes as well as JSON parameters.
func (c *client) callData(method string, params, data []byte) (any, error) {
	// Uploads of long videos on slow networks take time.
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
	defer cancel()
	return c.limited(ctx, method, func() (any, error) { return c.callDataMethod(ctx, method, params, data) })
}

func (c *client) callDataMethod(ctx context.Context, method string, params, data []byte) (any, error) {
	switch method {
	case "send_media":
		var request mediaRequest
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.sendMedia(ctx, request, data)
	default:
		return nil, withKind(errorInvalid, fmt.Errorf("unknown method %q", method))
	}
}

func (c *client) call(method string, params []byte) (any, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	switch method {
	case "login.submit", "login.cancel":
		// Sign-in calls use the sign-in's own context: waiting for an approval may take
		// minutes, and the service's polling must outlive each call.
		ctx = context.Background()
	}
	return c.limited(ctx, method, func() (any, error) { return c.callMethod(ctx, method, params) })
}

func (c *client) callMethod(ctx context.Context, method string, params []byte) (any, error) {
	switch method {
	case "login.submit":
		var input map[string]string
		if err := json.Unmarshal(params, &input); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.loginSubmit(ctx, input)
	case "login.cancel":
		return c.loginCancel(ctx)
	case "connect":
		var request struct {
			// Threads whose latest messages the core has: thread id → time of the latest.
			Known map[string]int64 `json:"known"`
		}
		_ = json.Unmarshal(params, &request)
		return c.connect(ctx, request.Known)
	case "inbox.more":
		return c.loadMoreThreads(ctx, "INBOX")
	case "requests.load":
		return c.loadMoreThreads(ctx, "PENDING")
	case "reconnect":
		c.lock.Lock()
		messaging := c.messaging
		c.lock.Unlock()
		if messaging != nil {
			messaging.ForceReconnect()
		}
		return true, nil
	case "disconnect":
		c.close()
		return true, nil
	case "send_text":
		var request struct {
			Thread  string `json:"thread"`
			Text    string `json:"text"`
			OTID    string `json:"otid"`
			ReplyTo string `json:"reply_to,omitempty"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.sendText(ctx, request.Thread, request.Text, request.OTID, request.ReplyTo)
	case "send_sticker":
		var request struct {
			Thread  string `json:"thread"`
			Sticker string `json:"sticker"`
			OTID    string `json:"otid"`
			ReplyTo string `json:"reply_to,omitempty"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.sendSticker(ctx, request.Thread, request.Sticker, request.OTID, request.ReplyTo)
	case "stickers.tray":
		return c.stickerTray(ctx)
	case "mark_read":
		var request struct {
			Thread      string `json:"thread"`
			MessageID   string `json:"message_id"`
			TimestampMS int64  `json:"timestamp_ms"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return true, c.markRead(ctx, request.Thread, request.MessageID, request.TimestampMS)
	case "messages.before":
		var request struct {
			Thread string `json:"thread"`
			Before string `json:"before_message_id"`
			Count  int    `json:"count"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.messagesBefore(ctx, request.Thread, request.Before, request.Count)
	case "share.redirect":
		var request struct {
			URL string `json:"url"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, errors.New("invalid share request"))
		}
		return redirectShare(ctx, request.URL)
	case "share.load":
		var request shareTarget
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, errors.New("invalid share request"))
		}
		return c.loadShare(ctx, request)
	case "users.search":
		var request struct {
			Query string `json:"query"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.searchUsers(ctx, request.Query)
	case "thread.with":
		var request struct {
			FBID string `json:"fbid"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.threadWith(ctx, request.FBID)
	case "send_to_user":
		var request struct {
			IGID string `json:"igid"`
			FBID string `json:"fbid"`
			Text string `json:"text"`
			OTID string `json:"otid"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.sendToUser(ctx, request.IGID, request.FBID, request.Text, request.OTID)
	case "react":
		var request struct {
			Thread    string `json:"thread"`
			MessageID string `json:"message_id"`
			Emoji     string `json:"emoji"`
			Remove    bool   `json:"remove"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return true, c.react(ctx, request.Thread, request.MessageID, request.Emoji, request.Remove)
	case "unsend":
		var request struct {
			Thread    string `json:"thread"`
			MessageID string `json:"message_id"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return true, c.unsend(ctx, request.Thread, request.MessageID)
	case "edit":
		var request struct {
			Thread    string `json:"thread"`
			MessageID string `json:"message_id"`
			Text      string `json:"text"`
			OTID      string `json:"otid"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return true, c.edit(ctx, request.Thread, request.MessageID, request.Text, request.OTID)
	case "group.create":
		var request struct {
			FBIDs []string `json:"fbids"`
			OTID  string   `json:"otid"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.createGroup(ctx, request.FBIDs, request.OTID)
	case "group.rename":
		var request struct {
			Thread string `json:"thread"`
			Title  string `json:"title"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return true, c.renameGroup(ctx, request.Thread, request.Title)
	case "request.accept", "thread.delete":
		var request struct {
			Thread string `json:"thread"`
			OTID   string `json:"otid"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		if method == "request.accept" {
			return true, c.acceptRequest(ctx, request.Thread, request.OTID)
		}
		return true, c.deleteThread(ctx, request.Thread)
	case "thread.mute", "group.leave", "group.add", "group.remove", "user.block":
		var request struct {
			Thread  string   `json:"thread"`
			Muted   bool     `json:"muted"`
			Person  string   `json:"person"`
			People  []string `json:"people"`
			Blocked bool     `json:"blocked"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		switch method {
		case "thread.mute":
			return true, c.muteThread(ctx, request.Thread, request.Muted)
		case "group.leave":
			return true, c.leaveGroup(ctx, request.Thread)
		case "group.add":
			return true, c.addMembers(ctx, request.Thread, request.People)
		case "group.remove":
			return true, c.removeMember(ctx, request.Thread, request.Person)
		default:
			return true, c.block(ctx, request.Person, request.Blocked)
		}
	case "themes.catalog":
		return c.themeCatalog(ctx)
	case "thread.theme", "thread.set_theme":
		var request struct {
			Thread string `json:"thread"`
			Theme  string `json:"theme"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		if method == "thread.theme" {
			c.refreshThemeLater(request.Thread)
			return true, nil
		}
		return true, c.setTheme(ctx, request.Thread, request.Theme)
	case "typing":
		var request struct {
			Thread string `json:"thread"`
			Typing bool   `json:"typing"`
		}
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.setTyping(ctx, request.Thread, request.Typing)
	case "logout":
		return true, c.logout(ctx)
	default:
		return nil, withKind(errorInvalid, fmt.Errorf("unknown method %q", method))
	}
}

func (c *client) newInstameow(cookieJar *cookies.Cookies) *instameow.Client {
	return instameow.NewClient(instameow.ClientParams{
		Cookies:           cookieJar,
		Log:               c.log,
		Settings:          exhttp.SensibleClientSettings,
		MobileLoginDevice: c.device,
		SaveMobileLoginDevice: func(_ context.Context, device types.InstagramLoginDevice) error {
			c.device = &device
			return nil
		},
	})
}

// saveSession publishes the session so the core stores it.
func (c *client) saveSession() {
	limits := c.limiter.snapshot()
	c.sessionMu.Lock()
	if c.session != nil {
		c.session.Limits = limits
	}
	data, err := json.Marshal(c.session)
	empty := c.session == nil
	c.sessionMu.Unlock()
	if err != nil || empty {
		return
	}
	c.emitter.emit(map[string]any{"type": "session", "session": json.RawMessage(data)})
}

// currentSession returns a copy of the session pointer's fields needed to connect.
func (c *client) currentSession() *session {
	c.sessionMu.Lock()
	defer c.sessionMu.Unlock()
	return c.session
}

func (c *client) stopLocked() {
	if c.cancel != nil {
		c.cancel()
		c.cancel = nil
	}
	if c.messaging != nil {
		c.messaging.Disconnect()
		c.messaging = nil
	}
}

// connect starts messaging for the stored session: loads the inbox, publishes it, then
// keeps the real-time stream open in the background.
func (c *client) connect(ctx context.Context, known map[string]int64) (any, error) {
	c.lock.Lock()
	defer c.lock.Unlock()
	c.inboxMu.Lock()
	c.known = map[string]int64{}
	for thread, latest := range known {
		c.known[thread] = latest
	}
	c.inboxMu.Unlock()
	return c.connectLocked(ctx)
}

func (c *client) connectLocked(ctx context.Context) (any, error) {
	current := c.currentSession()
	if current == nil || current.Cookies == nil {
		return nil, withKind(errorSessionEnded, errors.New("not signed in"))
	}
	c.stopLocked()
	messaging := c.newInstameow(current.Cookies)
	messaging.SetInstagramNativeSession(current.Native)
	if current.SeqID != 0 {
		messaging.SetSeqID(current.SeqID, time.UnixMilli(current.SeqTime))
	}
	messaging.SetEventHandler(c.handleEvent)
	viewer, mailbox, err := messaging.LoadIndex(ctx)
	if err != nil {
		return nil, err
	}
	c.messaging = messaging
	c.sessionMu.Lock()
	c.session.FBID = messaging.GetOwnFBID()
	c.session.IGID = viewer.ID
	c.session.Username = viewer.GetUsername()
	c.session.Name = viewer.GetName()
	c.session.SeqID = mailbox.UQSeqID
	c.session.SeqTime = time.Now().UnixMilli()
	account := map[string]any{
		"fbid":     fmt.Sprint(c.session.FBID),
		"username": c.session.Username,
		"name":     c.session.Name,
	}
	c.sessionMu.Unlock()
	c.saveSession()
	// Like the official app: the first page of the inbox, then the real-time stream. Older
	// conversations load when the person scrolls to them; previews are fetched only for
	// conversations that changed since the core last saw them.
	stale := c.publishMailbox(mailbox)
	page := mailbox.ThreadsByFolder.PageInfo
	background, cancel := context.WithCancel(context.Background())
	c.inboxMu.Lock()
	c.cursors = map[string]*folderCursor{"INBOX": {next: page.EndCursor, more: page.HasNextPage && page.EndCursor != ""}}
	c.background = background
	c.inboxMu.Unlock()
	c.cancel = cancel
	go messaging.Connect(background)
	go c.fillPreviews(background, messaging, stale)
	return account, nil
}

func (c *client) handleEvent(ctx context.Context, raw slidetypes.ClientEvent) error {
	switch event := raw.(type) {
	case *slidetypes.Connected:
		c.emitter.emit(map[string]any{"type": "connection", "state": "connected"})
	case *slidetypes.Disconnected:
		message := ""
		if event.Error != nil {
			message = event.Error.Error()
		}
		c.emitter.emit(map[string]any{"type": "connection", "state": "disconnected", "message": message})
	case *slidetypes.AuthError:
		c.emitter.emit(map[string]any{"type": "auth_error", "error": describeError(event.Error)})
	case *slidetypes.ResnapshotRequired:
		c.emitter.emit(map[string]any{"type": "resnapshot"})
	case *slidetypes.SeqIDUpdate:
		c.sessionMu.Lock()
		if c.session != nil {
			c.session.SeqID = event.SeqID
			c.session.SeqTime = event.Timestamp.UnixMilli()
		}
		c.sessionMu.Unlock()
		c.saveSession()
	case *slidetypes.ReconnectionStateUpdate:
		c.sessionMu.Lock()
		if c.session != nil {
			c.session.State = event.State
		}
		c.sessionMu.Unlock()
	case *slidetypes.TypingNotification:
		senderIGID := strconv.FormatInt(event.SenderID, 10)
		if own := c.currentSession(); own != nil && own.IGID == senderIGID {
			break
		}
		thread, sender, ok := c.typingTarget(event.ThreadID, senderIGID)
		if !ok || sender == c.ownFBID() {
			break
		}
		c.emitter.emit(map[string]any{
			"type":   "typing",
			"thread": thread,
			"sender": sender,
			"active": event.ActivityStatus == 1,
			"ttl_ms": event.TTL,
		})
	case *slidetypes.Delta:
		c.handleDelta(event)
	}
	return nil
}
