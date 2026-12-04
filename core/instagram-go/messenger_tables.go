package main

import (
	"cmp"
	"sort"
	"strconv"
	"strings"
	"time"

	"go.mau.fi/mautrix-meta/pkg/messagix/table"
)

// Lightspeed tables arrive whole (the inbox page) or as small updates from the socket.
// applyTable turns them into the events the core reads, in an order the core can apply:
// threads first, then their messages, then everything that refers to messages.

// threadThread is the JSON of a thread, as the Instagram client publishes it.
type msThread struct {
	ID            string           `json:"id"`
	Title         string           `json:"title"`
	IsGroup       bool             `json:"is_group"`
	Participants  []msParticipant  `json:"participants"`
	LastActivity  int64            `json:"last_activity_ms"`
	Unread        int64            `json:"unread_count"`
	Muted         bool             `json:"muted"`
	Folder        string           `json:"folder,omitempty"`
	Request       bool             `json:"request"`
	ReadWatermark map[string]int64 `json:"read_watermarks,omitempty"`
}

type msParticipant struct {
	ID       string `json:"id"`
	Username string `json:"username,omitempty"`
	Name     string `json:"name,omitempty"`
	Avatar   string `json:"avatar,omitempty"`
}

type msMessage struct {
	ID          string         `json:"id"`
	OTID        string         `json:"otid,omitempty"`
	Sender      string         `json:"sender"`
	FromMe      bool           `json:"from_me"`
	Timestamp   int64          `json:"timestamp_ms"`
	Kind        string         `json:"kind"`
	Text        string         `json:"text,omitempty"`
	Attachments []msAttachment `json:"attachments,omitempty"`
	ReplyTo     string         `json:"reply_to,omitempty"`
	Reactions   []msReaction   `json:"reactions,omitempty"`
	Edited      bool           `json:"edited,omitempty"`
	Description string         `json:"description,omitempty"`
	ViewMode    string         `json:"view_mode,omitempty"`
}

type msAttachment struct {
	Kind       string `json:"kind"`
	URL        string `json:"url,omitempty"`
	PreviewURL string `json:"preview_url,omitempty"`
	MimeType   string `json:"mime_type,omitempty"`
	Width      int64  `json:"width,omitempty"`
	Height     int64  `json:"height,omitempty"`
	DurationMS int64  `json:"duration_ms,omitempty"`
	Title      string `json:"title,omitempty"`
	TargetURL  string `json:"target_url,omitempty"`
}

type msReaction struct {
	Sender string `json:"sender"`
	Emoji  string `json:"emoji"`
}

func id(value int64) string { return strconv.FormatInt(value, 10) }

// threadID is the id the core knows a thread by: its key, or for an encrypted group the
// WhatsApp group id its messages carry.
func (c *messengerClient) threadIDLocked(key int64) string {
	if jid, ok := c.hybrid[key]; ok && jid != 0 {
		return id(jid)
	}
	return id(key)
}

func (c *messengerClient) threadLocked(threadID string) *messengerThread {
	thread := c.threads[threadID]
	if thread == nil {
		key, _ := strconv.ParseInt(threadID, 10, 64)
		thread = &messengerThread{key: key, members: map[int64]int64{}, nicknames: map[int64]string{}}
		c.threads[threadID] = thread
	}
	return thread
}

type threadUpdate struct {
	LastActivityTimestampMs      int64
	LastReadWatermarkTimestampMs int64
	ThreadName                   string
	ThreadKey                    int64
	ThreadType                   table.ThreadType
	FolderName                   string
	MuteExpireTimeMs             int64
	Unread                       int64
}

