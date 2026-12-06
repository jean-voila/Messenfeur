package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"
	"sync"
	"time"

	"go.mau.fi/util/jsontime"
	"go.mau.fi/util/ptr"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

// publishMailbox sends the inbox's first page to the core and returns the conversations
// whose latest messages the core does not have yet.
func (c *client) publishMailbox(mailbox *slidetypes.Mailbox) []string {
	var pinned []slidetypes.WrappedThreadInfo
	pinned = append(pinned, mailbox.PinnedThreadsV2...)
	return c.publishThreads(pinned, mailbox.ThreadsByFolder.Edges)
}

// loadMoreThreads loads the next page of a folder: the inbox when the person scrolls to its
// end, message requests when they open them. Only what the person asks for is loaded.
func (c *client) loadMoreThreads(ctx context.Context, folder string) (any, error) {
	messaging, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	c.inboxMu.Lock()
	cursor := c.cursors[folder]
	background := c.background
	c.inboxMu.Unlock()
	if cursor == nil {
		// Message requests start from their first page.
		cursor = &folderCursor{more: true}
	}
	if !cursor.more {
		return map[string]any{"has_more": false}, nil
	}
	response, err := messaging.PaginateMailbox(ctx, slidetypes.MakePaginateMailboxRequest(messaging.GetOwnFBID(), cursor.next, folder, nil))
	if err != nil && (response == nil || response.Mailbox == nil) {
		return nil, err
	}
	if response == nil || response.Mailbox == nil {
		return map[string]any{"has_more": false}, nil
	}
	page := response.Mailbox.ThreadsByFolder
	stale := c.publishThreads(nil, page.Edges)
	next := &folderCursor{next: page.PageInfo.EndCursor, more: page.PageInfo.HasNextPage && page.PageInfo.EndCursor != ""}
	c.inboxMu.Lock()
	c.cursors[folder] = next
	c.inboxMu.Unlock()
	c.log.Info().Str("folder", folder).Int("threads", len(page.Edges)).Bool("has_more", next.more).Msg("Loaded a mailbox page")
	if background != nil {
		go c.fillPreviews(background, messaging, stale)
	}
	return map[string]any{"has_more": next.more}, nil
}

var (
	loggedThreadFields sync.Once
	loggedDeltas       sync.Map
)

// fillPreviews loads the latest messages of conversations the core does not have up to date,
// so the list shows what was said last. Background work: spaced out by the limiter, a few at
// a time, and it stops when the limiter says so.
func (c *client) fillPreviews(ctx context.Context, messaging *instameow.Client, threadIDs []string) {
	filled, failed := 0, 0
	defer func() {
		if len(threadIDs) > 0 {
			c.log.Info().Int("threads", len(threadIDs)).Int("filled", filled).Int("failed", failed).Msg("Filled inbox previews")
		}
	}()
	for index, threadID := range threadIDs {
		if index >= maxPreviewFetches {
			return
		}
		if err := c.limiter.wait(ctx, background, 1); err != nil {
			return
		}
		response, err := messaging.PaginateMessages(ctx, &slidetypes.PaginateMessagesRequest{ThreadID: threadID, FirstN: 3, InitialMessagePageCount: 3})
		c.limiter.observe(err)
		if err != nil {
			failed++
			c.log.Warn().Err(err).Msg("Could not load an inbox preview")
			continue
		}
		if response == nil || response.ThreadInfo.AsIGDirectThread == nil || response.ThreadInfo.AsIGDirectThread.Messages == nil {
			failed++
			continue
		}
		var messages []message
		latest := int64(0)
		for _, edge := range response.ThreadInfo.AsIGDirectThread.Messages.Edges {
			if edge.Node != nil {
				normalized := c.normalizeMessage(edge.Node)
				latest = max(latest, normalized.TimestampMS)
				messages = append(messages, normalized)
			}
		}
		if len(messages) > 0 {
			filled++
			c.inboxMu.Lock()
			c.known[threadID] = latest
			c.inboxMu.Unlock()
			c.emitter.emit(map[string]any{"type": "messages", "thread": threadID, "messages": messages})
		}
	}
}

