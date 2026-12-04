package main

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"strconv"
	"strings"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/proto/waCommon"
	"go.mau.fi/whatsmeow/proto/waConsumerApplication"
	"go.mau.fi/whatsmeow/proto/waMsgApplication"
	waTypes "go.mau.fi/whatsmeow/types"
	"google.golang.org/protobuf/proto"

	"go.mau.fi/mautrix-meta/pkg/messagix/httpclient"
	"go.mau.fi/mautrix-meta/pkg/messagix/methods"
	"go.mau.fi/mautrix-meta/pkg/messagix/socket"
	"go.mau.fi/mautrix-meta/pkg/messagix/table"
)

type msSent struct {
	MessageID   string `json:"message_id"`
	TimestampMS int64  `json:"timestamp_ms"`
}

type msLookup struct {
	Thread      string `json:"thread"`
	MessageID   string `json:"message_id,omitempty"`
	TimestampMS int64  `json:"timestamp_ms,omitempty"`
}

// target is what a call needs to know of a thread: its key and whether it is encrypted.
type target struct {
	id        string
	key       int64
	kind      table.ThreadType
	request   bool
	encrypted bool
	chat      waTypes.JID
}

func (c *messengerClient) target(threadID string) (target, error) {
	key, err := strconv.ParseInt(threadID, 10, 64)
	if err != nil {
		return target{}, withKind(errorInvalid, fmt.Errorf("invalid thread %q", threadID))
	}
	c.stateMu.Lock()
	defer c.stateMu.Unlock()
	result := target{id: threadID, key: key, kind: table.ONE_TO_ONE}
	if thread := c.threads[threadID]; thread != nil {
		result.key, result.kind, result.request = thread.key, thread.kind, thread.request
		if result.key == 0 {
			result.key = key
		}
	}
	switch result.kind {
	case table.ENCRYPTED_OVER_WA_ONE_TO_ONE:
		result.encrypted, result.chat = true, waTypes.NewJID(threadID, waTypes.MessengerServer)
	case table.ENCRYPTED_OVER_WA_GROUP:
		result.encrypted, result.chat = true, waTypes.NewJID(threadID, waTypes.GroupServer)
	}
	return result, nil
}

// waMessageID is the id an encrypted message sent from here carries, from its client id.
func waMessageID(otid int64) waTypes.MessageID {
	return strconv.FormatInt(otid&^(0x1f<<17), 10)
}

func parseOTID(otid string) int64 {
	value, err := strconv.ParseInt(otid, 10, 64)
	if err != nil || value == 0 {
		return methods.GenerateEpochID()
	}
	return value
}

// execute runs lightspeed tasks and reads the failures the response may carry.
func (c *messengerClient) execute(ctx context.Context, tasks ...socket.Task) (*table.LSTable, error) {
	mx, err := c.socket(ctx)
	if err != nil {
		return nil, err
	}
	response, err := mx.ExecuteTasks(ctx, tasks...)
	if err != nil {
		return nil, err
	}
	if response != nil {
		for _, issue := range response.LSIssueNewError {
			return response, withKind(errorInvalid, errors.New(cmp.Or(issue.ErrorMessage, issue.ErrorTitle, "Messenger refused the request")))
		}
		for _, failed := range response.LSMarkOptimisticMessageFailed {
			return response, withKind(errorInvalid, errors.New(cmp.Or(failed.Message, "Messenger refused the message")))
		}
		c.applyTable(response, true)
	}
	return response, nil
}

func sentFrom(response *table.LSTable, otid int64) (msSent, error) {
	otidText := strconv.FormatInt(otid, 10)
	if response != nil {
		for _, replaced := range response.LSReplaceOptimsiticMessage {
			if replaced.OfflineThreadingId == otidText {
				timestamp, _ := methods.ParseMessageID(replaced.MessageId)
				if timestamp == 0 {
					timestamp = time.Now().UnixMilli()
				}
				return msSent{MessageID: replaced.MessageId, TimestampMS: timestamp}, nil
			}
		}
		for _, failed := range response.LSHandleFailedTask {
			return msSent{}, withKind(errorInvalid, errors.New(cmp.Or(failed.Message, "Messenger did not confirm the message")))
		}
	}
	return msSent{}, withKind(errorNetwork, errors.New("Messenger did not confirm the message"))
}

