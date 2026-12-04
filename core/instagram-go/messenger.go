package main

// Messenger: Facebook Messenger through mautrix-meta's messagix, the implementation the
// mautrix-meta bridge uses. It signs in as Messenger Lite for Android (Meta's own sign-in
// screens, with their second factors and checks), keeps the lightspeed socket open for the
// inbox, and links an end-to-end encrypted device (Messenger's encryption runs on
// WhatsApp's protocol, through whatsmeow) for encrypted chats.
//
// It answers the same calls and publishes the same events as the Instagram client, so the
// Rust core treats both alike. Every request to Meta goes through the same kind of limiter.

import (
	"context"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"sync"
	"time"

	"github.com/google/uuid"
	"github.com/rs/zerolog"
	"go.mau.fi/util/exhttp"
	"go.mau.fi/util/random"
	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/store"
	"go.mau.fi/whatsmeow/store/sqlstore"
	waTypes "go.mau.fi/whatsmeow/types"
	waLog "go.mau.fi/whatsmeow/util/log"
	"maunium.net/go/mautrix/bridgev2"

	"go.mau.fi/mautrix-meta/pkg/messagix"
	"go.mau.fi/mautrix-meta/pkg/messagix/bloks"
	"go.mau.fi/mautrix-meta/pkg/messagix/cookies"
	"go.mau.fi/mautrix-meta/pkg/messagix/table"
	"go.mau.fi/mautrix-meta/pkg/messagix/types"
)

// messengerSession is everything Messenfeur keeps for a signed-in Messenger account. The
// Rust core stores it encrypted. It is secret: it holds the session cookies and the key of
// the encrypted device's store.
type messengerSession struct {
	Platform string                      `json:"platform"`
	Cookies  *cookies.Cookies            `json:"cookies"`
	Native   *types.NativeSession        `json:"native"`
	Device   *types.MessengerLoginDevice `json:"device,omitempty"`
	FBID     int64                       `json:"fbid,string"`
	Name     string                      `json:"name"`
	// The encrypted device: its number once registered, and the key of its store.
	WADevice uint16        `json:"wa_device,omitempty"`
	StoreKey string        `json:"store_key,omitempty"`
	Limits   *limiterState `json:"limits,omitempty"`
}

// messengerThread is what the client remembers of a thread to address it and describe it.
type messengerThread struct {
	key        int64            // lightspeed thread key
	kind       table.ThreadType // encrypted threads go through whatsmeow
	title      string
	lastActive int64
	lastRead   int64
	unread     int64
	muted      bool
	request    bool
	members    map[int64]int64 // participant → read watermark
	nicknames  map[int64]string
}

type messengerContact struct {
	name     string
	username string
	avatar   string
}

type messengerClient struct {
	emitter   emitter
	log       zerolog.Logger
	directory string

	// lock serializes connect, disconnect and sign-in. Event handlers never take it.
	lock      sync.Mutex
	sessionMu sync.Mutex
	session   *messengerSession

	loginMu   sync.Mutex
	login     *messagix.Client
	loginCtx  context.Context
	loginStop context.CancelCauseFunc

	mx         *messagix.Client
	background context.Context
	cancel     context.CancelFunc
	connected  chan struct{}

	e2eeMu    sync.Mutex
	db        *sql.DB
	container *sqlstore.Container
	wa        *whatsmeow.Client

	limiter *limiter

	stateMu  sync.Mutex
	threads  map[string]*messengerThread
	contacts map[int64]*messengerContact
	// Encrypted groups: lightspeed thread key → their WhatsApp group id.
	hybrid map[int64]int64
	// Oldest message known per thread, to page back.
	oldest map[string]oldestMessage
	// Who sent recent encrypted messages, to send read receipts.
	senders  map[string]waTypes.JID
	typingIn map[string]bool
	// Threads whose latest messages the core already has.
	known map[string]int64
}

type oldestMessage struct {
	id string
	ts int64
}

