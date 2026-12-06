package whatsapp

import (
	"context"
	"strings"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/appstate"
	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	"google.golang.org/protobuf/proto"
)

const callTimeout = 60 * time.Second

func (c *Client) call() (*whatsmeow.Client, context.Context, context.CancelFunc, error) {
	client, err := c.client()
	if err != nil {
		return nil, nil, nil, err
	}
	ctx, cancel := context.WithTimeout(c.ctx, callTimeout)
	return client, ctx, cancel, nil
}

func parse(jid string) (types.JID, error) {
	parsed, err := types.ParseJID(jid)
	if err != nil || parsed.User == "" {
		return types.EmptyJID, fail(KindInvalid, "not a WhatsApp address: %s", jid)
	}
	return parsed, nil
}

type replyRef struct {
	ID     string `json:"id"`
	Sender string `json:"sender"`
	FromMe bool   `json:"from_me"`
	Text   string `json:"text"`
}

type sendParams struct {
	Chat       string    `json:"chat"`
	ID         string    `json:"id"`
	Text       string    `json:"text"`
	Kind       string    `json:"kind"`
	Mime       string    `json:"mime"`
	FileName   string    `json:"file_name"`
	Width      uint32    `json:"width"`
	Height     uint32    `json:"height"`
	DurationMs uint64    `json:"duration_ms"`
	Waveform   []byte    `json:"waveform"`
	ViewOnce   bool      `json:"view_once"`
	Timer      uint32    `json:"timer_s"`
	ReplyTo    *replyRef `json:"reply_to"`
	Poll       *Poll     `json:"poll"`
}

type sendResult struct {
	TimestampMs int64 `json:"timestamp_ms"`
	// Where sent media was uploaded, so that it can be played or saved again from here.
	Ref *MediaRef `json:"ref,omitempty"`
}

func (c *Client) contextInfo(chat types.JID, params sendParams) *waE2E.ContextInfo {
	if params.ReplyTo == nil && params.Timer == 0 {
		return nil
	}
	info := &waE2E.ContextInfo{}
	if params.Timer > 0 {
		info.Expiration = proto.Uint32(params.Timer)
	}
	if reply := params.ReplyTo; reply != nil && reply.ID != "" {
		info.StanzaID = proto.String(reply.ID)
		sender := types.EmptyJID
		if client, err := c.client(); err == nil && reply.FromMe {
			sender = own(client)
		} else if parsed, err := types.ParseJID(reply.Sender); err == nil {
			sender = parsed
		}
		if !sender.IsEmpty() {
			info.Participant = proto.String(c.rawSender(chat, reply.ID, sender).String())
		}
		info.QuotedMessage = &waE2E.Message{Conversation: proto.String(reply.Text)}
	}
	return info
}

func (c *Client) send(params sendParams, data []byte) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	contextInfo := c.contextInfo(chat, params)
	var message *waE2E.Message
	var uploaded *MediaRef
	switch {
	case params.Poll != nil:
		selectable := 1
		if params.Poll.Multiple {
			selectable = 0
		}
		message = client.BuildPollCreation(params.Poll.Question, params.Poll.Options, selectable)
	case data == nil:
		if contextInfo == nil {
			message = &waE2E.Message{Conversation: proto.String(params.Text)}
		} else {
			message = &waE2E.Message{ExtendedTextMessage: &waE2E.ExtendedTextMessage{Text: proto.String(params.Text), ContextInfo: contextInfo}}
		}
	default:
		message, uploaded, err = c.mediaMessage(ctx, client, params, data, contextInfo)
		if err != nil {
			return nil, err
		}
	}
	response, err := client.SendMessage(ctx, chat, message, whatsmeow.SendRequestExtra{ID: types.MessageID(params.ID)})
	if err != nil {
		return nil, fail(KindNetwork, "%v", err)
	}
	c.rememberSender(params.ID, own(client))
	return sendResult{TimestampMs: response.Timestamp.UnixMilli(), Ref: uploaded}, nil
}