func (c *messengerClient) applyTable(tbl *table.LSTable, live bool) {
	if tbl == nil {
		return
	}
	own := c.ownFBID()
	var events []any
	changed := map[string]bool{}

	c.stateMu.Lock()
	for _, contact := range tbl.LSDeleteThenInsertContact {
		c.contacts[contact.Id] = &messengerContact{
			name: cmp.Or(contact.Name, contact.FirstName), username: contact.Username, avatar: contact.ProfilePictureUrl,
		}
	}
	for _, contact := range tbl.LSVerifyContactRowExists {
		existing := c.contacts[contact.ContactId]
		if existing == nil {
			existing = &messengerContact{}
			c.contacts[contact.ContactId] = existing
		}
		existing.name = cmp.Or(contact.Name, contact.FirstName, existing.name)
		existing.avatar = cmp.Or(contact.ProfilePictureUrl, existing.avatar)
	}
	for _, mapping := range tbl.LSUpdateThreadAuthorityAndMappingWithOTIDFromJID {
		c.hybrid[mapping.ThreadKey] = mapping.ThreadJID
	}
	for _, mapping := range tbl.LSVerifyHybridThreadExists {
		c.hybrid[mapping.ThreadKey] = mapping.ThreadJID
		thread := c.threadLocked(id(mapping.ThreadJID))
		thread.kind = mapping.ThreadType
		thread.lastActive = max(thread.lastActive, mapping.LastActivityTimestampMS)
		thread.lastRead = max(thread.lastRead, mapping.LastReadWatermarkTimestampMS)
		changed[id(mapping.ThreadJID)] = true
	}
	updates := make([]threadUpdate, 0, len(tbl.LSDeleteThenInsertThread)+len(tbl.LSUpdateOrInsertThread))
	for _, t := range tbl.LSDeleteThenInsertThread {
		updates = append(updates, threadUpdate{t.LastActivityTimestampMs, t.LastReadWatermarkTimestampMs, t.ThreadName, t.ThreadKey, t.ThreadType, t.FolderName, t.MuteExpireTimeMs, t.UnreadMessageCount})
	}
	for _, t := range tbl.LSUpdateOrInsertThread {
		updates = append(updates, threadUpdate{t.LastActivityTimestampMs, t.LastReadWatermarkTimestampMs, t.ThreadName, t.ThreadKey, t.ThreadType, t.FolderName, t.MuteExpireTimeMs, -1})
	}
	for _, update := range updates {
		// Spam stays out, as in Messenger.
		if update.FolderName == "spam" {
			continue
		}
		threadID := c.threadIDLocked(update.ThreadKey)
		thread := c.threadLocked(threadID)
		thread.key = update.ThreadKey
		if update.ThreadType != 0 {
			thread.kind = update.ThreadType
		}
		thread.title = update.ThreadName
		thread.lastActive = max(thread.lastActive, update.LastActivityTimestampMs)
		thread.lastRead = max(thread.lastRead, update.LastReadWatermarkTimestampMs)
		thread.muted = update.MuteExpireTimeMs != 0 && (update.MuteExpireTimeMs < 0 || update.MuteExpireTimeMs > time.Now().UnixMilli())
		thread.request = update.FolderName == "pending" || update.FolderName == "other"
		if update.Unread >= 0 {
			thread.unread = update.Unread
		}
		changed[threadID] = true
	}
	for _, member := range tbl.LSAddParticipantIdToGroupThread {
		threadID := c.threadIDLocked(member.ThreadKey)
		thread := c.threadLocked(threadID)
		thread.members[member.ContactId] = max(thread.members[member.ContactId], member.ReadWatermarkTimestampMs)
		if member.Nickname != "" {
			thread.nicknames[member.ContactId] = member.Nickname
		}
		changed[threadID] = true
	}
	for _, removed := range tbl.LSRemoveParticipantFromThread {
		threadID := c.threadIDLocked(removed.ThreadKey)
		if thread := c.threads[threadID]; thread != nil {
			delete(thread.members, removed.ParticipantId)
			changed[threadID] = true
		}
		if removed.ParticipantId == own {
			events = append(events, map[string]any{"type": "thread_deleted", "thread": threadID})
			delete(c.threads, threadID)
			delete(changed, threadID)
		}
	}
	for _, deleted := range tbl.LSDeleteThread {
		threadID := c.threadIDLocked(deleted.ThreadKey)
		delete(c.threads, threadID)
		delete(changed, threadID)
		events = append(events, map[string]any{"type": "thread_deleted", "thread": threadID})
	}
	var threads []msThread
	for threadID := range changed {
		threads = append(threads, c.describeLocked(threadID, own))
	}
	sort.Slice(threads, func(i, j int) bool { return threads[i].LastActivity > threads[j].LastActivity })

	// Messages: history (with their ranges) and new ones.
	upserts, inserts := tbl.WrapMessages()
	var batches []any
	for key, upsert := range upserts {
		threadID := c.threadIDLocked(key)
		if upsert.Range != nil {
			c.noteOldestLocked(threadID, upsert.Range.MinMessageId, upsert.Range.MinTimestampMs, upsert.Range.HasMoreBefore)
		}
		messages := c.normalizeAllLocked(upsert.Messages, own)
		if len(messages) > 0 {
			batches = append(batches, map[string]any{"type": "messages", "thread": threadID, "messages": messages, "unread": false})
		}
	}
	byThread := map[string][]*table.WrappedMessage{}
	for _, message := range inserts {
		threadID := c.threadIDLocked(message.ThreadKey)
		byThread[threadID] = append(byThread[threadID], message)
	}
	for threadID, list := range byThread {
		messages := c.normalizeAllLocked(list, own)
		if len(messages) > 0 {
			batches = append(batches, map[string]any{"type": "messages", "thread": threadID, "messages": messages, "unread": live})
		}
	}
	var after []any
	if live {
		for _, reaction := range tbl.LSUpsertReaction {
			after = append(after, map[string]any{"type": "reaction", "thread": c.threadIDLocked(reaction.ThreadKey), "message_id": reaction.MessageId, "sender": id(reaction.ActorId), "emoji": reaction.Reaction})
		}
		for _, reaction := range tbl.LSDeleteReaction {
			after = append(after, map[string]any{"type": "reaction", "thread": c.threadIDLocked(reaction.ThreadKey), "message_id": reaction.MessageId, "sender": id(reaction.ActorId), "emoji": ""})
		}
	}
	for _, edit := range tbl.LSEditMessage {
		after = append(after, map[string]any{"type": "message_edited", "thread": "", "message_id": edit.MessageID, "text": edit.Text})
	}
	for _, deleted := range tbl.LSDeleteMessage {
		after = append(after, map[string]any{"type": "message_deleted", "thread": c.threadIDLocked(deleted.ThreadKey), "message_id": deleted.MessageId})
	}
	for _, replaced := range tbl.LSDeleteThenInsertMessage {
		if replaced.IsUnsent {
			after = append(after, map[string]any{"type": "message_deleted", "thread": c.threadIDLocked(replaced.ThreadKey), "message_id": replaced.MessageId})
		}
	}
	for _, receipt := range tbl.LSUpdateReadReceipt {
		threadID := c.threadIDLocked(receipt.ThreadKey)
		if thread := c.threads[threadID]; thread != nil {
			thread.members[receipt.ContactId] = max(thread.members[receipt.ContactId], receipt.ReadWatermarkTimestampMs)
		}
		after = append(after, map[string]any{"type": "read_receipt", "thread": threadID, "participant": id(receipt.ContactId), "timestamp_ms": receipt.ReadWatermarkTimestampMs})
	}
	if live {
		for _, read := range tbl.LSMarkThreadReadV2 {
			threadID := c.threadIDLocked(read.ThreadKey)
			if thread := c.threads[threadID]; thread != nil {
				thread.lastRead = max(thread.lastRead, read.LastReadWatermarkTimestampMs)
				thread.unread = 0
			}
			after = append(after, map[string]any{"type": "thread_read", "thread": threadID, "timestamp_ms": read.LastReadWatermarkTimestampMs})
		}
		for _, typing := range tbl.LSUpdateTypingIndicator {
			if typing.SenderId == own {
				continue
			}
			after = append(after, map[string]any{"type": "typing", "thread": c.threadIDLocked(typing.ThreadKey), "sender": id(typing.SenderId), "active": typing.IsTyping})
		}
	}
	for _, renamed := range tbl.LSSyncUpdateThreadName {
		after = append(after, map[string]any{"type": "thread_renamed", "thread": c.threadIDLocked(renamed.ThreadKey), "title": renamed.ThreadName})
	}
	for _, muted := range tbl.LSUpdateThreadMuteSetting {
		after = append(after, map[string]any{"type": "thread_muted", "thread": c.threadIDLocked(muted.ThreadKey), "muted": muted.MuteExpireTimeMS != 0})
	}
	c.stateMu.Unlock()

	if len(threads) > 0 {
		c.emitter.emit(map[string]any{"type": "threads", "threads": threads})
	}
	for _, event := range events {
		c.emitter.emit(event)
	}
	for _, batch := range batches {
		c.emitter.emit(batch)
	}
	for _, event := range after {
		c.emitter.emit(event)
	}
}