// Sending

func (c *messengerClient) sendText(ctx context.Context, threadID, text, otidText, replyTo string) (any, error) {
	thread, err := c.target(threadID)
	if err != nil {
		return nil, err
	}
	otid := parseOTID(otidText)
	if thread.encrypted {
		content := &waConsumerApplication.ConsumerApplication_Content{
			Content: &waConsumerApplication.ConsumerApplication_Content_MessageText{MessageText: &waCommon.MessageText{Text: proto.String(text)}},
		}
		return c.sendEncrypted(ctx, thread, content, otid, replyTo)
	}
	task := c.messageTask(thread, otid, replyTo)
	task.Text = text
	if strings.Contains(text, "://") || strings.Contains(text, "www.") {
		task.TextHasLinks = 1
	}
	response, err := c.execute(ctx, task, c.readTask(thread.key))
	if err != nil {
		return nil, err
	}
	return sentFrom(response, otid)
}

func (c *messengerClient) messageTask(thread target, otid int64, replyTo string) *socket.SendMessageTask {
	task := &socket.SendMessageTask{
		ThreadId: thread.key, Otid: otid, Source: table.MESSENGER_INBOX_IN_THREAD, InitiatingSource: table.FACEBOOK_INBOX,
		SendType: table.TEXT, SyncGroup: 1,
	}
	if thread.request {
		task.Source = table.MESSENGER_INBOX_PENDING_REQUESTS
	}
	if replyTo != "" {
		task.ReplyMetaData = &socket.ReplyMetaData{ReplyMessageId: replyTo, ReplySourceType: 1}
	}
	return task
}

func (c *messengerClient) readTask(key int64) *socket.ThreadMarkReadTask {
	return &socket.ThreadMarkReadTask{ThreadId: key, SyncGroup: 1, LastReadWatermarkTs: time.Now().UnixMilli()}
}

func (c *messengerClient) sendMedia(ctx context.Context, request mediaRequest, data []byte) (any, error) {
	thread, err := c.target(request.Thread)
	if err != nil {
		return nil, err
	}
	otid := parseOTID(request.OTID)
	if thread.encrypted {
		content, err := c.encryptedMedia(ctx, request, data)
		if err != nil {
			return nil, err
		}
		return c.sendEncrypted(ctx, thread, content, otid, request.ReplyTo)
	}
	mx, err := c.socket(ctx)
	if err != nil {
		return nil, err
	}
	c.sessionMu.Lock()
	native := c.session.Native
	c.sessionMu.Unlock()
	if native == nil {
		return nil, withKind(errorSessionEnded, errors.New("sign in to Messenger again to send media"))
	}
	attachment, err := mx.GetHTTP().SendRUploadRequest(ctx, native, &httpclient.RUploadMedia{
		Filename: uploadName(request.FileName, request.MimeType), MimeType: request.MimeType, MediaData: data,
		IsVoiceClip: request.Voice, DurationMS: request.DurationMS,
	})
	if err != nil {
		return nil, err
	}
	task := c.messageTask(thread, otid, request.ReplyTo)
	task.SendType = table.MEDIA
	task.AttachmentFBIds = []int64{attachment}
	response, err := c.execute(ctx, task, c.readTask(thread.key))
	if err != nil {
		return nil, err
	}
	return sentFrom(response, otid)
}