func (c *Client) mediaMessage(ctx context.Context, client *whatsmeow.Client, params sendParams, data []byte, info *waE2E.ContextInfo) (*waE2E.Message, *MediaRef, error) {
	kind := whatsmeow.MediaDocument
	switch params.Kind {
	case "photo", "sticker":
		kind = whatsmeow.MediaImage
	case "video", "gif":
		kind = whatsmeow.MediaVideo
	case "voice", "audio":
		kind = whatsmeow.MediaAudio
	}
	upload, err := client.Upload(ctx, data, kind)
	if err != nil {
		return nil, nil, fail(KindNetwork, "upload: %v", err)
	}
	ref := mediaRef(kind, upload.DirectPath, upload.MediaKey, upload.FileEncSHA256, upload.FileSHA256, upload.FileLength)
	seconds := uint32(params.DurationMs / 1000)
	caption := proto.String(params.Text)
	if params.Text == "" {
		caption = nil
	}
	switch params.Kind {
	case "photo":
		return &waE2E.Message{ImageMessage: &waE2E.ImageMessage{
			URL: proto.String(upload.URL), DirectPath: proto.String(upload.DirectPath), MediaKey: upload.MediaKey,
			FileEncSHA256: upload.FileEncSHA256, FileSHA256: upload.FileSHA256, FileLength: proto.Uint64(upload.FileLength),
			Mimetype: proto.String(orDefault(params.Mime, "image/jpeg")), Caption: caption, Width: proto.Uint32(params.Width),
			Height: proto.Uint32(params.Height), ViewOnce: proto.Bool(params.ViewOnce), ContextInfo: info,
		}}, ref, nil
	case "sticker":
		return &waE2E.Message{StickerMessage: &waE2E.StickerMessage{
			URL: proto.String(upload.URL), DirectPath: proto.String(upload.DirectPath), MediaKey: upload.MediaKey,
			FileEncSHA256: upload.FileEncSHA256, FileSHA256: upload.FileSHA256, FileLength: proto.Uint64(upload.FileLength),
			Mimetype: proto.String("image/webp"), Width: proto.Uint32(params.Width), Height: proto.Uint32(params.Height),
			IsAnimated: proto.Bool(strings.Contains(params.Mime, "animated")), ContextInfo: info,
		}}, ref, nil
	case "video", "gif":
		return &waE2E.Message{VideoMessage: &waE2E.VideoMessage{
			URL: proto.String(upload.URL), DirectPath: proto.String(upload.DirectPath), MediaKey: upload.MediaKey,
			FileEncSHA256: upload.FileEncSHA256, FileSHA256: upload.FileSHA256, FileLength: proto.Uint64(upload.FileLength),
			Mimetype: proto.String(orDefault(params.Mime, "video/mp4")), Caption: caption, Seconds: proto.Uint32(seconds),
			Width: proto.Uint32(params.Width), Height: proto.Uint32(params.Height), GifPlayback: proto.Bool(params.Kind == "gif"),
			ViewOnce: proto.Bool(params.ViewOnce), ContextInfo: info,
		}}, ref, nil
	case "voice", "audio":
		mime := orDefault(params.Mime, "audio/ogg; codecs=opus")
		if params.Kind == "voice" && strings.HasPrefix(mime, "audio/ogg") {
			mime = "audio/ogg; codecs=opus"
		}
		return &waE2E.Message{AudioMessage: &waE2E.AudioMessage{
			URL: proto.String(upload.URL), DirectPath: proto.String(upload.DirectPath), MediaKey: upload.MediaKey,
			FileEncSHA256: upload.FileEncSHA256, FileSHA256: upload.FileSHA256, FileLength: proto.Uint64(upload.FileLength),
			Mimetype: proto.String(mime), Seconds: proto.Uint32(seconds), PTT: proto.Bool(params.Kind == "voice"),
			Waveform: params.Waveform, ContextInfo: info,
		}}, ref, nil
	}
	return &waE2E.Message{DocumentMessage: &waE2E.DocumentMessage{
		URL: proto.String(upload.URL), DirectPath: proto.String(upload.DirectPath), MediaKey: upload.MediaKey,
		FileEncSHA256: upload.FileEncSHA256, FileSHA256: upload.FileSHA256, FileLength: proto.Uint64(upload.FileLength),
		Mimetype: proto.String(orDefault(params.Mime, "application/octet-stream")), FileName: proto.String(params.FileName),
		Title: proto.String(params.FileName), Caption: caption, ContextInfo: info,
	}}, ref, nil
}

