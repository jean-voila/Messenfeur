package whatsapp

import (
	"context"
	"encoding/hex"
	"fmt"
	"strings"
	"sync"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/proto/waWeb"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/reflect/protoreflect"
)

// Person is someone as the core shows them.
type Person struct {
	ID     string `json:"id"`
	Name   string `json:"name,omitempty"`
	Handle string `json:"handle,omitempty"`
	Admin  bool   `json:"admin,omitempty"`
	Owner  bool   `json:"owner,omitempty"`
	Me     bool   `json:"me,omitempty"`
}

// Chat is a conversation as the core stores it.
type Chat struct {
	ID           string   `json:"id"`
	Group        bool     `json:"group"`
	Title        string   `json:"title,omitempty"`
	Description  string   `json:"description,omitempty"`
	Participants []Person `json:"participants,omitempty"`
	Unread       *uint32  `json:"unread,omitempty"`
	Archived     *bool    `json:"archived,omitempty"`
	Pinned       *bool    `json:"pinned,omitempty"`
	Muted        *bool    `json:"muted,omitempty"`
	Timer        *uint32  `json:"timer_s,omitempty"`
	LastMs       int64    `json:"last_ms,omitempty"`
}

// MediaRef is what downloading an attachment takes. It is secret: it holds the media key.
type MediaRef struct {
	DirectPath string `json:"p"`
	MediaKey   []byte `json:"k"`
	EncSHA256  []byte `json:"e"`
	SHA256     []byte `json:"s"`
	Length     uint64 `json:"l"`
	Type       string `json:"t"`
}

// Attachment is a file of a message.
type Attachment struct {
	Kind       string    `json:"kind"`
	Mime       string    `json:"mime"`
	FileName   string    `json:"file_name,omitempty"`
	Size       uint64    `json:"size,omitempty"`
	Width      uint32    `json:"width,omitempty"`
	Height     uint32    `json:"height,omitempty"`
	DurationMs uint64    `json:"duration_ms,omitempty"`
	Ref        *MediaRef `json:"ref,omitempty"`
	Waveform   []byte    `json:"waveform,omitempty"`
	// A small JPEG WhatsApp sends with photos, videos and links.
	Thumbnail []byte `json:"thumbnail,omitempty"`
}

// Event is something that happened in a conversation.
type Event struct {
	Kind   string   `json:"kind"`
	People []string `json:"people,omitempty"`
	Value  string   `json:"value,omitempty"`
}

// Poll is a question with options.
type Poll struct {
	Question string   `json:"question"`
	Options  []string `json:"options"`
	Multiple bool     `json:"multiple"`
}

// Message is a message, reaction, edit or deletion, as the core applies it.
type Message struct {
	ID          string       `json:"id"`
	Chat        string       `json:"chat"`
	Sender      string       `json:"sender,omitempty"`
	SenderName  string       `json:"sender_name,omitempty"`
	FromMe      bool         `json:"from_me"`
	TimestampMs int64        `json:"timestamp_ms"`
	Kind        string       `json:"kind"`
	Text        string       `json:"text,omitempty"`
	Attachments []Attachment `json:"attachments,omitempty"`
	ReplyTo     string       `json:"reply_to,omitempty"`
	Target      string       `json:"target,omitempty"`
	Emoji       string       `json:"emoji,omitempty"`
	ViewOnce    bool         `json:"view_once,omitempty"`
	Poll        *Poll        `json:"poll,omitempty"`
	Votes       []string     `json:"votes,omitempty"`
	Event       *Event       `json:"event,omitempty"`
	Video       bool         `json:"video,omitempty"`
	Timer       uint32       `json:"timer_s,omitempty"`
	// For the account's own messages from history: "delivered" or "read".
	State string `json:"state,omitempty"`
}

// chatID is the conversation a JID stands for: the phone number of a person when it is
// known (WhatsApp also names people by a "LID"), the group itself, without device.
func (c *Client) chatID(jid types.JID) types.JID {
	jid = jid.ToNonAD()
	if jid.Server == types.HiddenUserServer {
		if client, err := c.client(); err == nil {
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			if pn, err := client.Store.LIDs.GetPNForLID(ctx, jid); err == nil && !pn.IsEmpty() {
				return pn.ToNonAD()
			}
		}
	}
	return jid
}