func (c *messengerClient) sendEncrypted(ctx context.Context, thread target, content *waConsumerApplication.ConsumerApplication_Content, otid int64, replyTo string) (any, error) {
	wa, err := c.e2ee(ctx)
	if err != nil {
		return nil, err
	}
	app := &waConsumerApplication.ConsumerApplication{
		Payload: &waConsumerApplication.ConsumerApplication_Payload{
			Payload: &waConsumerApplication.ConsumerApplication_Payload_Content{Content: content},
		},
	}
	meta := &waMsgApplication.MessageApplication_Metadata{}
	if replyTo != "" {
		quoted := &waMsgApplication.MessageApplication_Metadata_QuotedMessage{StanzaID: proto.String(replyTo)}
		if sender := c.senderOf(replyTo, thread); !sender.IsEmpty() {
			quoted.Participant = proto.String(sender.String())
		}
		meta.QuotedMessage = quoted
	}
	messageID := waMessageID(otid)
	response, err := wa.SendFBMessage(ctx, thread.chat, app, meta, whatsmeow.SendRequestExtra{ID: messageID})
	if err != nil {
		return nil, err
	}
	return msSent{MessageID: messageID, TimestampMS: response.Timestamp.UnixMilli()}, nil
}

// senderOf is who sent an encrypted message, as its key needs it.
func (c *messengerClient) senderOf(messageID string, thread target) waTypes.JID {
	c.stateMu.Lock()
	sender, ok := c.senders[messageID]
	c.stateMu.Unlock()
	if ok {
		return sender
	}
	if thread.chat.Server == waTypes.MessengerServer {
		return thread.chat
	}
	return waTypes.EmptyJID
}

func (c *messengerClient) messageKey(thread target, messageID string) *waCommon.MessageKey {
	key := &waCommon.MessageKey{RemoteJID: proto.String(thread.chat.String()), ID: proto.String(messageID)}
	sender := c.senderOf(messageID, thread)
	own := strconv.FormatInt(c.ownFBID(), 10)
	if sender.IsEmpty() || sender.User == own {
		key.FromMe = proto.Bool(true)
	} else if thread.chat.Server == waTypes.GroupServer {
		key.Participant = proto.String(sender.String())
	}
	return key
}

func (c *messengerClient) markRead(ctx context.Context, threadID, messageID string, timestamp int64) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	if thread.encrypted {
		wa, err := c.e2ee(ctx)
		if err != nil {
			return err
		}
		sender := c.senderOf(messageID, thread)
		return wa.MarkRead(ctx, []waTypes.MessageID{messageID}, time.Now(), thread.chat, sender)
	}
	if timestamp <= 0 {
		timestamp = time.Now().UnixMilli()
	}
	_, err = c.execute(ctx, &socket.ThreadMarkReadTask{ThreadId: thread.key, SyncGroup: 1, LastReadWatermarkTs: timestamp})
	return err
}

// messagesBefore pages back through an unencrypted thread. Encrypted history stays on the
// devices that have it.
func (c *messengerClient) messagesBefore(ctx context.Context, threadID, _ string) (any, error) {
	thread, err := c.target(threadID)
	if err != nil {
		return nil, err
	}
	c.stateMu.Lock()
	oldest, ok := c.oldest[threadID]
	c.stateMu.Unlock()
	if thread.encrypted || !ok || oldest.id == "" {
		return map[string]any{"messages": []msMessage{}, "has_more": false}, nil
	}
	mx, err := c.socket(ctx)
	if err != nil {
		return nil, err
	}
	response, err := mx.ExecuteTasks(ctx, &socket.FetchMessagesTask{
		ThreadKey: thread.key, Direction: 0, ReferenceTimestampMs: oldest.ts, ReferenceMessageId: oldest.id, SyncGroup: 1,
		Cursor: mx.GetCursor(1),
	})
	if err != nil {
		return nil, err
	}
	own := c.ownFBID()
	var messages []msMessage
	more := false
	if response != nil {
		upserts, inserts := response.WrapMessages()
		c.stateMu.Lock()
		for key, upsert := range upserts {
			if c.threadIDLocked(key) != threadID {
				continue
			}
			if upsert.Range != nil {
				more = upsert.Range.HasMoreBefore
				c.noteOldestLocked(threadID, upsert.Range.MinMessageId, upsert.Range.MinTimestampMs, more)
			}
			messages = append(messages, c.normalizeAllLocked(upsert.Messages, own)...)
		}
		for _, message := range inserts {
			if c.threadIDLocked(message.ThreadKey) == threadID {
				messages = append(messages, c.normalizeAllLocked([]*table.WrappedMessage{message}, own)...)
			}
		}
		c.stateMu.Unlock()
	}
	return map[string]any{"messages": messages, "has_more": more}, nil
}