type reactParams struct {
	Chat   string `json:"chat"`
	ID     string `json:"id"`
	Sender string `json:"sender"`
	FromMe bool   `json:"from_me"`
	Emoji  string `json:"emoji"`
}

func (c *Client) react(params reactParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	sender := own(client)
	if !params.FromMe {
		if sender, err = parse(params.Sender); err != nil {
			return nil, err
		}
	}
	message := client.BuildReaction(chat, c.rawSender(chat, params.ID, sender), types.MessageID(params.ID), params.Emoji)
	if _, err := client.SendMessage(ctx, chat, message); err != nil {
		return nil, fail(KindNetwork, "%v", err)
	}
	return true, nil
}

type editParams struct {
	Chat string `json:"chat"`
	ID   string `json:"id"`
	Text string `json:"text"`
}

func (c *Client) edit(params editParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	message := client.BuildEdit(chat, types.MessageID(params.ID), &waE2E.Message{Conversation: proto.String(params.Text)})
	if _, err := client.SendMessage(ctx, chat, message); err != nil {
		return nil, fail(KindNetwork, "%v", err)
	}
	return true, nil
}

type revokeParams struct {
	Chat   string `json:"chat"`
	ID     string `json:"id"`
	Sender string `json:"sender"`
}

// revoke deletes a message for everyone: the account's own, or, for a group admin, someone
// else's (sender).
func (c *Client) revoke(params revokeParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	sender := types.EmptyJID
	if params.Sender != "" {
		parsed, err := parse(params.Sender)
		if err != nil {
			return nil, err
		}
		sender = c.rawSender(chat, params.ID, parsed)
	}
	if _, err := client.SendMessage(ctx, chat, client.BuildRevoke(chat, sender, types.MessageID(params.ID))); err != nil {
		return nil, fail(KindNetwork, "%v", err)
	}
	return true, nil
}

type readItem struct {
	ID     string `json:"id"`
	Sender string `json:"sender"`
}

type readParams struct {
	Chat     string     `json:"chat"`
	Messages []readItem `json:"messages"`
}

// read sends read receipts, grouped by sender as WhatsApp expects in groups.
func (c *Client) read(params readParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	bySender := map[types.JID][]types.MessageID{}
	for _, item := range params.Messages {
		sender := chat
		if item.Sender != "" {
			if parsed, err := types.ParseJID(item.Sender); err == nil {
				sender = parsed
			}
		}
		raw := c.rawSender(chat, item.ID, sender)
		bySender[raw] = append(bySender[raw], types.MessageID(item.ID))
	}
	for sender, ids := range bySender {
		if chat.Server != types.GroupServer {
			sender = types.EmptyJID
		}
		if err := client.MarkRead(ctx, ids, time.Now(), chat, sender); err != nil {
			return nil, fail(KindNetwork, "%v", err)
		}
	}
	return true, nil
}

type typingParams struct {
	Chat   string `json:"chat"`
	Typing bool   `json:"typing"`
}

func (c *Client) typing(params typingParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	state := types.ChatPresencePaused
	if params.Typing {
		state = types.ChatPresenceComposing
	}
	return true, client.SendChatPresence(ctx, chat, state, types.ChatPresenceMediaText)
}

func (c *Client) download(ref MediaRef) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	data, err := client.DownloadMediaWithPath(ctx, ref.DirectPath, ref.EncSHA256, ref.SHA256, ref.MediaKey, whatsmeow.MediaType(ref.Type), "", false)
	if err != nil {
		return nil, fail(KindNetwork, "download: %v", err)
	}
	return data, nil
}

type chatParams struct {
	Chat string `json:"chat"`
}

