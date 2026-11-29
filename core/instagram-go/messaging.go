package main

import (
	"context"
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

// publishMailbox sends the inbox threads, with the messages they carry, to the core.
func (c *client) publishMailbox(mailbox *slidetypes.Mailbox) []string {
	var pinned []slidetypes.WrappedThreadInfo
	pinned = append(pinned, mailbox.PinnedThreadsV2...)
	return c.publishThreads(pinned, mailbox.ThreadsByFolder.Edges)
}

// backfillThreads loads the rest of the inbox in small batches, the way the app scrolls.
func (c *client) backfillThreads(ctx context.Context, messaging *instameow.Client, page slidetypes.PageInfo, withoutPreview []string) {
	c.fillPreviews(ctx, messaging, withoutPreview)
	c.loadFolder(ctx, messaging, "INBOX", page.EndCursor, page.HasNextPage, maxThreadBatches)
	// Message requests: people the account does not follow, waiting to be accepted.
	c.loadFolder(ctx, messaging, "PENDING", "", true, maxRequestBatches)
}

// loadFolder pages through a mailbox folder, a second apart, publishing each page.
func (c *client) loadFolder(ctx context.Context, messaging *instameow.Client, folder, cursor string, more bool, batches int) {
	viewer := messaging.GetOwnFBID()
	first := cursor == ""
	loaded := 0
	defer func() { c.log.Info().Str("folder", folder).Int("threads", loaded).Msg("Loaded a mailbox folder") }()
	for batch := 0; more && (cursor != "" || first) && batch < batches; batch++ {
		first = false
		select {
		case <-ctx.Done():
			return
		case <-time.After(time.Second):
		}
		response, err := messaging.PaginateMailbox(ctx, slidetypes.MakePaginateMailboxRequest(viewer, cursor, folder, nil))
		if err != nil && (response == nil || response.Mailbox == nil) {
			c.log.Warn().Err(err).Str("folder", folder).Msg("Loading more threads failed")
			return
		}
		if response.Mailbox == nil {
			return
		}
		loaded += len(response.Mailbox.ThreadsByFolder.Edges)
		empty := c.publishThreads(nil, response.Mailbox.ThreadsByFolder.Edges)
		c.fillPreviews(ctx, messaging, empty)
		cursor = response.Mailbox.ThreadsByFolder.PageInfo.EndCursor
		more = response.Mailbox.ThreadsByFolder.PageInfo.HasNextPage
	}
}

const (
	maxThreadBatches  = 40
	maxRequestBatches = 6
)

var loggedThreadFields sync.Once

// fillPreviews loads the latest messages of threads the inbox listed without any, so the
// conversation list shows what was said last. A few at a time, spaced out.
func (c *client) fillPreviews(ctx context.Context, messaging *instameow.Client, threadIDs []string) {
	filled, failed := 0, 0
	defer func() {
		c.log.Info().Int("threads", len(threadIDs)).Int("filled", filled).Int("failed", failed).Msg("Filled inbox previews")
	}()
	for index, threadID := range threadIDs {
		if index >= maxPreviewFetches {
			return
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(300 * time.Millisecond):
		}
		response, err := messaging.PaginateMessages(ctx, &slidetypes.PaginateMessagesRequest{ThreadID: threadID, FirstN: 3, InitialMessagePageCount: 3})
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
		for _, edge := range response.ThreadInfo.AsIGDirectThread.Messages.Edges {
			if edge.Node != nil {
				messages = append(messages, c.normalizeMessage(edge.Node))
			}
		}
		if len(messages) > 0 {
			filled++
			c.emitter.emit(map[string]any{"type": "messages", "thread": threadID, "messages": messages})
		}
	}
}

const maxPreviewFetches = 30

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
		c.threads[info.ID] = &threadRef{ID: info.ID, ThreadID: info.ThreadID}
		c.threadsMu.Unlock()
		normalized := c.normalizeThread(info)
		normalized.Pinned = normalized.Pinned || pinned
		threads = append(threads, normalized)
		if len(normalized.Messages) == 0 {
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

func (c *client) handleDelta(delta *slidetypes.Delta) {
	threadID := delta.ThreadIGID
	c.threadsMu.Lock()
	_, known := c.threads[threadID]
	c.threadsMu.Unlock()
	if !known && threadID != "" {
		// A conversation started after the inbox was loaded: fetch its participants.
		go c.refreshThread(threadID)
	}
	emit := func(fields map[string]any) {
		fields["thread"] = threadID
		c.emitter.emit(fields)
	}
	switch event := delta.Data.(type) {
	case *slidetypes.NewMessageEvent:
		if event.Message != nil {
			emit(map[string]any{"type": "messages", "messages": []message{c.normalizeMessage(event.Message)}, "unread": event.ThreadReadStateEffect != "MARK_READ"})
		}
	case *slidetypes.AdminMessageEvent:
		if event.Message != nil {
			emit(map[string]any{"type": "messages", "messages": []message{c.normalizeMessage(event.Message)}})
		}
	case *slidetypes.EditMessageEvent:
		emit(map[string]any{"type": "message_edited", "message_id": event.MessageID, "text": event.TextBody})
	case *slidetypes.DeleteMessageEvent:
		emit(map[string]any{"type": "message_deleted", "message_id": event.MessageID})
	case *slidetypes.CreateReactionEvent:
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
	default:
		// Participant changes, folders and unknown deltas: the next inbox load brings the
		// thread up to date.
	}
}

// refreshThread loads a thread Messenfeur has not seen yet (a new conversation).
func (c *client) refreshThread(threadID string) {
	c.lock.Lock()
	messaging := c.messaging
	c.lock.Unlock()
	if messaging == nil {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Minute)
	defer cancel()
	response, err := messaging.GetThread(ctx, slidetypes.MakeGetThreadInfoRequest(threadID))
	if err != nil || response == nil || response.ThreadInfo.AsIGDirectThread == nil {
		return
	}
	info := response.ThreadInfo.AsIGDirectThread
	c.threadsMu.Lock()
	c.threads[info.ID] = &threadRef{ID: info.ID, ThreadID: info.ThreadID}
	c.threadsMu.Unlock()
	normalized := c.normalizeThread(info)
	c.emitter.emit(map[string]any{"type": "threads", "threads": []thread{normalized}})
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