func (c *messengerClient) loadMoreThreads(ctx context.Context) (any, error) {
	mx, err := c.socket(ctx)
	if err != nil {
		return nil, err
	}
	keys, response, err := mx.FetchMoreThreads(ctx, 1)
	if err != nil {
		return nil, err
	}
	c.applyTable(response, false)
	return map[string]any{"has_more": keys != nil}, nil
}

// People and threads

// msPerson is a person found by search. Messenger has no separate profile id: IGID repeats
// the FBID, which group calls take.
type msPerson struct {
	FBID     string `json:"fbid"`
	IGID     string `json:"igid"`
	Username string `json:"username"`
	Name     string `json:"name"`
	Avatar   string `json:"avatar"`
	Verified bool   `json:"verified"`
}

func (c *messengerClient) searchUsers(ctx context.Context, query string) (any, error) {
	people := []msPerson{}
	query = strings.TrimSpace(query)
	if query == "" {
		// The people of the account's direct threads, most recent first.
		c.stateMu.Lock()
		own := c.ownFBID()
		seen := map[string]bool{}
		type entry struct {
			person msPerson
			at     int64
		}
		var entries []entry
		for threadID, thread := range c.threads {
			if !thread.kind.IsOneToOne() || thread.request {
				continue
			}
			described := c.describeLocked(threadID, own)
			for _, participant := range described.Participants {
				if seen[participant.ID] || participant.Name == "" {
					continue
				}
				seen[participant.ID] = true
				entries = append(entries, entry{msPerson{FBID: participant.ID, IGID: participant.ID, Name: participant.Name, Username: participant.Username, Avatar: participant.Avatar}, thread.lastActive})
			}
		}
		c.stateMu.Unlock()
		for i := 0; i < len(entries); i++ {
			for j := i + 1; j < len(entries); j++ {
				if entries[j].at > entries[i].at {
					entries[i], entries[j] = entries[j], entries[i]
				}
			}
		}
		for _, entry := range entries {
			people = append(people, entry.person)
		}
		return people, nil
	}
	response, err := c.execute(ctx, &socket.SearchUserTask{
		Query:          query,
		SupportedTypes: []table.SearchType{table.SearchTypeContact, table.SearchTypeNonContact},
		SurfaceType:    5,
	})
	if err != nil {
		return nil, err
	}
	seen := map[int64]bool{}
	for _, result := range response.LSInsertSearchResult {
		fbid := result.GetFBID()
		if !result.ThreadType.IsOneToOne() || fbid == 0 || seen[fbid] {
			continue
		}
		seen[fbid] = true
		people = append(people, msPerson{FBID: id(fbid), IGID: id(fbid), Name: result.DisplayName, Avatar: result.ProfilePicUrl, Verified: result.IsVerified})
	}
	return people, nil
}

// threadWith gives the direct thread with a person: on Messenger, its key is their id.
func (c *messengerClient) threadWith(fbid string) (any, error) {
	if _, err := strconv.ParseInt(fbid, 10, 64); err != nil {
		return nil, withKind(errorInvalid, err)
	}
	c.stateMu.Lock()
	_, known := c.threads[fbid]
	c.stateMu.Unlock()
	if !known {
		return msLookup{}, nil
	}
	return msLookup{Thread: fbid}, nil
}

func (c *messengerClient) sendToUser(ctx context.Context, fbid, text, otid string) (any, error) {
	sent, err := c.sendText(ctx, fbid, text, otid, "")
	if err != nil {
		return nil, err
	}
	result := sent.(msSent)
	return msLookup{Thread: fbid, MessageID: result.MessageID, TimestampMS: result.TimestampMS}, nil
}