// person names someone from the contact store.
func (c *Client) person(jid types.JID) Person {
	id := c.chatID(jid)
	result := Person{ID: id.String()}
	if id.Server == types.DefaultUserServer {
		result.Handle = "+" + id.User
	}
	client, err := c.client()
	if err != nil {
		return result
	}
	result.Me = id == own(client)
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	info, err := client.Store.Contacts.GetContact(ctx, id)
	if err != nil || !info.Found {
		if jid.Server == types.HiddenUserServer {
			info, _ = client.Store.Contacts.GetContact(ctx, jid.ToNonAD())
		}
	}
	for _, name := range []string{info.FullName, info.FirstName, info.BusinessName, info.PushName} {
		if strings.TrimSpace(name) != "" {
			result.Name = name
			break
		}
	}
	if result.Handle == "" && info.RedactedPhone != "" {
		result.Handle = info.RedactedPhone
	}
	return result
}

func (c *Client) directChat(jid types.JID) Chat {
	id := c.chatID(jid)
	return Chat{ID: id.String(), Participants: []Person{c.person(id)}}
}

func (c *Client) rememberSender(id string, sender types.JID) {
	c.sendersMu.Lock()
	defer c.sendersMu.Unlock()
	if len(c.senders) > 20000 {
		c.senders = map[string]types.JID{}
	}
	c.senders[id] = sender.ToNonAD()
}

// rawSender is how WhatsApp addresses the sender of a message, for keys that point at it.
func (c *Client) rawSender(chat types.JID, id string, sender types.JID) types.JID {
	c.sendersMu.Lock()
	known, ok := c.senders[id]
	c.sendersMu.Unlock()
	if ok {
		return known
	}
	c.groupsMu.Lock()
	lid := c.lidGroup[chat]
	c.groupsMu.Unlock()
	if lid && sender.Server == types.DefaultUserServer {
		if client, err := c.client(); err == nil {
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			if found, err := client.Store.LIDs.GetLIDForPN(ctx, sender); err == nil && !found.IsEmpty() {
				return found
			}
		}
	}
	return sender
}

func (c *Client) onMessage(event *events.Message, history bool) {
	message := c.normalize(event)
	if message == nil {
		return
	}
	chat := c.chatFor(event.Info.Chat, event.Info.IsGroup)
	// One id for the conversation and its message: a LID may map to a number between two lookups.
	message.Chat = chat.ID
	c.emit(map[string]any{"type": "message", "message": message, "chat": chat, "history": history})
}

func (c *Client) chatFor(jid types.JID, group bool) Chat {
	if group {
		return Chat{ID: c.chatID(jid).String(), Group: true}
	}
	return c.directChat(jid)
}

func mediaRef(kind whatsmeow.MediaType, path string, key, enc, sha []byte, length uint64) *MediaRef {
	if path == "" || len(key) == 0 {
		return nil
	}
	return &MediaRef{DirectPath: path, MediaKey: key, EncSHA256: enc, SHA256: sha, Length: length, Type: string(kind)}
}

func contextOf(message *waE2E.Message) *waE2E.ContextInfo {
	switch {
	case message.GetExtendedTextMessage() != nil:
		return message.GetExtendedTextMessage().GetContextInfo()
	case message.GetImageMessage() != nil:
		return message.GetImageMessage().GetContextInfo()
	case message.GetVideoMessage() != nil:
		return message.GetVideoMessage().GetContextInfo()
	case message.GetAudioMessage() != nil:
		return message.GetAudioMessage().GetContextInfo()
	case message.GetDocumentMessage() != nil:
		return message.GetDocumentMessage().GetContextInfo()
	case message.GetStickerMessage() != nil:
		return message.GetStickerMessage().GetContextInfo()
	}
	return nil
}