func (c *messengerClient) describeLocked(threadID string, own int64) msThread {
	thread := c.threads[threadID]
	group := !thread.kind.IsOneToOne() && thread.kind != 0
	result := msThread{
		ID: threadID, IsGroup: group, LastActivity: thread.lastActive, Muted: thread.muted, Request: thread.request,
		ReadWatermark: map[string]int64{},
	}
	if thread.request {
		result.Folder = "pending"
	}
	result.Unread = thread.unread
	if result.Unread == 0 && thread.lastActive > thread.lastRead && thread.lastRead > 0 {
		result.Unread = 1
	}
	members := thread.members
	if !group && len(members) == 0 && thread.key != 0 && thread.key != own {
		// A direct thread's key is the other person's id.
		members = map[int64]int64{thread.key: 0}
	}
	for member, watermark := range members {
		if member == own {
			continue
		}
		person := msParticipant{ID: id(member)}
		if contact := c.contacts[member]; contact != nil {
			person.Name, person.Username, person.Avatar = contact.name, contact.username, contact.avatar
		}
		if nickname := thread.nicknames[member]; nickname != "" {
			person.Name = nickname
		}
		result.Participants = append(result.Participants, person)
		if watermark > 0 {
			result.ReadWatermark[id(member)] = watermark
		}
	}
	sort.Slice(result.Participants, func(i, j int) bool { return result.Participants[i].ID < result.Participants[j].ID })
	if group {
		result.Title = thread.title
	} else if len(result.Participants) > 0 {
		result.Title = result.Participants[0].Name
	}
	return result
}