func (c *messengerClient) react(ctx context.Context, threadID, messageID, emoji string, remove bool) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	if remove {
		emoji = ""
	}
	if thread.encrypted {
		wa, err := c.e2ee(ctx)
		if err != nil {
			return err
		}
		app := &waConsumerApplication.ConsumerApplication{Payload: &waConsumerApplication.ConsumerApplication_Payload{
			Payload: &waConsumerApplication.ConsumerApplication_Payload_Content{Content: &waConsumerApplication.ConsumerApplication_Content{
				Content: &waConsumerApplication.ConsumerApplication_Content_ReactionMessage{ReactionMessage: &waConsumerApplication.ConsumerApplication_ReactionMessage{
					Key: c.messageKey(thread, messageID), Text: proto.String(emoji), SenderTimestampMS: proto.Int64(time.Now().UnixMilli()),
				}},
			}},
		}}
		_, err = wa.SendFBMessage(ctx, thread.chat, app, &waMsgApplication.MessageApplication_Metadata{})
		return err
	}
	_, err = c.execute(ctx, &socket.SendReactionTask{
		ThreadKey: thread.key, MessageID: messageID, ActorID: c.ownFBID(), Reaction: emoji,
		SendAttribution: table.MESSENGER_INBOX_IN_THREAD,
	})
	return err
}

func (c *messengerClient) unsend(ctx context.Context, threadID, messageID string) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	if thread.encrypted {
		wa, err := c.e2ee(ctx)
		if err != nil {
			return err
		}
		app := &waConsumerApplication.ConsumerApplication{Payload: &waConsumerApplication.ConsumerApplication_Payload{
			Payload: &waConsumerApplication.ConsumerApplication_Payload_ApplicationData{ApplicationData: &waConsumerApplication.ConsumerApplication_ApplicationData{
				ApplicationContent: &waConsumerApplication.ConsumerApplication_ApplicationData_Revoke{
					Revoke: &waConsumerApplication.ConsumerApplication_RevokeMessage{Key: c.messageKey(thread, messageID)},
				},
			}},
		}}
		_, err = wa.SendFBMessage(ctx, thread.chat, app, &waMsgApplication.MessageApplication_Metadata{})
		return err
	}
	_, err = c.execute(ctx, &socket.DeleteMessageTask{MessageId: messageID})
	return err
}

func (c *messengerClient) edit(ctx context.Context, threadID, messageID, text string) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	if thread.encrypted {
		wa, err := c.e2ee(ctx)
		if err != nil {
			return err
		}
		app := &waConsumerApplication.ConsumerApplication{Payload: &waConsumerApplication.ConsumerApplication_Payload{
			Payload: &waConsumerApplication.ConsumerApplication_Payload_Content{Content: &waConsumerApplication.ConsumerApplication_Content{
				Content: &waConsumerApplication.ConsumerApplication_Content_EditMessage{EditMessage: &waConsumerApplication.ConsumerApplication_EditMessage{
					Key: c.messageKey(thread, messageID), Message: &waCommon.MessageText{Text: proto.String(text)},
					TimestampMS: proto.Int64(time.Now().UnixMilli()),
				}},
			}},
		}}
		_, err = wa.SendFBMessage(ctx, thread.chat, app, &waMsgApplication.MessageApplication_Metadata{})
		return err
	}
	_, err = c.execute(ctx, &socket.EditMessageTask{MessageID: messageID, Text: text})
	return err
}

