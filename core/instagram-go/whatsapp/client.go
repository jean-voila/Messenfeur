// Package whatsapp is Messenfeur's WhatsApp client: whatsmeow (the multi-device protocol
// implementation used by the mautrix-whatsapp bridge), linked as a companion device of the
// person's phone, behind the same JSON-in, JSON-out calls as the Instagram client.
//
// The device's keys and sessions live in whatsmeow's SQL store, in an SQLite database
// encrypted with Adiantum (github.com/ncruces/go-sqlite3, pure Go) under a random key the
// Rust core keeps in the account's secret. Nothing else is written to disk.
package whatsapp

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"regexp"
	"strings"
	"sync"
	"time"

	_ "github.com/ncruces/go-sqlite3/driver"
	_ "github.com/ncruces/go-sqlite3/vfs/adiantum"
	"github.com/rs/zerolog"
	"go.mau.fi/whatsmeow"
	waBinary "go.mau.fi/whatsmeow/binary"
	"go.mau.fi/whatsmeow/proto/waCompanionReg"
	"go.mau.fi/whatsmeow/store"
	"go.mau.fi/whatsmeow/store/sqlstore"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	waLog "go.mau.fi/whatsmeow/util/log"
	"google.golang.org/protobuf/proto"
)

// Emitter sends an event to the Rust core. It must not block.
type Emitter func(event any)

// Config opens a client. Store is the database path; Key its 32-byte key in hex.
type Config struct {
	Store string `json:"store"`
	Key   string `json:"key"`
}

// Error kinds the Rust core reads.
const (
	KindSessionEnded = "session_ended"
	KindNetwork      = "network"
	KindInvalid      = "invalid"
	KindService      = "service"
)

// Error is a failure with a kind for the core.
type Error struct {
	Kind    string `json:"kind"`
	Message string `json:"message"`
}

func (e *Error) Error() string { return e.Message }

func fail(kind, format string, args ...any) error {
	return &Error{Kind: kind, Message: fmt.Sprintf(format, args...)}
}

// Describe gives the JSON shape of an error.
func Describe(err error) map[string]any {
	var typed *Error
	if errors.As(err, &typed) {
		return map[string]any{"kind": typed.Kind, "message": typed.Message}
	}
	if errors.Is(err, whatsmeow.ErrNotLoggedIn) || errors.Is(err, whatsmeow.ErrNotConnected) {
		return map[string]any{"kind": KindNetwork, "message": err.Error()}
	}
	return map[string]any{"kind": KindService, "message": err.Error()}
}

// Client is one WhatsApp account, linked or being linked.
type Client struct {
	emit Emitter
	log  zerolog.Logger

	// lock serializes connect, link and close. Event handlers never take it: whatsmeow calls
	// them from its own goroutines while connecting.
	lock      sync.Mutex
	db        *sql.DB
	container *sqlstore.Container
	wa        *whatsmeow.Client
	// The number a pairing code was asked for, to ask again when WhatsApp wants a new one.
	pairingPhone string
	ctx          context.Context
	cancel    context.CancelFunc

	// Addressing mode of groups (LID or phone number), learned from their info.
	groupsMu sync.Mutex
	lidGroup map[types.JID]bool
	// Whose message each recent id is, as WhatsApp addressed it, for reactions and votes.
	sendersMu sync.Mutex
	senders   map[string]types.JID
	// Conversations whose picture was looked up in this process.
	picturesMu sync.Mutex
	pictures   map[types.JID]bool
}

func init() {
	store.DeviceProps.Os = proto.String("Messenfeur")
	store.DeviceProps.PlatformType = waCompanionReg.DeviceProps_DESKTOP.Enum()
	store.DeviceProps.RequireFullSync = proto.Bool(false)
}