func (c *messengerClient) noteOldestLocked(threadID, messageID string, timestamp int64, more bool) {
	if !more {
		c.oldest[threadID] = oldestMessage{}
		return
	}
	if current, ok := c.oldest[threadID]; !ok || current.ts == 0 || timestamp < current.ts {
		c.oldest[threadID] = oldestMessage{id: messageID, ts: timestamp}
	}
}

func (c *messengerClient) normalizeAllLocked(list []*table.WrappedMessage, own int64) []msMessage {
	messages := make([]msMessage, 0, len(list))
	for _, message := range list {
		if normalized, ok := normalizeLightspeed(message, own); ok {
			messages = append(messages, normalized)
		}
	}
	return messages
}

// normalizeLightspeed reads one message of the unencrypted inbox.
func normalizeLightspeed(message *table.WrappedMessage, own int64) (msMessage, bool) {
	if message == nil || message.LSInsertMessage == nil || message.IsUnsent || message.MessageId == "" {
		return msMessage{}, false
	}
	result := msMessage{
		ID: message.MessageId, OTID: message.OfflineThreadingId, Sender: id(message.SenderId), FromMe: message.SenderId == own,
		Timestamp: message.TimestampMs, Kind: "text", Text: message.Text, ReplyTo: message.ReplySourceId,
	}
	if message.IsAdminMessage {
		result.Kind = "admin"
		return result, result.Text != ""
	}
	for _, reaction := range message.Reactions {
		result.Reactions = append(result.Reactions, msReaction{Sender: id(reaction.ActorId), Emoji: reaction.Reaction})
	}
	for _, attachment := range message.Attachments {
		if normalized, ephemeral := lightspeedAttachment(attachment.AttachmentType, attachment.PlayableUrl, attachment.PreviewUrl,
			cmp.Or(attachment.AttachmentMimeType, attachment.PlayableUrlMimeType, attachment.ImageUrlMimeType, attachment.PreviewUrlMimeType),
			attachment.PreviewWidth, attachment.PreviewHeight, attachment.PlayableDurationMs, attachment.Filename); normalized != nil {
			if ephemeral != "" {
				result.Kind = ephemeral
			}
			result.Attachments = append(result.Attachments, *normalized)
		}
	}
	for _, blob := range message.BlobAttachments {
		if normalized, ephemeral := lightspeedAttachment(blob.AttachmentType, blob.PlayableUrl, blob.PreviewUrl,
			cmp.Or(blob.AttachmentMimeType, blob.PlayableUrlMimeType, blob.PreviewUrlMimeType),
			blob.PreviewWidth, blob.PreviewHeight, blob.PlayableDurationMs, blob.Filename); normalized != nil {
			if ephemeral != "" {
				result.Kind = ephemeral
			}
			result.Attachments = append(result.Attachments, *normalized)
		}
	}
	for _, sticker := range message.Stickers {
		url := cmp.Or(sticker.PreviewUrl, sticker.PlayableUrl)
		if url == "" {
			continue
		}
		result.Kind = "sticker"
		result.Attachments = append(result.Attachments, msAttachment{
			Kind: "sticker", URL: url, MimeType: cmp.Or(sticker.ImageUrlMimeType, sticker.PreviewUrlMimeType, "image/png"),
			Width: sticker.PreviewWidth, Height: sticker.PreviewHeight,
		})
	}
	// Shared links and posts read as their title and address.
	for _, xma := range message.XMAAttachments {
		if xma.LSInsertXmaAttachment == nil {
			continue
		}
		lines := []string{}
		if xma.TitleText != "" && !strings.Contains(result.Text, xma.TitleText) {
			lines = append(lines, xma.TitleText)
		}
		if xma.ActionUrl != "" && !strings.Contains(result.Text, xma.ActionUrl) {
			lines = append(lines, xma.ActionUrl)
		}
		if len(lines) > 0 {
			result.Text = strings.TrimSpace(strings.Join(append([]string{result.Text}, lines...), "\n"))
		}
	}
	if len(result.Attachments) == 0 && result.Text == "" {
		if message.StickerId != 0 {
			result.Description = "Sticker"
		} else if len(message.XMAAttachments) > 0 {
			result.Description = "Shared content"
		} else if message.PollID != 0 {
			result.Description = "Poll"
		} else {
			return result, false
		}
		result.Kind = "unsupported"
	}
	return result, true
}