// normalize turns a message into what the core stores. nil for what is not shown:
// protocol messages, key distribution, status updates (WhatsApp's stories).
func (c *Client) normalize(event *events.Message) *Message {
	info := event.Info
	if info.Chat.Server == types.BroadcastServer || info.Chat.Server == types.NewsletterServer {
		// Status updates are stories; broadcast lists and channels are left out.
		return nil
	}
	c.rememberSender(info.ID, info.Sender)
	if info.IsGroup && info.AddressingMode == types.AddressingModeLID {
		c.groupsMu.Lock()
		c.lidGroup[info.Chat.ToNonAD()] = true
		c.groupsMu.Unlock()
	}
	sender := c.person(info.Sender)
	if info.PushName != "" && sender.Name == "" {
		sender.Name = info.PushName
	}
	message := &Message{
		ID:          info.ID,
		Chat:        c.chatID(info.Chat).String(),
		Sender:      sender.ID,
		SenderName:  sender.Name,
		FromMe:      info.IsFromMe,
		TimestampMs: info.Timestamp.UnixMilli(),
		ViewOnce:    event.IsViewOnce,
	}
	if event.SourceWebMsg != nil && event.Message == nil {
		return c.stub(message, event.SourceWebMsg)
	}
	m := event.Message
	if m == nil {
		return nil
	}
	if ctx := contextOf(m); ctx != nil {
		message.ReplyTo = ctx.GetStanzaID()
		message.Timer = ctx.GetExpiration()
	}
	switch {
	case m.GetConversation() != "":
		message.Kind, message.Text = "text", m.GetConversation()
	case m.GetExtendedTextMessage() != nil:
		text := m.GetExtendedTextMessage()
		message.Kind, message.Text = "text", text.GetText()
	case m.GetImageMessage() != nil:
		image := m.GetImageMessage()
		message.Kind, message.Text = "media", image.GetCaption()
		message.Attachments = []Attachment{{
			Kind: "photo", Mime: orDefault(image.GetMimetype(), "image/jpeg"), Size: image.GetFileLength(),
			Width: image.GetWidth(), Height: image.GetHeight(), Thumbnail: image.GetJPEGThumbnail(),
			Ref: mediaRef(whatsmeow.MediaImage, image.GetDirectPath(), image.GetMediaKey(), image.GetFileEncSHA256(), image.GetFileSHA256(), image.GetFileLength()),
		}}
		message.ViewOnce = message.ViewOnce || image.GetViewOnce()
	case m.GetVideoMessage() != nil:
		video := m.GetVideoMessage()
		kind := "video"
		if video.GetGifPlayback() {
			kind = "gif"
		}
		message.Kind, message.Text = "media", video.GetCaption()
		message.Attachments = []Attachment{{
			Kind: kind, Mime: orDefault(video.GetMimetype(), "video/mp4"), Size: video.GetFileLength(),
			Width: video.GetWidth(), Height: video.GetHeight(), DurationMs: uint64(video.GetSeconds()) * 1000, Thumbnail: video.GetJPEGThumbnail(),
			Ref: mediaRef(whatsmeow.MediaVideo, video.GetDirectPath(), video.GetMediaKey(), video.GetFileEncSHA256(), video.GetFileSHA256(), video.GetFileLength()),
		}}
		message.ViewOnce = message.ViewOnce || video.GetViewOnce()
	case m.GetPtvMessage() != nil:
		video := m.GetPtvMessage()
		message.Kind = "media"
		message.Attachments = []Attachment{{
			Kind: "video", Mime: orDefault(video.GetMimetype(), "video/mp4"), Size: video.GetFileLength(),
			Width: video.GetWidth(), Height: video.GetHeight(), DurationMs: uint64(video.GetSeconds()) * 1000,
			Ref: mediaRef(whatsmeow.MediaVideo, video.GetDirectPath(), video.GetMediaKey(), video.GetFileEncSHA256(), video.GetFileSHA256(), video.GetFileLength()),
		}}
	case m.GetAudioMessage() != nil:
		audio := m.GetAudioMessage()
		kind := "audio"
		if audio.GetPTT() {
			kind = "voice"
		}
		message.Kind = "media"
		message.Attachments = []Attachment{{
			Kind: kind, Mime: orDefault(audio.GetMimetype(), "audio/ogg; codecs=opus"), Size: audio.GetFileLength(),
			DurationMs: uint64(audio.GetSeconds()) * 1000, Waveform: audio.GetWaveform(),
			Ref: mediaRef(whatsmeow.MediaAudio, audio.GetDirectPath(), audio.GetMediaKey(), audio.GetFileEncSHA256(), audio.GetFileSHA256(), audio.GetFileLength()),
		}}
		message.ViewOnce = message.ViewOnce || audio.GetViewOnce()
	case m.GetDocumentMessage() != nil:
		document := m.GetDocumentMessage()
		name := document.GetFileName()
		if name == "" {
			name = document.GetTitle()
		}
		message.Kind, message.Text = "media", document.GetCaption()
		message.Attachments = []Attachment{{
			Kind: "file", Mime: orDefault(document.GetMimetype(), "application/octet-stream"), FileName: name, Size: document.GetFileLength(),
			Ref: mediaRef(whatsmeow.MediaDocument, document.GetDirectPath(), document.GetMediaKey(), document.GetFileEncSHA256(), document.GetFileSHA256(), document.GetFileLength()),
		}}
	case m.GetStickerMessage() != nil:
		sticker := m.GetStickerMessage()
		mime := orDefault(sticker.GetMimetype(), "image/webp")
		if event.IsLottieSticker {
			mime = "application/x-whatsapp-lottie"
		}
		message.Kind = "media"
		message.Attachments = []Attachment{{
			Kind: "sticker", Mime: mime, Size: sticker.GetFileLength(), Width: sticker.GetWidth(), Height: sticker.GetHeight(),
			Thumbnail: sticker.GetPngThumbnail(),
			Ref:       mediaRef(whatsmeow.MediaImage, sticker.GetDirectPath(), sticker.GetMediaKey(), sticker.GetFileEncSHA256(), sticker.GetFileSHA256(), sticker.GetFileLength()),
		}}
	case m.GetReactionMessage() != nil:
		reaction := m.GetReactionMessage()
		message.Kind, message.Target, message.Emoji = "reaction", reaction.GetKey().GetID(), reaction.GetText()
	case m.GetEncReactionMessage() != nil:
		return nil
	case m.GetProtocolMessage() != nil:
		protocol := m.GetProtocolMessage()
		switch protocol.GetType() {
		case waE2E.ProtocolMessage_REVOKE:
			message.Kind, message.Target = "revoke", protocol.GetKey().GetID()
		case waE2E.ProtocolMessage_MESSAGE_EDIT:
			edited := protocol.GetEditedMessage()
			text := edited.GetConversation()
			if text == "" {
				text = edited.GetExtendedTextMessage().GetText()
			}
			if text == "" {
				text = edited.GetImageMessage().GetCaption() + edited.GetVideoMessage().GetCaption()
			}
			message.Kind, message.Target, message.Text = "edit", protocol.GetKey().GetID(), text
		case waE2E.ProtocolMessage_EPHEMERAL_SETTING:
			message.Kind = "event"
			message.Event = &Event{Kind: "timer_changed", Value: fmt.Sprint(protocol.GetEphemeralExpiration())}
			message.Timer = protocol.GetEphemeralExpiration()
		default:
			return nil
		}
	case pollOf(m) != nil:
		poll := pollOf(m)
		options := make([]string, 0, len(poll.GetOptions()))
		for _, option := range poll.GetOptions() {
			options = append(options, option.GetOptionName())
		}
		message.Kind = "poll"
		message.Poll = &Poll{Question: poll.GetName(), Options: options, Multiple: poll.GetSelectableOptionsCount() != 1}
	case m.GetPollUpdateMessage() != nil:
		client, err := c.client()
		if err != nil {
			return nil
		}
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		vote, err := client.DecryptPollVote(ctx, event)
		if err != nil {
			return nil
		}
		message.Kind, message.Target = "vote", m.GetPollUpdateMessage().GetPollCreationMessageKey().GetID()
		for _, hash := range vote.GetSelectedOptions() {
			message.Votes = append(message.Votes, hex.EncodeToString(hash))
		}
	case m.GetContactMessage() != nil:
		contact := m.GetContactMessage()
		message.Kind, message.Text = "text", strings.TrimSpace(contact.GetDisplayName()+"\n"+vcardPhone(contact.GetVcard()))
	case m.GetContactsArrayMessage() != nil:
		var lines []string
		for _, contact := range m.GetContactsArrayMessage().GetContacts() {
			lines = append(lines, strings.TrimSpace(contact.GetDisplayName()+" "+vcardPhone(contact.GetVcard())))
		}
		message.Kind, message.Text = "text", strings.Join(lines, "\n")
	case m.GetLocationMessage() != nil:
		location := m.GetLocationMessage()
		link := fmt.Sprintf("https://maps.google.com/?q=%f,%f", location.GetDegreesLatitude(), location.GetDegreesLongitude())
		message.Kind, message.Text = "text", strings.TrimSpace(location.GetName()+"\n"+link)
	case m.GetLiveLocationMessage() != nil:
		location := m.GetLiveLocationMessage()
		message.Kind, message.Text = "text", fmt.Sprintf("https://maps.google.com/?q=%f,%f", location.GetDegreesLatitude(), location.GetDegreesLongitude())
	case m.GetGroupInviteMessage() != nil:
		invite := m.GetGroupInviteMessage()
		message.Kind, message.Text = "text", strings.TrimSpace(invite.GetGroupName()+"\n"+invite.GetCaption())
	case m.GetEventMessage() != nil:
		meeting := m.GetEventMessage()
		message.Kind, message.Text = "text", strings.TrimSpace(meeting.GetName()+"\n"+meeting.GetDescription())
	case m.GetPinInChatMessage() != nil:
		message.Kind = "event"
		message.Event = &Event{Kind: "message_pinned"}
	case m.GetKeepInChatMessage() != nil, m.GetSenderKeyDistributionMessage() != nil && onlyKeys(m),
		m.GetMessageContextInfo() != nil && onlyKeys(m), m.GetCall() != nil, m.GetPollUpdateMessage() != nil:
		return nil
	case m.GetAlbumMessage() != nil:
		// An album announces its photos and videos, which arrive as messages of their own.
		return nil
	case m.GetBotInvokeMessage().GetMessage() != nil:
		return c.normalize(&events.Message{Info: event.Info, Message: m.GetBotInvokeMessage().GetMessage(), IsViewOnce: event.IsViewOnce})
	default:
		// What businesses send (verification codes, notifications, buttons, lists, products) is
		// read as its text; the buttons themselves only work in WhatsApp.
		if text := businessText(m); text != "" {
			message.Kind, message.Text = "text", text
			break
		}
		if onlyKeys(m) {
			return nil
		}
		c.logUnsupported(m)
		message.Kind = "unsupported"
	}
	if message.Kind == "text" && strings.TrimSpace(message.Text) == "" {
		return nil
	}
	return message
}