// New opens the store. It does not connect.
func New(config Config, emit Emitter, log zerolog.Logger) (*Client, error) {
	if len(config.Key) != 64 || config.Store == "" {
		return nil, fail(KindInvalid, "a store path and a 32-byte key are needed")
	}
	// The key goes in a PRAGMA on every connection, never in the file name the VFS sees.
	dsn := "file:" + config.Store + "?vfs=adiantum&_pragma=" + "hexkey('" + config.Key + "')" +
		"&_pragma=foreign_keys(1)&_pragma=journal_mode(WAL)&_pragma=temp_store(memory)&_pragma=busy_timeout(10000)"
	db, err := sql.Open("sqlite3", dsn)
	if err != nil {
		return nil, fail(KindService, "open the WhatsApp store: %v", err)
	}
	db.SetMaxOpenConns(1)
	container := sqlstore.NewWithDB(db, "sqlite3", waLog.Noop)
	ctx, cancel := context.WithCancel(context.Background())
	if err := container.Upgrade(ctx); err != nil {
		cancel()
		_ = db.Close()
		return nil, fail(KindService, "prepare the WhatsApp store: %v", err)
	}
	return &Client{
		emit:      emit,
		log:       log,
		db:        db,
		container: container,
		ctx:       ctx,
		cancel:    cancel,
		lidGroup:  map[types.JID]bool{},
		senders:   map[string]types.JID{},
		pictures:  map[types.JID]bool{},
	}, nil
}

// Close disconnects and closes the store.
func (c *Client) Close() {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.wa != nil {
		c.wa.Disconnect()
		c.wa = nil
	}
	c.cancel()
	_ = c.db.Close()
}

func (c *Client) device(ctx context.Context) (*store.Device, error) {
	device, err := c.container.GetFirstDevice(ctx)
	if err != nil {
		return nil, fail(KindService, "read the WhatsApp store: %v", err)
	}
	return device, nil
}

func (c *Client) newClient(device *store.Device) *whatsmeow.Client {
	client := whatsmeow.NewClient(device, &pairWatcher{onRefresh: c.refreshPairCode, log: c.log})
	client.EnableAutoReconnect = true
	client.AutomaticMessageRerequestFromPhone = true
	client.AddEventHandler(c.handle)
	return client
}

// client is the connected client, or an error saying why there is none.
func (c *Client) client() (*whatsmeow.Client, error) {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.wa == nil || c.wa.Store.ID == nil {
		return nil, fail(KindNetwork, "WhatsApp is not connected")
	}
	return c.wa, nil
}

// own is the account's phone number JID, without device.
func own(client *whatsmeow.Client) types.JID {
	if client.Store.ID == nil {
		return types.EmptyJID
	}
	return client.Store.ID.ToNonAD()
}

type linkParams struct {
	Phone string `json:"phone"`
}

type linkResult struct {
	Code string `json:"code,omitempty"`
}

// link starts linking this device: QR codes come as "pair" events; with a phone number,
// the result is the code to type in WhatsApp instead. "paired" or "pair_failed" ends it.
func (c *Client) link(params linkParams) (any, error) {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.wa != nil && c.wa.Store.ID == nil && c.wa.IsConnected() && params.Phone != "" {
		// Already showing QR codes: switch to a code for this number.
		return c.pairPhone(c.wa, params.Phone)
	}
	if c.wa != nil {
		c.wa.Disconnect()
	}
	device := c.container.NewDevice()
	client := c.newClient(device)
	c.wa = client
	qr, err := client.GetQRChannel(c.ctx)
	if err != nil {
		return nil, fail(KindService, "start linking: %v", err)
	}
	if err := client.Connect(); err != nil {
		return nil, fail(KindNetwork, "connect to WhatsApp: %v", err)
	}
	first := make(chan struct{})
	go func() {
		once := sync.Once{}
		for item := range qr {
			switch item.Event {
			case whatsmeow.QRChannelEventCode:
				once.Do(func() { close(first) })
				if params.Phone == "" {
					c.emit(map[string]any{"type": "pair", "qr": item.Code, "timeout_ms": item.Timeout.Milliseconds()})
				}
			case "success":
				// The "paired" event comes from PairSuccess, with the account.
			case whatsmeow.QRChannelEventError:
				once.Do(func() { close(first) })
				c.emit(map[string]any{"type": "pair_failed", "message": fmt.Sprint(item.Error)})
			default:
				once.Do(func() { close(first) })
				c.emit(map[string]any{"type": "pair_failed", "message": item.Event})
			}
		}
	}()
	if params.Phone == "" {
		return linkResult{}, nil
	}
	select {
	case <-first:
	case <-time.After(30 * time.Second):
		return nil, fail(KindNetwork, "WhatsApp did not answer")
	}
	return c.pairPhone(client, params.Phone)
}

