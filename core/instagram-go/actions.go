package main

import (
	"context"
	"errors"
	"fmt"
	"math/rand/v2"
	"path"
	"strings"
	"time"

	"go.mau.fi/util/ptr"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/mautrix-meta/pkg/messagix/httpclient"
	"go.mau.fi/mautrix-meta/pkg/messagix/types"
)

// mediaRequest describes a photo, video, GIF or voice message to send; its bytes come
// separately, through mf_ig_call_data.
type mediaRequest struct {
	Thread     string    `json:"thread"`
	OTID       string    `json:"otid"`
	MimeType   string    `json:"mime_type"`
	FileName   string    `json:"file_name,omitempty"`
	Voice      bool      `json:"voice,omitempty"`
	DurationMS int       `json:"duration_ms,omitempty"`
	Waveform   []float64 `json:"waveform,omitempty"`
	ReplyTo    string    `json:"reply_to,omitempty"`
}

// sendMedia uploads the bytes to Instagram's upload service, then sends them in the thread.
func (c *client) sendMedia(ctx context.Context, request mediaRequest, data []byte) (any, error) {
	messaging, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	if len(data) == 0 || request.Thread == "" || request.MimeType == "" {
		return nil, withKind(errorInvalid, errors.New("media, thread and type are required"))
	}
	upload := &httpclient.MercuryUploadMedia{
		// The name travels in a header: plain ASCII, as Instagram's own clients name uploads.
		Filename:    uploadName(request.FileName, request.MimeType),
		MimeType:    request.MimeType,
		MediaData:   data,
		IsVoiceClip: request.Voice,
	}
	if request.Voice && len(request.Waveform) > 0 {
		frequency := 10
		if request.DurationMS > 0 {
			frequency = max(1, len(request.Waveform)*1000/request.DurationMS)
		}
		upload.WaveformData = &httpclient.WaveformData{Amplitudes: request.Waveform, SamplingFrequency: frequency}
	}
	attachmentID, err := c.upload(ctx, messaging, request.Thread, upload)
	if err != nil {
		return nil, fmt.Errorf("upload: %w", err)
	}
	send := &slidetypes.SendMediaRequest{
		AttachmentFBID:     fmt.Sprint(attachmentID),
		ThreadID:           request.Thread,
		OfflineThreadingID: request.OTID,
	}
	if request.ReplyTo != "" {
		send.ReplyToMessageID = ptr.Ptr(request.ReplyTo)
	}
	response, err := messaging.SendMedia(ctx, send)
	// Instagram sometimes refuses a fresh upload for a moment; the official client retries.
	for attempt := 1; attempt <= 2 && err != nil && strings.Contains(err.Error(), "1675030"); attempt++ {
		select {
		case <-time.After(time.Duration(attempt) * 2 * time.Second):
		case <-ctx.Done():
			return nil, err
		}
		if waitErr := c.limiter.wait(ctx, interactive, 1); waitErr != nil {
			return nil, waitErr
		}
		response, err = messaging.SendMedia(ctx, send)
	}
	if err != nil {
		return nil, err
	}
	c.log.Info().Str("mime_type", request.MimeType).Int("size", len(data)).Bool("voice", request.Voice).Msg("Sent media")
	sent := response.GetMessage()
	return map[string]any{"message_id": sent.MessageID, "timestamp_ms": sent.TimestampMS.UnixMilli()}, nil
}