func pollOf(m *waE2E.Message) *waE2E.PollCreationMessage {
	for _, poll := range []*waE2E.PollCreationMessage{m.GetPollCreationMessage(), m.GetPollCreationMessageV2(), m.GetPollCreationMessageV3()} {
		if poll != nil {
			return poll
		}
	}
	return nil
}

// onlyKeys says a message carries only encryption keys or context, nothing to show.
func onlyKeys(m *waE2E.Message) bool {
	clone := proto.Clone(m).(*waE2E.Message)
	clone.SenderKeyDistributionMessage = nil
	clone.MessageContextInfo = nil
	return proto.Size(clone) == 0
}

func vcardPhone(vcard string) string {
	for _, line := range strings.Split(vcard, "\n") {
		if strings.HasPrefix(strings.ToUpper(line), "TEL") {
			if index := strings.LastIndex(line, ":"); index >= 0 {
				return strings.TrimSpace(line[index+1:])
			}
		}
	}
	return ""
}

func orDefault(value, fallback string) string {
	if value == "" {
		return fallback
	}
	return value
}

// stub reads the service messages history sync carries: group changes, missed calls.
func (c *Client) stub(message *Message, web *waWeb.WebMessageInfo) *Message {
	params := web.GetMessageStubParameters()
	people := func() []string {
		var ids []string
		for _, param := range params {
			if jid, err := types.ParseJID(param); err == nil && jid.User != "" {
				ids = append(ids, c.chatID(jid).String())
			}
		}
		return ids
	}
	first := ""
	if len(params) > 0 {
		first = params[0]
	}
	event := func(kind string, people []string, value string) *Message {
		message.Kind = "event"
		message.Event = &Event{Kind: kind, People: people, Value: value}
		return message
	}
	switch web.GetMessageStubType() {
	case waWeb.WebMessageInfo_GROUP_CREATE:
		return event("group_created", nil, first)
	case waWeb.WebMessageInfo_GROUP_CHANGE_SUBJECT:
		return event("title_changed", nil, first)
	case waWeb.WebMessageInfo_GROUP_CHANGE_ICON:
		return event("photo_changed", nil, "")
	case waWeb.WebMessageInfo_GROUP_CHANGE_DESCRIPTION:
		return event("description_changed", nil, "")
	case waWeb.WebMessageInfo_GROUP_PARTICIPANT_ADD:
		added := people()
		if len(added) == 1 && added[0] == message.Sender {
			return event("member_joined", nil, "")
		}
		return event("members_added", added, "")
	case waWeb.WebMessageInfo_GROUP_PARTICIPANT_INVITE, waWeb.WebMessageInfo_GROUP_PARTICIPANT_ADD_REQUEST_JOIN,
		waWeb.WebMessageInfo_GROUP_PARTICIPANT_LINKED_GROUP_JOIN:
		return event("member_joined", nil, "")
	case waWeb.WebMessageInfo_GROUP_PARTICIPANT_REMOVE:
		return event("member_removed", people(), "")
	case waWeb.WebMessageInfo_GROUP_PARTICIPANT_LEAVE:
		return event("member_left", nil, "")
	case waWeb.WebMessageInfo_GROUP_PARTICIPANT_PROMOTE:
		return event("admins_added", people(), "")
	case waWeb.WebMessageInfo_GROUP_PARTICIPANT_DEMOTE:
		return event("admins_removed", people(), "")
	case waWeb.WebMessageInfo_GROUP_PARTICIPANT_CHANGE_NUMBER:
		return event("number_changed", nil, "")
	case waWeb.WebMessageInfo_E2E_IDENTITY_CHANGED:
		return event("safety_number_changed", nil, "")
	case waWeb.WebMessageInfo_CHANGE_EPHEMERAL_SETTING:
		return event("timer_changed", nil, first)
	case waWeb.WebMessageInfo_CALL_MISSED_VOICE, waWeb.WebMessageInfo_CALL_MISSED_GROUP_VOICE:
		message.Kind = "call"
		return message
	case waWeb.WebMessageInfo_CALL_MISSED_VIDEO, waWeb.WebMessageInfo_CALL_MISSED_GROUP_VIDEO:
		message.Kind, message.Video = "call", true
		return message
	}
	return nil
}