func (c *Client) pairPhone(client *whatsmeow.Client, phone string) (any, error) {
	digits := strings.Map(func(r rune) rune {
		if r >= '0' && r <= '9' {
			return r
		}
		return -1
	}, phone)
	if len(digits) < 7 {
		return nil, fail(KindInvalid, "enter the phone number with its country code")
	}
	code, err := client.PairPhone(c.ctx, digits, true, whatsmeow.PairClientChrome, "Chrome (Linux)")
	if err != nil {
		return nil, fail(KindService, "%v", err)
	}
	c.pairingPhone = digits
	return linkResult{Code: code}, nil
}

// refreshPairCode answers WhatsApp asking for a new code on the same connection: it does so when
// the code typed on the phone did not match, and whatsmeow does not handle that request itself.
func (c *Client) refreshPairCode() {
	c.lock.Lock()
	client, phone := c.wa, c.pairingPhone
	c.lock.Unlock()
	if client == nil || client.Store.ID != nil || phone == "" {
		return
	}
	code, err := client.PairPhone(c.ctx, phone, true, whatsmeow.PairClientChrome, "Chrome (Linux)")
	if err != nil {
		c.emit(map[string]any{"type": "pair_failed", "message": fmt.Sprint(err)})
		return
	}
	c.emit(map[string]any{"type": "pair_code", "code": code})
}

// pairWatcher is whatsmeow's logger. It logs nothing (nodes carry numbers and keys) and only
// watches received nodes for WhatsApp's request for a new pairing code.
type pairWatcher struct {
	module    string
	onRefresh func()
	log       zerolog.Logger
}

// Warnings and errors go to the app's log without numbers: JIDs and phone numbers are masked.
func (w *pairWatcher) Errorf(msg string, args ...any) {
	w.log.Error().Str("module", w.module).Msg(redactNumbers(fmt.Sprintf(msg, args...)))
}

func (w *pairWatcher) Warnf(msg string, args ...any) {
	w.log.Warn().Str("module", w.module).Msg(redactNumbers(fmt.Sprintf(msg, args...)))
}

func (w *pairWatcher) Infof(string, ...any) {}

func (w *pairWatcher) Debugf(_ string, args ...any) {
	if w.module != "Recv" || len(args) != 1 {
		return
	}
	node, ok := args[0].(*waBinary.Node)
	if !ok || node == nil || node.Tag != "notification" || node.AttrGetter().OptionalString("type") != "link_code_companion_reg" {
		return
	}
	if child, found := node.GetOptionalChildByTag("link_code_companion_reg"); found {
		// The stage only: the rest carries keys and the phone number.
		w.log.Info().Str("stage", child.AttrGetter().OptionalString("stage")).Msg("WhatsApp pairing code")
	}
	if isPairCodeRefresh(node) {
		go w.onRefresh()
	}
}

func (w *pairWatcher) Sub(module string) waLog.Logger {
	return &pairWatcher{module: module, onRefresh: w.onRefresh, log: w.log}
}

var longNumbers = regexp.MustCompile(`\d{6,}`)

// redactNumbers masks runs of six digits or more: phone numbers, user ids, message ids.
func redactNumbers(text string) string {
	return longNumbers.ReplaceAllString(text, "#")
}

// isPairCodeRefresh says a node is WhatsApp's <link_code_companion_reg stage="refresh_code">.
func isPairCodeRefresh(node *waBinary.Node) bool {
	if node == nil || node.Tag != "notification" || node.AttrGetter().OptionalString("type") != "link_code_companion_reg" {
		return false
	}
	child, ok := node.GetOptionalChildByTag("link_code_companion_reg")
	return ok && child.AttrGetter().OptionalString("stage") == "refresh_code"
}