// upload sends the bytes the way mautrix-meta does: Instagram's rupload service, again once
// after reloading the session's page when Instagram asks for it, then the web upload
// (mercury) when rupload refuses the file. Each attempt goes through the limiter.
func (c *client) upload(ctx context.Context, messaging *instameow.Client, threadID string, media *httpclient.MercuryUploadMedia) (int64, error) {
	id, err := messaging.GetHTTP().SendInstagramRUploadRequest(ctx, media)
	c.limiter.observe(err)
	if errors.Is(err, types.ErrPleaseReloadPage) {
		if waitErr := c.limiter.wait(ctx, interactive, 2); waitErr != nil {
			return 0, waitErr
		}
		if reloaded, reloadErr := messaging.ReloadIndex(ctx); reloadErr == nil && reloaded {
			id, err = messaging.GetHTTP().SendInstagramRUploadRequest(ctx, media)
			c.limiter.observe(err)
		}
	}
	if err == nil {
		return id, nil
	}
	c.log.Warn().Err(err).Str("mime_type", media.MimeType).Int("size", len(media.MediaData)).Msg("rupload refused the media; trying the web upload")
	c.threadsMu.Lock()
	ref := c.threads[threadID]
	c.threadsMu.Unlock()
	if ref == nil || ref.Key == 0 {
		return 0, err
	}
	if waitErr := c.limiter.wait(ctx, interactive, 1); waitErr != nil {
		return 0, err
	}
	response, mercuryErr := messaging.GetHTTP().SendMercuryUploadRequest(ctx, ref.Key, media)
	c.limiter.observe(mercuryErr)
	if mercuryErr != nil {
		return 0, fmt.Errorf("%w; web upload: %w", err, mercuryErr)
	}
	if response.Payload.RealMetadata == nil || response.Payload.RealMetadata.GetFbId() == 0 {
		return 0, fmt.Errorf("%w; web upload returned no id", err)
	}
	return response.Payload.RealMetadata.GetFbId(), nil
}

// uploadName is an ASCII file name with the right extension for the type.
func uploadName(name, mime string) string {
	extension := ""
	switch {
	case mime == "image/jpeg":
		extension = ".jpg"
	case mime == "image/png":
		extension = ".png"
	case mime == "image/gif":
		extension = ".gif"
	case strings.HasPrefix(mime, "video/"):
		extension = ".mp4"
	case strings.HasPrefix(mime, "audio/"):
		extension = ".m4a"
	}
	var safe strings.Builder
	for _, r := range strings.TrimSuffix(name, path.Ext(name)) {
		if r < 128 && (r == '-' || r == '_' || ('0' <= r && r <= '9') || ('a' <= r && r <= 'z') || ('A' <= r && r <= 'Z')) {
			safe.WriteRune(r)
		}
	}
	base := safe.String()
	if base == "" {
		base = fmt.Sprintf("media_%d", time.Now().UnixMilli())
	}
	if len(base) > 64 {
		base = base[:64]
	}
	return base + extension
}

// react sets or removes the account's reaction to a message. Instagram keeps one per person.
func (c *client) react(ctx context.Context, threadID, messageID, emoji string, remove bool) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	status := slidetypes.ReactionStatusCreated
	if remove {
		status = slidetypes.ReactionStatusDeleted
	}
	_, err = messaging.SendReaction(ctx, &slidetypes.CreateReactionRequest{Input: slidetypes.ReactionInput{
		Emoji:          emoji,
		MessageID:      messageID,
		ReactionStatus: status,
		ThreadID:       threadID,
	}})
	return err
}

// unsend removes one of the account's messages for everyone.
func (c *client) unsend(ctx context.Context, threadID, messageID string) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	c.threadsMu.Lock()
	ref := c.threads[threadID]
	c.threadsMu.Unlock()
	if ref == nil || ref.ThreadID == "" {
		return withKind(errorInvalid, errors.New("unknown thread"))
	}
	_, err = messaging.UnsendMessage(ctx, &slidetypes.UnsendMessageRequest{
		MessageID: messageID,
		SendData:  slidetypes.SendData{ThreadID: ref.ThreadID},
	})
	return err
}

// edit replaces the text of one of the account's messages.
func (c *client) edit(ctx context.Context, threadID, messageID, text, otid string) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	_, err = messaging.EditMessage(ctx, &slidetypes.EditMessageRequest{
		ThreadID:           threadID,
		Body:               slidetypes.SensitiveString{Value: text},
		OfflineThreadingID: otid,
		TargetMessageID:    messageID,
	})
	return err
}