// picture is the URL of a person's or group's picture, empty without one.
func (c *Client) picture(params chatParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	info, err := client.GetProfilePictureInfo(ctx, chat, &whatsmeow.GetProfilePictureParams{Preview: true})
	if err != nil || info == nil {
		return "", nil
	}
	return info.URL, nil
}

type groupDetails struct {
	Title       string   `json:"title"`
	Description string   `json:"description"`
	People      []Person `json:"people"`
	OwnAdmin    bool     `json:"own_admin"`
	OwnOwner    bool     `json:"own_owner"`
	// Only admins may change the title, description and picture.
	Locked bool `json:"locked"`
	// Only admins may add people.
	AdminsAdd bool `json:"admins_add"`
}

func (c *Client) groupInfo(params chatParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	info, err := client.GetGroupInfo(ctx, chat)
	if err != nil {
		return nil, fail(KindNetwork, "%v", err)
	}
	c.emitGroup(info)
	details := groupDetails{
		Title: info.Name, Description: info.Topic, People: c.groupPeople(info), Locked: info.IsLocked,
		AdminsAdd: info.MemberAddMode == types.GroupMemberAddModeAdmin,
	}
	for _, person := range details.People {
		if person.Me {
			details.OwnAdmin, details.OwnOwner = person.Admin, person.Owner
		}
	}
	return details, nil
}

type groupEditParams struct {
	Chat   string   `json:"chat"`
	Op     string   `json:"op"`
	Text   string   `json:"text"`
	People []string `json:"people"`
}

func (c *Client) groupEdit(params groupEditParams, data []byte) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	people := make([]types.JID, 0, len(params.People))
	for _, id := range params.People {
		jid, err := parse(id)
		if err != nil {
			return nil, err
		}
		people = append(people, jid)
	}
	change := func(action whatsmeow.ParticipantChange) error {
		results, err := client.UpdateGroupParticipants(ctx, chat, people, action)
		if err != nil {
			return err
		}
		for _, result := range results {
			if result.Error != 0 {
				return fail(KindService, "WhatsApp refused the change (%d)", result.Error)
			}
		}
		return nil
	}
	switch params.Op {
	case "title":
		err = client.SetGroupName(ctx, chat, params.Text)
	case "description":
		info, infoErr := client.GetGroupInfo(ctx, chat)
		if infoErr != nil {
			return nil, fail(KindNetwork, "%v", infoErr)
		}
		err = client.SetGroupTopic(ctx, chat, info.TopicID, "", params.Text)
	case "photo":
		_, err = client.SetGroupPhoto(ctx, chat, data)
	case "add":
		err = change(whatsmeow.ParticipantChangeAdd)
	case "remove":
		err = change(whatsmeow.ParticipantChangeRemove)
	case "promote":
		err = change(whatsmeow.ParticipantChangePromote)
	case "demote":
		err = change(whatsmeow.ParticipantChangeDemote)
	case "leave":
		err = client.LeaveGroup(ctx, chat)
	case "locked":
		err = client.SetGroupLocked(ctx, chat, params.Text == "true")
	default:
		return nil, fail(KindInvalid, "unknown group change %s", params.Op)
	}
	if err != nil {
		if typed, ok := err.(*Error); ok {
			return nil, typed
		}
		return nil, fail(KindService, "%v", err)
	}
	return true, nil
}

type groupCreateParams struct {
	Title  string   `json:"title"`
	People []string `json:"people"`
}

func (c *Client) groupCreate(params groupCreateParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	people := make([]types.JID, 0, len(params.People))
	for _, id := range params.People {
		jid, err := parse(id)
		if err != nil {
			return nil, err
		}
		people = append(people, jid)
	}
	info, err := client.CreateGroup(ctx, whatsmeow.ReqCreateGroup{Name: params.Title, Participants: people})
	if err != nil {
		return nil, fail(KindService, "%v", err)
	}
	c.emitGroup(info)
	return info.JID.String(), nil
}

type searchParams struct {
	Query string `json:"query"`
}