func (c *Client) cancelLink() {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.wa != nil && c.wa.Store.ID == nil {
		c.wa.Disconnect()
		c.wa = nil
	}
}

type account struct {
	ID    string `json:"id"`
	Phone string `json:"phone"`
	Name  string `json:"name"`
}

// connect connects a linked device. It fails with session_ended when the store holds none.
func (c *Client) connect() (any, error) {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.wa != nil && c.wa.Store.ID != nil {
		if !c.wa.IsConnected() {
			if err := c.wa.Connect(); err != nil {
				return nil, fail(KindNetwork, "connect to WhatsApp: %v", err)
			}
		}
		return c.account(c.wa), nil
	}
	device, err := c.device(c.ctx)
	if err != nil {
		return nil, err
	}
	if device.ID == nil {
		return nil, fail(KindSessionEnded, "this device is no longer linked")
	}
	client := c.newClient(device)
	c.wa = client
	if err := client.Connect(); err != nil {
		return nil, fail(KindNetwork, "connect to WhatsApp: %v", err)
	}
	return c.account(client), nil
}

func (c *Client) account(client *whatsmeow.Client) account {
	me := own(client)
	return account{ID: me.String(), Phone: "+" + me.User, Name: client.Store.PushName}
}

func (c *Client) disconnect() {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.wa != nil {
		c.wa.Disconnect()
	}
}

func (c *Client) logout() error {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.wa == nil {
		device, err := c.device(c.ctx)
		if err != nil || device.ID == nil {
			return err
		}
		c.wa = c.newClient(device)
	}
	if c.wa.IsConnected() && c.wa.Store.ID != nil {
		if err := c.wa.Logout(c.ctx); err == nil {
			return nil
		}
	}
	c.wa.Disconnect()
	if c.wa.Store.ID != nil {
		return c.wa.Store.Delete(c.ctx)
	}
	return nil
}

// Call runs a method with JSON params.
func (c *Client) Call(method string, params []byte) (any, error) {
	return c.CallData(method, params, nil)
}

// CallData runs a method that may carry bytes.
func (c *Client) CallData(method string, params []byte, data []byte) (any, error) {
	decode := func(target any) error {
		if len(params) == 0 {
			return nil
		}
		if err := json.Unmarshal(params, target); err != nil {
			return fail(KindInvalid, "bad parameters for %s: %v", method, err)
		}
		return nil
	}
	switch method {
	case "link":
		var p linkParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.link(p)
	case "link.cancel":
		c.cancelLink()
		return true, nil
	case "connect":
		return c.connect()
	case "disconnect":
		c.disconnect()
		return true, nil
	case "logout":
		return true, c.logout()
	case "send":
		var p sendParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.send(p, data)
	case "react":
		var p reactParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.react(p)
	case "edit":
		var p editParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.edit(p)
	case "revoke":
		var p revokeParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.revoke(p)
	case "read":
		var p readParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.read(p)
	case "typing":
		var p typingParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.typing(p)
	case "media":
		var p MediaRef
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.download(p)
	case "picture":
		var p chatParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.picture(p)
	case "group.info":
		var p chatParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.groupInfo(p)
	case "group.edit":
		var p groupEditParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.groupEdit(p, data)
	case "group.create":
		var p groupCreateParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.groupCreate(p)
	case "contacts":
		var p searchParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.contacts(p)
	case "resolve":
		var p resolveParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.resolve(p)
	case "chat.mute":
		var p flagParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.mute(p)
	case "chat.pin":
		var p flagParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.pin(p)
	case "disappearing":
		var p timerParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.disappearing(p)
	case "block":
		var p blockParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.block(p)
	case "poll.vote":
		var p voteParams
		if err := decode(&p); err != nil {
			return nil, err
		}
		return c.vote(p)
	}
	return nil, fail(KindInvalid, "unknown method %s", method)
}