// createGroup starts a group with these people (messaging FBIDs) and returns its thread.
func (c *client) createGroup(ctx context.Context, fbids []string, otid string) (any, error) {
	messaging, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	if len(fbids) < 2 {
		return nil, withKind(errorInvalid, errors.New("a group needs at least two other people"))
	}
	response, err := messaging.CreateGroup(ctx, &slidetypes.CreateGroupRequest{RecipientFBIDs: fbids, OfflineThreadingID: otid})
	if err != nil {
		return nil, err
	}
	thread, err := c.publishThread(ctx, messaging, response.Data.ID)
	if err != nil {
		return nil, err
	}
	return map[string]any{"thread": thread}, nil
}

// renameGroup changes a group's title.
func (c *client) renameGroup(ctx context.Context, threadID, title string) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	return messaging.EditGroupTitle(ctx, threadID, title)
}

// acceptRequest moves a message request to the inbox; the sender can then see read receipts.
func (c *client) acceptRequest(ctx context.Context, threadID, otid string) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	_, err = messaging.AcceptMessageRequest(ctx, &slidetypes.AcceptMessageRequestRequest{ThreadID: threadID, OfflineThreadingID: otid})
	return err
}

// deleteThread removes a conversation (or declines a request) for the account only.
func (c *client) deleteThread(ctx context.Context, threadID string) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	_, err = messaging.DeleteThread(ctx, &slidetypes.DeleteThreadRequest{ThreadID: threadID})
	return err
}

// muteThread silences a conversation on every device of the account, as Instagram does.
func (c *client) muteThread(ctx context.Context, threadID string, muted bool) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	seconds := 0
	if muted {
		seconds = -1
	}
	_, err = messaging.MuteThread(ctx, &slidetypes.MuteThreadRequest{ThreadID: threadID, MuteSeconds: seconds, OfflineThreadingID: newOTID()})
	return err
}

func (c *client) leaveGroup(ctx context.Context, threadID string) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	_, err = messaging.LeaveGroup(ctx, &slidetypes.LeaveThreadRequest{ThreadID: threadID})
	return err
}

// addMembers adds people, by profile id, then publishes the group again.
func (c *client) addMembers(ctx context.Context, threadID string, igids []string) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	if _, err = messaging.AddMembers(ctx, &slidetypes.AddMembersRequest{ThreadID: threadID, UserIGIDs: igids}); err != nil {
		return err
	}
	_, err = c.publishThread(ctx, messaging, threadID)
	return err
}

// removeMember takes someone (by messaging FBID) out of a group.
func (c *client) removeMember(ctx context.Context, threadID, fbid string) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	igid, err := c.profileID(fbid)
	if err != nil {
		return err
	}
	if _, err = messaging.RemoveMember(ctx, &slidetypes.RemoveMemberRequest{ThreadID: threadID, UserIGID: igid}); err != nil {
		return err
	}
	_, err = c.publishThread(ctx, messaging, threadID)
	return err
}

// block blocks or unblocks someone (by messaging FBID) on Instagram.
func (c *client) block(ctx context.Context, fbid string, blocked bool) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	igid, err := c.profileID(fbid)
	if err != nil {
		return err
	}
	return messaging.SetUserBlocked(ctx, igid, blocked)
}

func (c *client) profileID(fbid string) (string, error) {
	c.threadsMu.Lock()
	defer c.threadsMu.Unlock()
	if igid := c.igids[fbid]; igid != "" {
		return igid, nil
	}
	return "", withKind(errorInvalid, errors.New("unknown person"))
}

func newOTID() string {
	return fmt.Sprint(time.Now().UnixMilli()<<22 | int64(rand.Uint32()&0x3fffff))
}