func (c *Client) onHistory(event *events.HistorySync) {
	client, err := c.client()
	if err != nil {
		return
	}
	for _, conversation := range event.Data.GetConversations() {
		jid, err := types.ParseJID(conversation.GetID())
		if err != nil || jid.Server == types.BroadcastServer || jid.Server == types.NewsletterServer {
			continue
		}
		group := jid.Server == types.GroupServer
		chat := c.chatFor(jid, group)
		if group {
			chat.Title = conversation.GetName()
			if chat.Title == "" {
				chat.Title = conversation.GetDisplayName()
			}
		} else if len(chat.Participants) == 1 && chat.Participants[0].Name == "" {
			chat.Participants[0].Name = conversation.GetName()
		}
		unread := conversation.GetUnreadCount()
		archived := conversation.GetArchived()
		pinned := conversation.GetPinned() > 0
		muted := conversation.GetMuteEndTime() > uint64(time.Now().Unix()) || conversation.GetMuteEndTime() == ^uint64(0)
		timer := conversation.GetEphemeralExpiration()
		chat.Unread, chat.Archived, chat.Pinned, chat.Muted, chat.Timer = &unread, &archived, &pinned, &muted, &timer
		chat.LastMs = int64(conversation.GetConversationTimestamp()) * 1000
		var messages []*Message
		for _, item := range conversation.GetMessages() {
			web := item.GetMessage()
			if web == nil {
				continue
			}
			parsed, err := client.ParseWebMessage(jid, web)
			if err != nil {
				continue
			}
			if parsed.Message == nil {
				parsed.SourceWebMsg = web
			}
			if message := c.normalize(parsed); message != nil {
				message.Chat = chat.ID
				if message.FromMe {
					switch {
					case web.GetStatus() >= waWeb.WebMessageInfo_READ:
						message.State = "read"
					case web.GetStatus() >= waWeb.WebMessageInfo_DELIVERY_ACK:
						message.State = "delivered"
					}
				}
				messages = append(messages, message)
			}
		}
		c.emit(map[string]any{"type": "history", "chat": chat, "messages": messages})
	}
}