func newMessengerClient(config clientConfig, emitter emitter) *messengerClient {
	c := &messengerClient{
		emitter:   emitter,
		log:       newLogger().With().Str("service", "messenger").Logger(),
		directory: config.Directory,
		limiter:   newLimiter(),
		threads:   map[string]*messengerThread{},
		contacts:  map[int64]*messengerContact{},
		hybrid:    map[int64]int64{},
		oldest:    map[string]oldestMessage{},
		senders:   map[string]waTypes.JID{},
		typingIn:  map[string]bool{},
		known:     map[string]int64{},
	}
	if len(config.RawSession) > 0 && string(config.RawSession) != "null" {
		var session messengerSession
		if json.Unmarshal(config.RawSession, &session) == nil {
			c.session = &session
			c.limiter.restore(session.Limits)
		}
	}
	c.limiter.onPause = func(until time.Time, reason string) {
		c.log.Warn().Time("until", until).Str("reason", reason).Msg("Paused requests to Messenger")
		c.emitter.emit(map[string]any{"type": "paused", "until_ms": until.UnixMilli(), "reason": reason})
		c.saveSession()
	}
	return c
}

func (c *messengerClient) logger() *zerolog.Logger { return &c.log }

func (c *messengerClient) close() {
	c.lock.Lock()
	defer c.lock.Unlock()
	c.stopLocked()
}

func (c *messengerClient) stopLocked() {
	if c.cancel != nil {
		c.cancel()
		c.cancel = nil
	}
	if c.mx != nil {
		c.mx.Disconnect()
		c.mx = nil
	}
	c.e2eeMu.Lock()
	if c.wa != nil {
		c.wa.Disconnect()
		c.wa = nil
	}
	if c.db != nil {
		_ = c.db.Close()
		c.db, c.container = nil, nil
	}
	c.e2eeMu.Unlock()
}

// saveSession publishes the session so the core stores it.
func (c *messengerClient) saveSession() {
	limits := c.limiter.snapshot()
	c.sessionMu.Lock()
	if c.session == nil {
		c.sessionMu.Unlock()
		return
	}
	c.session.Limits = limits
	c.session.Platform = "messenger"
	data, err := json.Marshal(c.session)
	c.sessionMu.Unlock()
	if err == nil {
		c.emitter.emit(map[string]any{"type": "session", "session": json.RawMessage(data)})
	}
}

func messengerRequestCost(method string) (cost int, wait bool) {
	switch method {
	case "login.submit", "logout":
		return 1, false
	case "login.cancel", "disconnect", "reconnect", "typing", "media.download":
		return 0, false
	case "connect":
		return 3, true
	case "send_media":
		return 2, true
	default:
		return 1, true
	}
}