// handle receives whatsmeow's events. It never takes c.lock.
func (c *Client) handle(raw any) {
	defer func() {
		if r := recover(); r != nil {
			c.log.Error().Interface("panic", r).Msg("WhatsApp event handler")
		}
	}()
	switch event := raw.(type) {
	case *events.PairSuccess:
		name := event.BusinessName
		c.emit(map[string]any{"type": "paired", "account": account{ID: event.ID.ToNonAD().String(), Phone: "+" + event.ID.User, Name: name}})
	case *events.PairError:
		c.emit(map[string]any{"type": "pair_failed", "message": fmt.Sprint(event.Error)})
	case *events.Connected:
		c.emit(map[string]any{"type": "state", "state": "connected"})
		go c.afterConnect()
	case *events.Disconnected:
		c.emit(map[string]any{"type": "state", "state": "disconnected"})
	case *events.LoggedOut:
		c.emit(map[string]any{"type": "state", "state": "logged_out", "detail": event.Reason.String()})
	case *events.StreamReplaced:
		c.emit(map[string]any{"type": "state", "state": "replaced"})
	case *events.TemporaryBan:
		c.emit(map[string]any{"type": "state", "state": "banned", "detail": event.String()})
	case *events.ClientOutdated:
		c.emit(map[string]any{"type": "state", "state": "outdated"})
	case *events.ConnectFailure:
		if event.Reason.IsLoggedOut() {
			c.emit(map[string]any{"type": "state", "state": "logged_out", "detail": event.Reason.String()})
		}
	case *events.Message:
		c.onMessage(event, false)
	case *events.HistorySync:
		c.onHistory(event)
	case *events.Receipt:
		c.onReceipt(event)
	case *events.ChatPresence:
		c.onPresence(event)
	case *events.GroupInfo:
		c.onGroupInfo(event)
	case *events.JoinedGroup:
		c.emitGroup(&event.GroupInfo)
	case *events.Contact, *events.PushName, *events.BusinessName:
		c.onName(raw)
	case *events.Mute:
		c.emit(map[string]any{"type": "flags", "chat": c.chatID(event.JID).String(), "muted": event.Action.GetMuted()})
	case *events.Pin:
		c.emit(map[string]any{"type": "flags", "chat": c.chatID(event.JID).String(), "pinned": event.Action.GetPinned()})
	case *events.Archive:
		c.emit(map[string]any{"type": "flags", "chat": c.chatID(event.JID).String(), "archived": event.Action.GetArchived()})
	case *events.MarkChatAsRead:
		if event.Action.GetRead() {
			c.emit(map[string]any{"type": "flags", "chat": c.chatID(event.JID).String(), "read": true})
		}
	case *events.DeleteChat:
		c.emit(map[string]any{"type": "delete_chat", "chat": c.chatID(event.JID).String()})
	case *events.DeleteForMe:
		c.emit(map[string]any{"type": "delete", "chat": c.chatID(event.ChatJID).String(), "id": event.MessageID})
	case *events.Picture:
		c.picturesMu.Lock()
		delete(c.pictures, c.chatID(event.JID))
		c.picturesMu.Unlock()
		c.emit(map[string]any{"type": "picture", "chat": c.chatID(event.JID).String(), "removed": event.Remove})
	case *events.IdentityChange:
		if !event.Implicit {
			c.emit(map[string]any{"type": "identity", "chat": c.chatID(event.JID).String(), "timestamp_ms": event.Timestamp.UnixMilli()})
		}
	}
}

// afterConnect learns the groups once per connection, as WhatsApp's own clients do.
func (c *Client) afterConnect() {
	client, err := c.client()
	if err != nil {
		return
	}
	ctx, cancel := context.WithTimeout(c.ctx, time.Minute)
	defer cancel()
	groups, err := client.GetJoinedGroups(ctx)
	if err != nil {
		c.log.Warn().Err(err).Msg("WhatsApp groups")
		return
	}
	for _, group := range groups {
		c.emitGroup(group)
	}
	_ = client.SendPresence(ctx, types.PresenceAvailable)
}