// lightspeedAttachment reads one attachment; the second result names an ephemeral kind.
func lightspeedAttachment(kind table.AttachmentType, playable, preview, mime string, width, height, duration int64, name string) (*msAttachment, string) {
	result := &msAttachment{MimeType: mime, Width: width, Height: height, DurationMS: duration, Title: name}
	ephemeral := ""
	switch kind {
	case table.AttachmentTypeImage, table.AttachmentTypeEphemeralImage:
		result.Kind = "image"
		result.URL = cmp.Or(preview, playable)
		if result.MimeType == "" {
			result.MimeType = "image/jpeg"
		}
		if kind == table.AttachmentTypeEphemeralImage {
			ephemeral = "ephemeral_image"
		}
	case table.AttachmentTypeAnimatedImage:
		result.Kind = "gif"
		result.URL = cmp.Or(playable, preview)
		result.PreviewURL = preview
	case table.AttachmentTypeVideo, table.AttachmentTypeEphemeralVideo:
		result.Kind = "video"
		result.URL, result.PreviewURL = playable, preview
		if result.MimeType == "" || strings.HasPrefix(result.MimeType, "image/") {
			result.MimeType = "video/mp4"
		}
		if kind == table.AttachmentTypeEphemeralVideo {
			ephemeral = "ephemeral_video"
		}
	case table.AttachmentTypeAudio, table.AttachmentTypeSoundBite:
		result.Kind = "voice"
		result.URL = playable
		if result.MimeType == "" {
			result.MimeType = "audio/mpeg"
		}
	case table.AttachmentTypeFile:
		result.Kind = "file"
		result.URL = playable
		if result.MimeType == "" {
			result.MimeType = "application/octet-stream"
		}
	case table.AttachmentTypeSticker:
		result.Kind = "sticker"
		result.URL = cmp.Or(preview, playable)
	default:
		return nil, ""
	}
	if result.URL == "" {
		return nil, ""
	}
	return result, ephemeral
}