func (c *messengerClient) limited(ctx context.Context, method string, run func() (any, error)) (any, error) {
	cost, wait := messengerRequestCost(method)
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

func (c *messengerClient) call(method string, params []byte) (any, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	if method == "login.submit" || method == "login.cancel" {
		ctx = context.Background()
	}
	return c.limited(ctx, method, func() (any, error) { return c.callMethod(ctx, method, params) })
}

func (c *messengerClient) callData(method string, params, data []byte) (any, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
	defer cancel()
	return c.limited(ctx, method, func() (any, error) {
		if method != "send_media" {
			return nil, withKind(errorInvalid, fmt.Errorf("unknown method %q", method))
		}
		var request mediaRequest
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.sendMedia(ctx, request, data)
	})
}

func (c *messengerClient) callMethod(ctx context.Context, method string, params []byte) (any, error) {
	var request struct {
		Thread    string            `json:"thread"`
		Text      string            `json:"text"`
		OTID      string            `json:"otid"`
		ReplyTo   string            `json:"reply_to"`
		MessageID string            `json:"message_id"`
		Timestamp int64             `json:"timestamp_ms"`
		Emoji     string            `json:"emoji"`
		Remove    bool              `json:"remove"`
		Before    string            `json:"before_message_id"`
		Count     int               `json:"count"`
		Query     string            `json:"query"`
		FBID      string            `json:"fbid"`
		FBIDs     []string          `json:"fbids"`
		Title     string            `json:"title"`
		Muted     bool              `json:"muted"`
		Person    string            `json:"person"`
		People    []string          `json:"people"`
		Typing    bool              `json:"typing"`
		Known     map[string]int64  `json:"known"`
		Ref       string            `json:"ref"`
		Input     map[string]string `json:"-"`
	}
	if method == "login.submit" {
		var input map[string]string
		if err := json.Unmarshal(params, &input); err != nil {
			return nil, withKind(errorInvalid, err)
		}
		return c.loginSubmit(ctx, input)
	}
	if len(params) > 0 {
		if err := json.Unmarshal(params, &request); err != nil {
			return nil, withKind(errorInvalid, err)
		}
	}
	switch method {
	case "login.cancel":
		return c.loginCancel()
	case "connect":
		return c.connect(ctx, request.Known)
	case "reconnect":
		c.lock.Lock()
		mx := c.mx
		c.lock.Unlock()
		if mx != nil {
			mx.ForceReconnect()
		}
		return true, nil
	case "disconnect":
		c.close()
		return true, nil
	case "inbox.more", "requests.load":
		return c.loadMoreThreads(ctx)
	case "send_text":
		return c.sendText(ctx, request.Thread, request.Text, request.OTID, request.ReplyTo)
	case "mark_read":
		return true, c.markRead(ctx, request.Thread, request.MessageID, request.Timestamp)
	case "messages.before":
		return c.messagesBefore(ctx, request.Thread, request.Before)
	case "users.search":
		return c.searchUsers(ctx, request.Query)
	case "thread.with":
		return c.threadWith(request.FBID)
	case "send_to_user":
		return c.sendToUser(ctx, request.FBID, request.Text, request.OTID)
	case "react":
		return true, c.react(ctx, request.Thread, request.MessageID, request.Emoji, request.Remove)
	case "unsend":
		return true, c.unsend(ctx, request.Thread, request.MessageID)
	case "edit":
		return true, c.edit(ctx, request.Thread, request.MessageID, request.Text)
	case "group.create":
		return c.createGroup(ctx, request.FBIDs, request.OTID)
	case "group.rename":
		return true, c.renameGroup(ctx, request.Thread, request.Title)
	case "request.accept":
		return true, c.acceptRequest(ctx, request.Thread)
	case "thread.delete":
		return true, c.deleteThread(ctx, request.Thread)
	case "thread.mute":
		return true, c.muteThread(ctx, request.Thread, request.Muted)
	case "group.leave":
		return true, c.removeMember(ctx, request.Thread, strconv.FormatInt(c.ownFBID(), 10))
	case "group.add":
		return true, c.addMembers(ctx, request.Thread, request.People)
	case "group.remove":
		return true, c.removeMember(ctx, request.Thread, request.Person)
	case "typing":
		return true, c.setTyping(ctx, request.Thread, request.Typing)
	case "media.download":
		return c.downloadMedia(ctx, request.Ref)
	case "stickers.tray":
		return map[string]any{"packs": []any{}}, nil
	case "logout":
		return true, c.logout(ctx)
	default:
		return nil, withKind(errorUnsupported, fmt.Errorf("Messenger does not support %q", method))
	}
}

func (c *messengerClient) newMessagix(jar *cookies.Cookies) *messagix.Client {
	return messagix.NewClient(jar, c.log, &messagix.Config{ClientSettings: exhttp.SensibleClientSettings})
}

func (c *messengerClient) ownFBID() int64 {
	c.sessionMu.Lock()
	defer c.sessionMu.Unlock()
	if c.session == nil {
		return 0
	}
	return c.session.FBID
}

// Sign-in

// loginSubmit advances Meta's sign-in screens. The first call (empty input) returns the
// first step; each next call carries the fields of the step before. Returns {"step": …} or
// {"complete": account}.
func (c *messengerClient) loginSubmit(_ context.Context, input map[string]string) (any, error) {
	c.loginMu.Lock()
	defer c.loginMu.Unlock()

	c.lock.Lock()
	if c.login == nil {
		c.login = c.newMessagix(&cookies.Cookies{Platform: types.MessengerLiteAndroid})
		c.sessionMu.Lock()
		if c.session != nil && c.session.Device != nil {
			c.login.MessengerLite.SetLoginDevice(c.session.Device)
		}
		c.sessionMu.Unlock()
		c.loginCtx, c.loginStop = context.WithCancelCause(context.Background())
	}
	login, loginCtx := c.login, c.loginCtx
	c.lock.Unlock()

	if len(input) == 0 {
		input = nil
	}
	step, jar, err := login.MessengerLite.DoLoginSteps(loginCtx, input)
	device := login.MessengerLite.GetLoginDevice()

	c.lock.Lock()
	defer c.lock.Unlock()
	if err != nil {
		if !errors.Is(err, bridgev2.ErrLoginStepCancelled) {
			c.endLoginLocked()
		}
		if errors.As(err, &bloks.CheckpointError{}) {
			return nil, withKind(errorCheckpoint, err)
		}
		return nil, loginError(err)
	}
	if step != nil {
		return map[string]any{"step": normalizeStep(step)}, nil
	}
	native := login.MessengerLite.GetNativeSession()
	c.endLoginLocked()
	if jar == nil || jar.GetUserID() <= 0 {
		return nil, withKind(errorInternal, errors.New("Messenger did not return a session"))
	}
	jar.Platform = types.MessengerLiteAndroid
	c.sessionMu.Lock()
	previousKey := ""
	if c.session != nil && c.session.FBID == jar.GetUserID() {
		previousKey = c.session.StoreKey
	}
	c.session = &messengerSession{
		Platform: "messenger", Cookies: jar, Native: native, Device: &device, FBID: jar.GetUserID(), StoreKey: previousKey,
	}
	c.sessionMu.Unlock()
	c.limiter.clear()
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	account, err := c.connectLocked(ctx, nil)
	if err != nil {
		return nil, err
	}
	return map[string]any{"complete": account}, nil
}

func (c *messengerClient) endLoginLocked() {
	if c.loginStop != nil {
		c.loginStop(bridgev2.ErrLoginStepCancelled)
	}
	c.login, c.loginCtx, c.loginStop = nil, nil, nil
}

func (c *messengerClient) loginCancel() (any, error) {
	c.lock.Lock()
	login, stop := c.login, c.loginStop
	c.lock.Unlock()
	if login != nil {
		_ = login.MessengerLite.CancelLoginStep(context.Background())
	}
	if stop != nil {
		stop(bridgev2.ErrLoginStepCancelled)
	}
	c.loginMu.Lock()
	defer c.loginMu.Unlock()
	c.lock.Lock()
	defer c.lock.Unlock()
	c.endLoginLocked()
	return true, nil
}

// Connection

type messengerAccount struct {
	FBID     string `json:"fbid"`
	Username string `json:"username"`
	Name     string `json:"name"`
}

func (c *messengerClient) connect(ctx context.Context, known map[string]int64) (any, error) {
	c.lock.Lock()
	defer c.lock.Unlock()
	return c.connectLocked(ctx, known)
}

// connectLocked loads the inbox page (as the app does at start), then opens the socket. The
// first table and the live ones go through the same handler.
func (c *messengerClient) connectLocked(ctx context.Context, known map[string]int64) (any, error) {
	c.sessionMu.Lock()
	session := c.session
	c.sessionMu.Unlock()
	if session == nil || session.Cookies == nil {
		return nil, withKind(errorSessionEnded, errors.New("no Messenger session"))
	}
	c.stopLocked()
	if known != nil {
		c.stateMu.Lock()
		c.known = known
		c.stateMu.Unlock()
	}
	jar := &cookies.Cookies{Platform: types.MessengerLiteAndroid}
	jar.UpdateValues(session.Cookies.GetAll())
	mx := c.newMessagix(jar)
	mx.MessengerLite.SetNativeSession(session.Native)
	user, initial, err := mx.LoadMessagesPage(ctx)
	if err != nil {
		return nil, err
	}
	c.sessionMu.Lock()
	c.session.Name = user.GetName()
	c.session.Cookies = mx.GetCookies()
	c.sessionMu.Unlock()
	c.saveSession()

	background, cancel := context.WithCancel(context.Background())
	c.mx, c.background, c.cancel = mx, background, cancel
	c.connected = make(chan struct{})
	connected := c.connected
	var once sync.Once
	mx.SetEventHandler(func(ctx context.Context, raw any) {
		switch event := raw.(type) {
		case *table.LSTable:
			c.applyTable(event, true)
		case *messagix.ConnectedEvent:
			once.Do(func() {
				close(connected)
				c.applyTable(initial, false)
				go c.connectE2EE(background, mx)
			})
			c.emitter.emit(map[string]any{"type": "connection", "state": "connected"})
		case *messagix.ReconnectedEvent:
			c.emitter.emit(map[string]any{"type": "connection", "state": "connected"})
		case *messagix.TransientDisconnectEvent:
			c.emitter.emit(map[string]any{"type": "connection", "state": "connecting"})
		case *messagix.PermanentErrorEvent:
			c.emitter.emit(map[string]any{"type": "auth_error", "error": describeError(withKind(errorSessionEnded, event.Err))})
		}
	})
	if err := mx.Connect(background); err != nil {
		cancel()
		c.mx = nil
		return nil, err
	}
	return messengerAccount{FBID: strconv.FormatInt(user.GetFBID(), 10), Name: user.GetName()}, nil
}

// waitConnected waits for the socket's first connection.
func (c *messengerClient) socket(ctx context.Context) (*messagix.Client, error) {
	c.lock.Lock()
	mx, connected := c.mx, c.connected
	c.lock.Unlock()
	if mx == nil {
		return nil, withKind(errorNetwork, errors.New("Messenger is not connected"))
	}
	select {
	case <-connected:
	case <-ctx.Done():
		return nil, withKind(errorNetwork, ctx.Err())
	}
	if err := mx.WaitUntilCanSendMessages(ctx, 15*time.Second); err != nil {
		return nil, withKind(errorNetwork, err)
	}
	return mx, nil
}

func (c *messengerClient) logout(ctx context.Context) error {
	c.lock.Lock()
	mx := c.mx
	c.lock.Unlock()
	if mx != nil {
		_ = mx.MessengerLite.Logout(ctx)
	}
	c.close()
	if path := c.storePath(); path != "" {
		for _, suffix := range []string{"", "-wal", "-shm"} {
			_ = os.Remove(path + suffix)
		}
	}
	return nil
}

// Encrypted chats

func (c *messengerClient) storePath() string {
	fbid := c.ownFBID()
	if c.directory == "" || fbid == 0 {
		return ""
	}
	return filepath.Join(c.directory, fmt.Sprintf("messenger-%d.db", fbid))
}

// connectE2EE opens the encrypted device's store (registering the device the first time)
// and connects it. Failures leave the unencrypted chats working.
func (c *messengerClient) connectE2EE(ctx context.Context, mx *messagix.Client) {
	if err := c.openE2EE(ctx, mx); err != nil {
		c.log.Warn().Err(err).Msg("Encrypted chats unavailable")
	}
}

func (c *messengerClient) openE2EE(ctx context.Context, mx *messagix.Client) error {
	c.e2eeMu.Lock()
	defer c.e2eeMu.Unlock()
	if c.wa != nil {
		return nil
	}
	path := c.storePath()
	if path == "" {
		return errors.New("no store directory")
	}
	c.sessionMu.Lock()
	if c.session.StoreKey == "" {
		c.session.StoreKey = hex.EncodeToString(random.Bytes(32))
	}
	key, fbid, deviceNumber := c.session.StoreKey, c.session.FBID, c.session.WADevice
	var deviceUUID uuid.UUID
	if c.session.Native != nil {
		deviceUUID = c.session.Native.DeviceID
	}
	c.sessionMu.Unlock()
	c.saveSession()

	if c.db == nil {
		dsn := "file:" + path + "?vfs=adiantum&_pragma=hexkey('" + key + "')" +
			"&_pragma=foreign_keys(1)&_pragma=journal_mode(WAL)&_pragma=temp_store(memory)&_pragma=busy_timeout(10000)"
		db, err := sql.Open("sqlite3", dsn)
		if err != nil {
			return err
		}
		db.SetMaxOpenConns(1)
		container := sqlstore.NewWithDB(db, "sqlite3", waLog.Noop)
		if err := container.Upgrade(ctx); err != nil {
			_ = db.Close()
			return err
		}
		c.db, c.container = db, container
	}
	var device *store.Device
	if deviceNumber != 0 {
		found, err := c.container.GetDevice(ctx, waTypes.JID{User: strconv.FormatInt(fbid, 10), Device: deviceNumber, Server: waTypes.MessengerServer})
		if err != nil {
			return err
		}
		device = found
	}
	if device == nil {
		device = c.container.NewDevice()
		if deviceUUID != uuid.Nil {
			device.FacebookUUID = deviceUUID
		}
		mx.SetDevice(device)
		if err := mx.RegisterE2EE(ctx, fbid); err != nil {
			return err
		}
		if err := device.Save(ctx); err != nil {
			return err
		}
		c.sessionMu.Lock()
		c.session.WADevice = device.ID.Device
		c.sessionMu.Unlock()
		c.saveSession()
	} else {
		mx.SetDevice(device)
	}
	wa, err := mx.PrepareE2EEClient()
	if err != nil {
		return err
	}
	wa.AddEventHandler(c.handleE2EE)
	if err := wa.Connect(); err != nil {
		return err
	}
	c.wa = wa
	return nil
}

func (c *messengerClient) e2ee(ctx context.Context) (*whatsmeow.Client, error) {
	deadline := time.Now().Add(20 * time.Second)
	for {
		c.e2eeMu.Lock()
		wa := c.wa
		c.e2eeMu.Unlock()
		if wa != nil && wa.IsConnected() {
			return wa, nil
		}
		if time.Now().After(deadline) || ctx.Err() != nil {
			return nil, withKind(errorNetwork, errors.New("encrypted chats are not connected"))
		}
		time.Sleep(250 * time.Millisecond)
	}
}