// A connection or a page fetches at most this many previews; the rest wait until the
// conversation is opened.
const maxPreviewFetches = 8

func (c *client) publishThreads(pinnedThreads []slidetypes.WrappedThreadInfo, edges []slidetypes.Node[slidetypes.WrappedThreadInfo]) []string {
	var threads []thread
	var empty []string
	seen := map[string]bool{}
	add := func(wrapped slidetypes.WrappedThreadInfo, pinned bool) {
		info := wrapped.AsIGDirectThread
		if info == nil || seen[info.ID] {
			return
		}
		loggedThreadFields.Do(func() {
			// Field names only, to find what the inbox carries; never values.
			names := make([]string, 0, len(info.Unrecognized))
			for name := range info.Unrecognized {
				names = append(names, name)
			}
			c.log.Info().Strs("fields", names).Msg("Thread fields not read yet")
		})
		seen[info.ID] = true
		c.threadsMu.Lock()
		c.threads[info.ID] = &threadRef{ID: info.ID, ThreadID: info.ThreadID, FBID: info.ThreadFBID, Key: info.ThreadKey}
		c.threadsMu.Unlock()
		normalized := c.normalizeThread(info)
		normalized.Pinned = normalized.Pinned || pinned
		threads = append(threads, normalized)
		// A preview is fetched only when the core does not have this conversation's latest
		// messages: never seen, or active since its latest stored message.
		c.inboxMu.Lock()
		stored, seen := c.known[info.ID]
		c.inboxMu.Unlock()
		if len(normalized.Messages) == 0 && (!seen || normalized.LastActivityMS > stored+staleMargin) {
			empty = append(empty, info.ID)
		}
	}
	for _, pinned := range pinnedThreads {
		add(pinned, true)
	}
	for _, edge := range edges {
		add(edge.Node, false)
	}
	if len(threads) > 0 {
		// Shapes only, never contents: how many messages each kind, and how many have no text.
		kinds := map[string]int{}
		blank := 0
		for _, t := range threads {
			for _, m := range t.Messages {
				kinds[m.Kind]++
				if m.Text == "" && m.Description == "" && len(m.Attachments) == 0 {
					blank++
				}
			}
		}
		c.log.Info().Int("threads", len(threads)).Int("without_messages", len(empty)).Interface("kinds", kinds).Int("blank", blank).Msg("Published threads")
		c.emitter.emit(map[string]any{"type": "threads", "threads": threads})
	}
	return empty
}

// Activity this close to the latest stored message is that message (or a reaction, a read).
const staleMargin = 2000

// canonicalThread turns the ids a real-time event may name a conversation by (its id, its
// messaging id, its long thread id or its key) into the id Messenfeur keys it by. Ephemeral
// photos and videos come with an id other than the inbox's; keyed as they come, they made a
// conversation of their own, without anyone in it.
func (c *client) canonicalThread(ids ...string) (string, bool) {
	c.threadsMu.Lock()
	defer c.threadsMu.Unlock()
	for _, id := range ids {
		if id == "" {
			continue
		}
		if _, ok := c.threads[id]; ok {
			return id, true
		}
		for key, ref := range c.threads {
			if ref.ThreadID == id || ref.FBID == id || (ref.Key != 0 && strconv.FormatInt(ref.Key, 10) == id) {
				return key, true
			}
		}
	}
	return "", false
}

func (c *client) handleDelta(delta *slidetypes.Delta) {
	var messageThread string
	switch event := delta.Data.(type) {
	case *slidetypes.NewMessageEvent:
		if event.Message != nil {
			messageThread = event.Message.ThreadFBID
		}
	case *slidetypes.AdminMessageEvent:
		if event.Message != nil {
			messageThread = event.Message.ThreadFBID
		}
	}
	if threadID, known := c.canonicalThread(delta.ThreadIGID, messageThread); known {
		c.applyDelta(delta, threadID)
		return
	}
	if delta.ThreadIGID == "" {
		c.applyDelta(delta, "")
		return
	}
	// A conversation started after the inbox was loaded: its participants are fetched first,
	// so that its messages land in it rather than in a conversation without anyone.
	go func() {
		threadID := delta.ThreadIGID
		if refreshed, ok := c.refreshThread(threadID); ok {
			threadID = refreshed
		} else if found, ok := c.canonicalThread(delta.ThreadIGID, messageThread); ok {
			threadID = found
		}
		c.applyDelta(delta, threadID)
	}()
}