// contacts finds people in the account's address book and among those it talked to.
func (c *Client) contacts(params searchParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	all, err := client.Store.Contacts.GetAllContacts(ctx)
	if err != nil {
		return nil, fail(KindService, "%v", err)
	}
	query := strings.ToLower(strings.TrimSpace(params.Query))
	digits := strings.Map(func(r rune) rune {
		if r >= '0' && r <= '9' {
			return r
		}
		return -1
	}, query)
	var found []Person
	for jid, info := range all {
		if jid.Server != types.DefaultUserServer {
			continue
		}
		name := info.FullName
		if name == "" {
			name = info.FirstName
		}
		if name == "" {
			name = info.BusinessName
		}
		if name == "" {
			name = info.PushName
		}
		match := query == "" || strings.Contains(strings.ToLower(name), query) || (digits != "" && strings.Contains(jid.User, digits))
		if match && (info.FullName != "" || info.FirstName != "" || query != "") {
			found = append(found, Person{ID: jid.String(), Name: name, Handle: "+" + jid.User})
		}
		if len(found) >= 200 {
			break
		}
	}
	return found, nil
}

type resolveParams struct {
	Phone string `json:"phone"`
}

// resolve says whether a phone number has WhatsApp, and its address.
func (c *Client) resolve(params resolveParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	digits := strings.Map(func(r rune) rune {
		if r >= '0' && r <= '9' {
			return r
		}
		return -1
	}, params.Phone)
	if len(digits) < 7 {
		return nil, fail(KindInvalid, "enter the phone number with its country code")
	}
	results, err := client.IsOnWhatsApp(ctx, []string{"+" + digits})
	if err != nil {
		return nil, fail(KindNetwork, "%v", err)
	}
	for _, result := range results {
		if result.IsIn {
			person := c.person(result.JID)
			return &person, nil
		}
	}
	return nil, nil
}

type flagParams struct {
	Chat  string `json:"chat"`
	Value bool   `json:"value"`
}

func (c *Client) mute(params flagParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	return true, client.SendAppState(ctx, appstate.BuildMute(chat, params.Value, 0))
}

func (c *Client) pin(params flagParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	return true, client.SendAppState(ctx, appstate.BuildPin(chat, params.Value))
}

type timerParams struct {
	Chat    string `json:"chat"`
	Seconds uint32 `json:"seconds"`
}

func (c *Client) disappearing(params timerParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	return true, client.SetDisappearingTimer(ctx, chat, time.Duration(params.Seconds)*time.Second, time.Now())
}

type blockParams struct {
	Person  string `json:"person"`
	Blocked bool   `json:"blocked"`
}

func (c *Client) block(params blockParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	person, err := parse(params.Person)
	if err != nil {
		return nil, err
	}
	action := events.BlocklistChangeActionUnblock
	if params.Blocked {
		action = events.BlocklistChangeActionBlock
	}
	_, err = client.UpdateBlocklist(ctx, person, action, "")
	return true, err
}

type voteParams struct {
	Chat    string   `json:"chat"`
	ID      string   `json:"id"`
	Sender  string   `json:"sender"`
	FromMe  bool     `json:"from_me"`
	Options []string `json:"options"`
}

func (c *Client) vote(params voteParams) (any, error) {
	client, ctx, cancel, err := c.call()
	if err != nil {
		return nil, err
	}
	defer cancel()
	chat, err := parse(params.Chat)
	if err != nil {
		return nil, err
	}
	sender := own(client)
	if !params.FromMe {
		if sender, err = parse(params.Sender); err != nil {
			return nil, err
		}
	}
	info := &types.MessageInfo{
		MessageSource: types.MessageSource{Chat: chat, Sender: c.rawSender(chat, params.ID, sender), IsFromMe: params.FromMe, IsGroup: chat.Server == types.GroupServer},
		ID:            types.MessageID(params.ID),
	}
	message, err := client.BuildPollVote(ctx, info, params.Options)
	if err != nil {
		return nil, fail(KindService, "%v", err)
	}
	if _, err := client.SendMessage(ctx, chat, message); err != nil {
		return nil, fail(KindNetwork, "%v", err)
	}
	return true, nil
}