func (c *messengerClient) createGroup(ctx context.Context, fbids []string, otidText string) (any, error) {
	participants := make([]int64, 0, len(fbids))
	for _, fbid := range fbids {
		value, err := strconv.ParseInt(fbid, 10, 64)
		if err != nil {
			return nil, withKind(errorInvalid, err)
		}
		participants = append(participants, value)
	}
	threadID := methods.GenerateEpochID()
	otid := parseOTID(otidText)
	response, err := c.execute(ctx, &socket.CreateGroupTask{
		Participants: participants,
		SendPayload:  socket.CreateGroupPayload{ThreadID: threadID, OTID: strconv.FormatInt(otid, 10), Source: 0, SendType: 8},
	})
	if err != nil {
		return nil, err
	}
	for _, replaced := range response.LSReplaceOptimisticThread {
		if replaced.ThreadKey1 == threadID {
			return msLookup{Thread: id(replaced.ThreadKey2)}, nil
		}
	}
	return nil, withKind(errorNetwork, errors.New("Messenger did not create the group"))
}

func (c *messengerClient) renameGroup(ctx context.Context, threadID, title string) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	_, err = c.execute(ctx, &socket.RenameThreadTask{ThreadKey: thread.key, ThreadName: title, SyncGroup: 1})
	return err
}

func (c *messengerClient) acceptRequest(ctx context.Context, threadID string) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	_, err = c.execute(ctx, &socket.AcceptMessageRequestTask{ThreadKey: thread.key, SyncGroup: 1})
	return err
}

func (c *messengerClient) deleteThread(ctx context.Context, threadID string) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	_, err = c.execute(ctx, &socket.DeleteThreadTask{ThreadKey: thread.key, RemoveType: 0, SyncGroup: 1})
	return err
}

func (c *messengerClient) muteThread(ctx context.Context, threadID string, muted bool) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	expiry := int64(0)
	if muted {
		expiry = -1
	}
	_, err = c.execute(ctx, &socket.MuteThreadTask{ThreadKey: thread.key, MuteExpireTimeMS: expiry, SyncGroup: 1})
	return err
}

func (c *messengerClient) addMembers(ctx context.Context, threadID string, people []string) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	ids := make([]int64, 0, len(people))
	for _, person := range people {
		value, err := strconv.ParseInt(person, 10, 64)
		if err != nil {
			return withKind(errorInvalid, err)
		}
		ids = append(ids, value)
	}
	_, err = c.execute(ctx, &socket.AddParticipantsTask{ThreadKey: thread.key, ContactIDs: ids, SyncGroup: 1})
	return err
}

func (c *messengerClient) removeMember(ctx context.Context, threadID, person string) error {
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	contact, err := strconv.ParseInt(person, 10, 64)
	if err != nil {
		return withKind(errorInvalid, err)
	}
	_, err = c.execute(ctx, &socket.RemoveParticipantTask{ThreadID: thread.key, ContactID: contact})
	return err
}

// setTyping says the account is typing, or stopped. A start takes a request slot only when
// one is free at once; a stop is sent only after a start.
func (c *messengerClient) setTyping(ctx context.Context, threadID string, typing bool) error {
	c.stateMu.Lock()
	started := c.typingIn[threadID]
	if !typing && !started {
		c.stateMu.Unlock()
		return nil
	}
	c.stateMu.Unlock()
	if typing && !c.limiter.try(interactive, 1) {
		return nil
	}
	thread, err := c.target(threadID)
	if err != nil {
		return err
	}
	c.stateMu.Lock()
	c.typingIn[threadID] = typing
	c.stateMu.Unlock()
	if thread.encrypted {
		wa, err := c.e2ee(ctx)
		if err != nil {
			return err
		}
		presence := waTypes.ChatPresencePaused
		if typing {
			presence = waTypes.ChatPresenceComposing
		}
		return wa.SendChatPresence(ctx, thread.chat, presence, waTypes.ChatPresenceMediaText)
	}
	mx, err := c.socket(ctx)
	if err != nil {
		return err
	}
	group := int64(1)
	if thread.kind.IsOneToOne() {
		group = 0
	}
	active := int64(0)
	if typing {
		active = 1
	}
	return mx.ExecuteStatelessTask(ctx, &socket.UpdatePresenceTask{
		ThreadKey: thread.key, IsGroupThread: group, IsTyping: active, SyncGroup: 1, ThreadType: int64(thread.kind),
	})
}