func (c *client) applyDelta(delta *slidetypes.Delta, threadID string) {
	emit := func(fields map[string]any) {
		fields["thread"] = threadID
		c.emitter.emit(fields)
	}
	switch event := delta.Data.(type) {
	case *slidetypes.NewMessageEvent:
		if event.Message != nil {
			c.inboxMu.Lock()
			c.known[threadID] = max(c.known[threadID], event.Message.TimestampMS.UnixMilli())
			c.inboxMu.Unlock()
			emit(map[string]any{"type": "messages", "messages": []message{c.normalizeMessage(event.Message)}, "unread": event.ThreadReadStateEffect != "MARK_READ"})
		}
	case *slidetypes.AdminMessageEvent:
		if event.Message != nil {
			emit(map[string]any{"type": "messages", "messages": []message{c.normalizeMessage(event.Message)}})
		}
		// Admin messages announce changes to the thread, its theme among them, which the
		// web stream does not carry: read it again.
		c.refreshThemeLater(threadID)
	case *slidetypes.EditMessageEvent:
		emit(map[string]any{"type": "message_edited", "message_id": event.MessageID, "text": event.TextBody})
	case *slidetypes.DeleteMessageEvent:
		emit(map[string]any{"type": "message_deleted", "message_id": event.MessageID})
	case *slidetypes.CreateReactionEvent:
		c.logRawShape("reaction", delta.Raw)
		emit(map[string]any{"type": "reaction", "message_id": event.MessageID, "sender": strconv.FormatInt(event.Reaction.SenderFBID, 10), "emoji": event.Reaction.Reaction})
	case *slidetypes.DeleteReactionEvent:
		emit(map[string]any{"type": "reaction", "message_id": event.MessageID, "sender": strconv.FormatInt(event.Reaction.SenderFBID, 10), "emoji": ""})
	case *slidetypes.MarkReadEvent:
		emit(map[string]any{"type": "thread_read", "timestamp_ms": event.ReadTimestampMS.UnixMilli()})
	case *slidetypes.ReadReceiptEvent:
		emit(map[string]any{"type": "read_receipt", "participant": strconv.FormatInt(event.ReadReceipt.ParticipantFBID, 10), "timestamp_ms": event.ReadReceipt.WatermarkTimestampMS.UnixMilli()})
	case *slidetypes.MuteThreadEvent:
		emit(map[string]any{"type": "thread_muted", "muted": event.IsMutedNow})
	case *slidetypes.PinThreadEvent:
		emit(map[string]any{"type": "thread_pinned", "pinned": event.IsPinned})
	case *slidetypes.UpdateThreadNameEvent:
		emit(map[string]any{"type": "thread_renamed", "title": event.ThreadName})
		if event.Message != nil {
			emit(map[string]any{"type": "messages", "messages": []message{c.normalizeMessage(event.Message)}})
		}
	case *slidetypes.DeleteThreadEvent:
		emit(map[string]any{"type": "thread_deleted"})
	case slidetypes.IgnoredEvent:
		// instameow ignores these; some carry what Messenfeur wants (stickers placed on a
		// message, drawings). Shape only, once per type.
		if _, seen := loggedDeltas.LoadOrStore("ignored:"+delta.TypeName, true); !seen {
			c.log.Info().Str("type", delta.TypeName).Interface("shape", shapeOf(map[string]any(event), 0)).Msg("Ignored delta")
		}
	case slidetypes.UnknownEvent:
		// Shape only, once per type: what Messenfeur does not read yet (drawings, stickers
		// placed in the conversation…).
		if _, seen := loggedDeltas.LoadOrStore(delta.TypeName, true); !seen {
			c.log.Info().Str("type", delta.TypeName).Interface("shape", shapeOf(map[string]any(event), 0)).Msg("Delta not read yet")
		}
	default:
		// Participant changes, folders: the next inbox load brings the thread up to date.
	}
}