func (c *Client) onReceipt(event *events.Receipt) {
	kind := ""
	switch event.Type {
	case types.ReceiptTypeDelivered:
		kind = "delivered"
	case types.ReceiptTypeRead, types.ReceiptTypePlayed:
		kind = "read"
	case types.ReceiptTypeReadSelf, types.ReceiptTypePlayedSelf:
		kind = "read_self"
	default:
		return
	}
	c.emit(map[string]any{"type": "receipt", "chat": c.chatID(event.Chat).String(), "ids": event.MessageIDs, "kind": kind,
		"from_me": event.IsFromMe, "timestamp_ms": event.Timestamp.UnixMilli()})
}

func (c *Client) onPresence(event *events.ChatPresence) {
	c.emit(map[string]any{"type": "typing", "chat": c.chatID(event.Chat).String(), "sender": c.chatID(event.Sender).String(),
		"typing": event.State == types.ChatPresenceComposing})
}

func (c *Client) onName(raw any) {
	var jid types.JID
	switch event := raw.(type) {
	case *events.Contact:
		jid = event.JID
	case *events.PushName:
		jid = event.JID
	case *events.BusinessName:
		jid = event.JID
	}
	if jid.IsEmpty() || jid.Server == types.GroupServer {
		return
	}
	c.emit(map[string]any{"type": "person", "person": c.person(jid)})
}

func (c *Client) groupPeople(info *types.GroupInfo) []Person {
	people := make([]Person, 0, len(info.Participants))
	for _, participant := range info.Participants {
		jid := participant.JID
		if !participant.PhoneNumber.IsEmpty() {
			jid = participant.PhoneNumber
		}
		person := c.person(jid)
		if person.Name == "" && participant.DisplayName != "" {
			person.Name = participant.DisplayName
		}
		person.Admin = participant.IsAdmin || participant.IsSuperAdmin
		person.Owner = participant.IsSuperAdmin
		people = append(people, person)
	}
	return people
}

func (c *Client) emitGroup(info *types.GroupInfo) {
	if info == nil {
		return
	}
	c.groupsMu.Lock()
	c.lidGroup[info.JID] = info.AddressingMode == types.AddressingModeLID
	c.groupsMu.Unlock()
	timer := info.DisappearingTimer
	chat := Chat{ID: info.JID.String(), Group: true, Title: info.Name, Description: info.Topic, Participants: c.groupPeople(info), Timer: &timer}
	c.emit(map[string]any{"type": "chat", "chat": chat})
}

// onGroupInfo turns a live group change into events in the conversation, then refreshes
// the group.
func (c *Client) onGroupInfo(event *events.GroupInfo) {
	chat := c.chatID(event.JID).String()
	sender := ""
	senderName := ""
	if event.Sender != nil {
		jid := *event.Sender
		if event.SenderPN != nil && !event.SenderPN.IsEmpty() {
			jid = *event.SenderPN
		}
		person := c.person(jid)
		sender, senderName = person.ID, person.Name
	}
	client, err := c.client()
	fromMe := err == nil && sender == own(client).String()
	ids := func(jids []types.JID) []string {
		out := make([]string, 0, len(jids))
		for _, jid := range jids {
			out = append(out, c.chatID(jid).String())
		}
		return out
	}
	stamp := event.Timestamp.UnixMilli()
	emit := func(suffix string, kind string, people []string, value string) {
		c.emit(map[string]any{"type": "message", "chat": Chat{ID: chat, Group: true}, "message": Message{
			ID: fmt.Sprintf("group-%d-%s", stamp, suffix), Chat: chat, Sender: sender, SenderName: senderName, FromMe: fromMe,
			TimestampMs: stamp, Kind: "event", Event: &Event{Kind: kind, People: people, Value: value},
		}})
	}
	if event.Name != nil {
		emit("name", "title_changed", nil, event.Name.Name)
	}
	if event.Topic != nil {
		emit("topic", "description_changed", nil, "")
	}
	if event.Ephemeral != nil {
		value := uint32(0)
		if event.Ephemeral.IsEphemeral {
			value = event.Ephemeral.DisappearingTimer
		}
		emit("timer", "timer_changed", nil, fmt.Sprint(value))
	}
	if len(event.Join) > 0 {
		joined := ids(event.Join)
		if len(joined) == 1 && joined[0] == sender || event.JoinReason == "invite" {
			emit("join", "member_joined", nil, "")
		} else {
			emit("join", "members_added", joined, "")
		}
	}
	if len(event.Leave) > 0 {
		left := ids(event.Leave)
		if len(left) == 1 && left[0] == sender {
			emit("leave", "member_left", nil, "")
		} else {
			emit("leave", "member_removed", left, "")
		}
	}
	if len(event.Promote) > 0 {
		emit("promote", "admins_added", ids(event.Promote), "")
	}
	if len(event.Demote) > 0 {
		emit("demote", "admins_removed", ids(event.Demote), "")
	}
	if event.Delete != nil {
		c.emit(map[string]any{"type": "delete_chat", "chat": chat})
		return
	}
	if err == nil {
		go func() {
			ctx, cancel := context.WithTimeout(c.ctx, 30*time.Second)
			defer cancel()
			if info, err := client.GetGroupInfo(ctx, event.JID); err == nil {
				c.emitGroup(info)
			}
		}()
	}
}