// refreshThread loads a thread Messenfeur has not seen yet (a new conversation) and returns
// the id it is keyed by.
func (c *client) refreshThread(threadID string) (string, bool) {
	c.lock.Lock()
	messaging := c.messaging
	c.lock.Unlock()
	if messaging == nil {
		return "", false
	}
	ctx, cancel := context.WithTimeout(context.Background(), maxBackgroundWait+time.Minute)
	defer cancel()
	if c.limiter.wait(ctx, background, 1) != nil {
		return "", false
	}
	response, err := messaging.GetThread(ctx, slidetypes.MakeGetThreadInfoRequest(threadID))
	c.limiter.observe(err)
	if err != nil || response == nil || response.ThreadInfo.AsIGDirectThread == nil {
		return "", false
	}
	info := response.ThreadInfo.AsIGDirectThread
	c.threadsMu.Lock()
	c.threads[info.ID] = &threadRef{ID: info.ID, ThreadID: info.ThreadID, FBID: info.ThreadFBID, Key: info.ThreadKey}
	c.threadsMu.Unlock()
	normalized := c.normalizeThread(info)
	c.emitter.emit(map[string]any{"type": "threads", "threads": []thread{normalized}})
	return info.ID, true
}

func (c *client) ready() (*clientRefs, error) {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.messaging == nil {
		return nil, withKind(errorNetwork, errors.New("not connected to Instagram"))
	}
	return &clientRefs{messaging: c.messaging, threads: c.threads}, nil
}

type clientRefs struct {
	messaging interface {
		SendMessage(context.Context, *slidetypes.SendTextRequest) (*slidetypes.SendTextResponse, error)
		MarkRead(context.Context, *slidetypes.MarkReadRequest) (*slidetypes.MarkReadResponse, error)
		MarkReadValidation(context.Context, *slidetypes.MarkReadRequest) (*slidetypes.MarkReadValidationResponse, error)
		PaginateMessages(context.Context, *slidetypes.PaginateMessagesRequest) (*slidetypes.PaginateMessagesResponse, error)
	}
	threads map[string]*threadRef
}

func (c *client) sendText(ctx context.Context, threadID, text, otid, replyTo string) (any, error) {
	refs, err := c.ready()
	if err != nil {
		return nil, err
	}
	request := &slidetypes.SendTextRequest{
		IGThreadIGID:       ptr.Ptr(threadID),
		OfflineThreadingID: otid,
		Text:               slidetypes.SensitiveString{Value: text},
		Mentions:           []slidetypes.InputMention{},
		MentionedUserIDs:   []string{},
		Commands:           []slidetypes.InputCommand{},
	}
	if replyTo != "" {
		request.ReplyToMessageID = ptr.Ptr(replyTo)
	}
	response, err := refs.messaging.SendMessage(ctx, request)
	if err != nil {
		return nil, err
	}
	sent := response.GetMessage()
	return map[string]any{"message_id": sent.MessageID, "timestamp_ms": sent.TimestampMS.UnixMilli()}, nil
}

func (c *client) markRead(ctx context.Context, threadID, messageID string, timestampMS int64) error {
	refs, err := c.ready()
	if err != nil {
		return err
	}
	c.threadsMu.Lock()
	ref := refs.threads[threadID]
	c.threadsMu.Unlock()
	if ref == nil {
		return withKind(errorInvalid, fmt.Errorf("unknown thread %s", threadID))
	}
	metadata := slidetypes.MarkReadMetadata{IGThreadIGID: ref.ThreadID}
	if _, err = refs.messaging.MarkRead(ctx, &slidetypes.MarkReadRequest{
		Metadata: metadata,
		Data:     slidetypes.MarkReadData{MessageID: messageID, ItemID: ptr.Ptr("")},
	}); err != nil {
		return err
	}
	_, err = refs.messaging.MarkReadValidation(ctx, &slidetypes.MarkReadRequest{
		Metadata: metadata,
		Data:     slidetypes.MarkReadData{MessageID: messageID, MessageTimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(timestampMS)}},
	})
	return err
}