// businessText is the readable text of the messages businesses and bots send: templates,
// interactive messages with buttons, lists, products, orders, and the replies to them.
func businessText(m *waE2E.Message) string {
	join := func(parts ...string) string {
		kept := parts[:0]
		for _, part := range parts {
			if part = strings.TrimSpace(part); part != "" {
				kept = append(kept, part)
			}
		}
		return strings.Join(kept, "\n")
	}
	interactive := func(i *waE2E.InteractiveMessage) string {
		if i == nil {
			return ""
		}
		return join(i.GetHeader().GetTitle(), i.GetHeader().GetSubtitle(), i.GetBody().GetText(), i.GetFooter().GetText())
	}
	hydrated := func(t *waE2E.TemplateMessage_HydratedFourRowTemplate) string {
		if t == nil {
			return ""
		}
		return join(t.GetHydratedTitleText(), t.GetHydratedContentText(), t.GetHydratedFooterText())
	}
	structured := func(h *waE2E.HighlyStructuredMessage) string {
		if h == nil {
			return ""
		}
		if text := hydrated(h.GetHydratedHsm().GetHydratedTemplate()); text != "" {
			return text
		}
		return h.GetElementName()
	}
	switch {
	case m.GetButtonsMessage() != nil:
		return join(m.GetButtonsMessage().GetText(), m.GetButtonsMessage().GetContentText(), m.GetButtonsMessage().GetFooterText())
	case m.GetTemplateMessage() != nil:
		template := m.GetTemplateMessage()
		return cmpOr(
			hydrated(template.GetHydratedTemplate()),
			hydrated(template.GetHydratedFourRowTemplate()),
			interactive(template.GetInteractiveMessageTemplate()),
			structured(template.GetFourRowTemplate().GetContent()),
		)
	case m.GetInteractiveMessage() != nil:
		return interactive(m.GetInteractiveMessage())
	case m.GetHighlyStructuredMessage() != nil:
		return structured(m.GetHighlyStructuredMessage())
	case m.GetListMessage() != nil:
		return join(m.GetListMessage().GetTitle(), m.GetListMessage().GetDescription(), m.GetListMessage().GetFooterText())
	case m.GetButtonsResponseMessage() != nil:
		return m.GetButtonsResponseMessage().GetSelectedDisplayText()
	case m.GetTemplateButtonReplyMessage() != nil:
		return m.GetTemplateButtonReplyMessage().GetSelectedDisplayText()
	case m.GetListResponseMessage() != nil:
		return join(m.GetListResponseMessage().GetTitle(), m.GetListResponseMessage().GetDescription())
	case m.GetInteractiveResponseMessage() != nil:
		return m.GetInteractiveResponseMessage().GetBody().GetText()
	case m.GetProductMessage() != nil:
		product := m.GetProductMessage()
		return join(product.GetProduct().GetTitle(), product.GetProduct().GetDescription(), product.GetBody())
	case m.GetOrderMessage() != nil:
		return join(m.GetOrderMessage().GetOrderTitle(), m.GetOrderMessage().GetMessage())
	case m.GetScheduledCallCreationMessage() != nil:
		return m.GetScheduledCallCreationMessage().GetTitle()
	}
	return ""
}

func cmpOr(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}

// logUnsupported names, once per kind, the fields of a message Messenfeur cannot show yet:
// field names only, never their contents.
func (c *Client) logUnsupported(m *waE2E.Message) {
	var fields []string
	m.ProtoReflect().Range(func(field protoreflect.FieldDescriptor, _ protoreflect.Value) bool {
		fields = append(fields, string(field.Name()))
		return true
	})
	key := strings.Join(fields, ",")
	if _, seen := unsupportedKinds.LoadOrStore(key, true); !seen {
		c.log.Info().Strs("fields", fields).Msg("WhatsApp message not shown yet")
	}
}

var unsupportedKinds sync.Map