func (c *client) messagesBefore(ctx context.Context, threadID, before string, count int) (any, error) {
	refs, err := c.ready()
	if err != nil {
		return nil, err
	}
	if count <= 0 || count > 50 {
		count = 20
	}
	request := &slidetypes.PaginateMessagesRequest{ThreadID: threadID, FirstN: count, InitialMessagePageCount: count}
	if before != "" {
		request.OlderThanMessageID = ptr.Ptr(before)
	}
	response, err := refs.messaging.PaginateMessages(ctx, request)
	if err != nil {
		return nil, err
	}
	var messages []message
	hasMore := false
	if info := response.ThreadInfo.AsIGDirectThread; info != nil && len(info.Unrecognized) > 0 {
		if _, seen := loggedDeltas.LoadOrStore("history-thread-fields", true); !seen {
			c.log.Info().Interface("shape", shapeOf(info.Unrecognized, 0)).Msg("History thread fields not read yet")
		}
	}
	if info := response.ThreadInfo.AsIGDirectThread; info != nil && info.Messages != nil {
		for _, edge := range info.Messages.Edges {
			if edge.Node != nil {
				messages = append(messages, c.normalizeMessage(edge.Node))
			}
		}
		hasMore = info.Messages.PageInfo.HasNextPage || info.Messages.PageInfo.HasPreviousPage
	}
	c.log.Info().Int("count", len(messages)).Bool("has_more", hasMore).Bool("from_start", before == "").Msg("Loaded a page of messages")
	return map[string]any{"messages": messages, "has_more": hasMore}, nil
}

func (c *client) logout(ctx context.Context) error {
	c.lock.Lock()
	messaging := c.messaging
	c.lock.Unlock()
	var err error
	if messaging != nil {
		err = messaging.Logout(ctx)
	}
	c.close()
	c.sessionMu.Lock()
	c.session = nil
	c.sessionMu.Unlock()
	return err
}

// logRawShape logs, once per kind, the shape of a raw event (see shapeOf).
func (c *client) logRawShape(kind string, raw []byte) {
	if _, seen := loggedDeltas.LoadOrStore("raw:"+kind, true); seen {
		return
	}
	var decoded any
	if json.Unmarshal(raw, &decoded) == nil {
		c.log.Info().Str("kind", kind).Interface("shape", shapeOf(decoded, 0)).Msg("Event shape")
	}
}

// setTyping tells the thread the account is typing, or stopped. It is a signal that is
// worthless late, so it is sent only when the limiter has a slot free at once, and a stop is
// sent only after a start that went out.
func (c *client) setTyping(ctx context.Context, threadID string, typing bool) (any, error) {
	messaging, err := c.readyClient()
	if err != nil {
		return false, err
	}
	c.typingMu.Lock()
	started := c.typingIn[threadID]
	c.typingMu.Unlock()
	if !typing && !started {
		return false, nil
	}
	if !c.limiter.try(interactive, 1) {
		return false, nil
	}
	// Instagram names the thread here by the id Messenfeur sends with.
	err = messaging.SetTyping(ctx, threadID, typing)
	c.limiter.observe(err)
	if err != nil {
		return false, err
	}
	c.typingMu.Lock()
	if typing {
		c.typingIn[threadID] = true
	} else {
		delete(c.typingIn, threadID)
	}
	c.typingMu.Unlock()
	return true, nil
}

// typingTarget turns a typing notification's ids (Instagram's thread id and the person's
// Instagram id) into the ones Messenfeur keys conversations and people by.
func (c *client) typingTarget(igThreadID, senderIGID string) (thread, sender string, ok bool) {
	c.threadsMu.Lock()
	for id, ref := range c.threads {
		if ref.ThreadID == igThreadID || id == igThreadID {
			thread = id
			break
		}
	}
	for fbid, igid := range c.igids {
		if igid == senderIGID {
			sender = fbid
			break
		}
	}
	c.threadsMu.Unlock()
	if sender == "" {
		sender = senderIGID
	}
	return thread, sender, thread != ""
}
