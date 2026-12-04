package main

import (
	"sort"
	"strconv"
	"strings"
	"sync"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

// thread and message are the shapes the Rust core imports. Participants and senders are
// identified by their messaging FBID, which both inbox and real-time events use.
type thread struct {
	ID             string        `json:"id"`
	Title          string        `json:"title,omitempty"`
	IsGroup        bool          `json:"is_group"`
	Participants   []participant `json:"participants"`
	LastActivityMS int64         `json:"last_activity_ms"`
	UnreadCount    int           `json:"unread_count"`
	Muted          bool          `json:"muted"`
	Pinned         bool          `json:"pinned"`
	Folder         string        `json:"folder,omitempty"`
	// A message request: Instagram files it apart until the account accepts it.
	Request  bool      `json:"request,omitempty"`
	Messages []message `json:"messages"`
	// Read watermark of each participant, in milliseconds.
	ReadWatermarks map[string]int64 `json:"read_watermarks,omitempty"`
}

type participant struct {
	ID       string `json:"id"`
	IGID     string `json:"igid,omitempty"`
	Username string `json:"username,omitempty"`
	Name     string `json:"name,omitempty"`
	Avatar   string `json:"avatar,omitempty"`
}

type message struct {
	ID          string       `json:"id"`
	OTID        string       `json:"otid,omitempty"`
	Sender      string       `json:"sender"`
	FromMe      bool         `json:"from_me"`
	TimestampMS int64        `json:"timestamp_ms"`
	Kind        string       `json:"kind"`
	Text        string       `json:"text,omitempty"`
	Attachments []attachment `json:"attachments,omitempty"`
	ReplyTo     string       `json:"reply_to,omitempty"`
	Reactions   []reaction   `json:"reactions,omitempty"`
	Edited      bool         `json:"edited,omitempty"`
	// What Messenfeur cannot render yet, named for the person.
	Description string `json:"description,omitempty"`
	// For ephemeral media: "once", "replay" or "keep".
	ViewMode string `json:"view_mode,omitempty"`
}

type attachment struct {
	Kind       string `json:"kind"`
	URL        string `json:"url,omitempty"`
	PreviewURL string `json:"preview_url,omitempty"`
	MimeType   string `json:"mime_type,omitempty"`
	Width      int    `json:"width,omitempty"`
	Height     int    `json:"height,omitempty"`
	DurationMS int    `json:"duration_ms,omitempty"`
	Title      string `json:"title,omitempty"`
	TargetURL  string `json:"target_url,omitempty"`
}

type reaction struct {
	Sender string `json:"sender"`
	Emoji  string `json:"emoji"`
}

func (c *client) ownFBID() string {
	c.sessionMu.Lock()
	defer c.sessionMu.Unlock()
	if c.session == nil {
		return ""
	}
	return strconv.FormatInt(c.session.FBID, 10)
}

func (c *client) normalizeThread(info *slidetypes.ThreadInfo) thread {
	own := c.ownFBID()
	result := thread{
		ID:             info.ID,
		Title:          strings.TrimSpace(info.ThreadTitle),
		IsGroup:        info.IsGroup || info.ThreadSubtype == slidetypes.ThreadSubtypeGroup,
		LastActivityMS: info.LastActivityTimestampMS.UnixMilli(),
		Muted:          info.IsMuted != nil && *info.IsMuted,
		Pinned:         info.IsPin != nil && *info.IsPin,
		Folder:         info.Folder,
		Request:        info.SystemFolder == "PENDING" || info.SystemFolder == "SPAM" || info.Folder == "PENDING",
		Participants:   []participant{},
		Messages:       []message{},
		ReadWatermarks: map[string]int64{},
	}
	if !result.IsGroup {
		result.Title = ""
	}
	for _, user := range info.Users {
		if user == nil {
			continue
		}
		id := strconv.FormatInt(user.InteropMessagingUserFBID, 10)
		if id == own || user.InteropMessagingUserFBID == 0 {
			continue
		}
		result.Participants = append(result.Participants, participant{
			ID: id, IGID: user.ID, Username: user.Username, Name: user.FullName, Avatar: user.ProfilePicURL,
		})
		if user.ID != "" {
			c.threadsMu.Lock()
			c.igids[id] = user.ID
			c.threadsMu.Unlock()
		}
	}
	if result.IsGroup && isGeneratedTitle(result.Title, result.Participants) {
		// Instagram names unnamed groups after their members, in its own language; the apps
		// do that themselves.
		result.Title = ""
	}
	for _, receipt := range info.SlideReadReceipts {
		result.ReadWatermarks[strconv.FormatInt(receipt.ParticipantFBID, 10)] = receipt.WatermarkTimestampMS.UnixMilli()
	}
	ownRead := result.ReadWatermarks[own]
	if info.SlideMessages != nil {
		for _, edge := range info.SlideMessages.Edges {
			if edge.Node == nil {
				continue
			}
			// The inbox lists messages without their message id; history and real-time
			// events carry it. Without it a message cannot be matched later, so it waits
			// for those.
			normalized := c.normalizeMessage(edge.Node)
			// "X reacted to a message" is not a message (the reaction shows on the message it
			// is about) and leaves nothing to read: it does not count as unread.
			if !normalized.FromMe && normalized.Kind != "reaction_log" && normalized.TimestampMS > ownRead {
				result.UnreadCount++
			}
			if edge.Node.MessageID != "" {
				result.Messages = append(result.Messages, normalized)
			}
		}
	}
	if info.MarkedAsUnread && result.UnreadCount == 0 {
		result.UnreadCount = 1
	}
	return result
}

func (c *client) normalizeMessage(source *slidetypes.Message) message {
	sender := strconv.FormatInt(source.SenderFBID, 10)
	result := message{
		ID:          source.MessageID,
		OTID:        source.OfflineThreadingID,
		Sender:      sender,
		FromMe:      sender == c.ownFBID(),
		TimestampMS: source.TimestampMS.UnixMilli(),
		Text:        source.TextBody,
		ReplyTo:     source.RepliedToMessageID,
		Edited:      len(source.SlideEditHistory) > 0,
	}
	c.logMessageFields(source)
	for _, r := range source.Reactions {
		if r != nil && r.Reaction != "" {
			result.Reactions = append(result.Reactions, reaction{Sender: strconv.FormatInt(r.SenderFBID, 10), Emoji: r.Reaction})
		}
	}
	media := func(kind, mime string, items []*slidetypes.Attachment) {
		for _, item := range items {
			if item == nil {
				continue
			}
			result.Attachments = append(result.Attachments, attachment{
				Kind: kind, URL: firstNonEmpty(item.AttachmentCDNURL, item.AttachmentCDNFallbackURL),
				PreviewURL: firstNonEmpty(item.PreviewCDNURL, item.PreviewCDNFallbackURL),
				MimeType:   mime, Width: item.PreviewWidth, Height: item.PreviewHeight,
			})
		}
	}
	ephemeral := func(kind, mime string, item *slidetypes.Attachment) {
		if item == nil || firstNonEmpty(item.AttachmentCDNURL, item.AttachmentCDNFallbackURL) == "" {
			return
		}
		result.Attachments = append(result.Attachments, attachment{
			Kind: kind, URL: firstNonEmpty(item.AttachmentCDNURL, item.AttachmentCDNFallbackURL),
			PreviewURL: firstNonEmpty(item.PreviewCDNURL, item.PreviewCDNFallbackURL),
			MimeType:   mime, Width: item.PreviewWidth, Height: item.PreviewHeight,
		})
	}
	switch content := source.Content.Content.(type) {
	case *slidetypes.MessageContentText:
		result.Kind = "text"
		if result.Text == "" {
			result.Text = content.TextBody
		}
	case *slidetypes.MessageContentAdminText:
		result.Kind = "admin"
		if content.IsReactionActionLog {
			// "X reacted to a message": the reaction itself is shown on the message.
			result.Kind = "reaction_log"
		}
		result.Text = adminText(content.TextFragments)
	case *slidetypes.MessageContentImage:
		result.Kind = "image"
		media("image", "image/jpeg", content.Attachments)
	case *slidetypes.MessageContentVideo:
		result.Kind = "video"
		media("video", "video/mp4", content.Videos)
	case *slidetypes.MessageContentMultiMedia:
		result.Kind = "media"
		media("image", "image/jpeg", content.Attachments)
	case *slidetypes.MessageContentRavenImage:
		// View-once, replayable or kept media. Instagram leaves out the attachment once it
		// can no longer be opened by this account.
		result.Kind = "ephemeral_image"
		result.ViewMode = ravenViewMode(content.ViewMode)
		ephemeral("image", "image/jpeg", content.Attachment)
	case *slidetypes.MessageContentRavenVideo:
		result.Kind = "ephemeral_video"
		result.ViewMode = ravenViewMode(content.ViewMode)
		ephemeral("video", "video/mp4", content.Attachment)
	case *slidetypes.MessageContentAudio:
		result.Kind = "voice"
		for _, audio := range content.AudioAttachments {
			if audio != nil {
				result.Attachments = append(result.Attachments, attachment{
					Kind: "voice", URL: audio.AttachmentCDNURL, MimeType: "audio/mp4", DurationMS: audio.PlayableDurationMS,
				})
			}
		}
	case *slidetypes.MessageContentAnimatedMedia:
		result.Kind = "gif"
		for _, item := range content.AnimatedMedia {
			if item == nil {
				continue
			}
			// Animated WebP loops like the GIF it stands for; MP4 is the fallback.
			url, mime := item.AttachmentWebpURL, "image/webp"
			if url == "" {
				url, mime = item.AttachmentMP4URL, "video/mp4"
			}
			kind := "gif"
			if item.IsSticker {
				kind = "sticker"
			}
			result.Attachments = append(result.Attachments, attachment{
				Kind: kind, URL: url, PreviewURL: item.PreviewCDNURL,
				MimeType: mime, Width: item.PreviewWidth, Height: item.PreviewHeight, Title: item.AltText,
			})
		}
	case *slidetypes.MessageContentSticker:
		result.Kind = "sticker"
		result.Attachments = append(result.Attachments, attachment{
			Kind: "sticker", URL: content.PreviewURL, MimeType: "image/webp", Width: content.PreviewWidth, Height: content.PreviewHeight, Title: content.AltText,
		})
	case *slidetypes.MessageContentXMA:
		result.Kind = "share"
		if content.XMA != nil {
			share := attachment{Kind: "share", Title: firstNonEmpty(content.XMA.TitleText, content.XMA.XMATitle, content.XMA.HeaderTitleText), TargetURL: content.XMA.TargetURL}
			if preview := firstPreview(content.XMA.PreviewImage, content.XMA.XMAPreviewImage); preview != nil {
				share.PreviewURL, share.Width, share.Height = preview.URL, preview.Width, preview.Height
			}
			result.Attachments = append(result.Attachments, share)
		}
		if result.Text == "" {
			result.Text = content.XMATextBody
		}
	case *slidetypes.MessageContentMusicSticker:
		result.Kind = "music"
		result.Description = strings.TrimSpace(content.AudioTrack.Title + " · " + content.AudioTrack.DisplayArtist)
	default:
		// Instagram's own one-line summary when it gives one; the apps name the rest.
		result.Kind = "unknown"
		result.Description = source.IGDSnippet
		// The type name and field names only, never their values: what to support next.
		c.logUnknownType(source)
	}
	if result.Text == "" && result.Description == "" && len(result.Attachments) == 0 {
		result.Description = source.IGDSnippet
	}
	return result
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}

func firstPreview(images ...*slidetypes.XMAPreviewImage) *slidetypes.XMAPreviewImage {
	for _, image := range images {
		if image != nil && image.URL != "" {
			return image
		}
	}
	return nil
}

// isGeneratedTitle tells whether a group title is only its members' names joined by
// Instagram ("Alice and Bob", "Alice, Bob et Carol"): what is left once the names are taken
// out is short connecting words.
func isGeneratedTitle(title string, participants []participant) bool {
	if title == "" || len(participants) == 0 {
		return false
	}
	rest := title
	for _, p := range participants {
		for _, name := range []string{p.Name, p.Username} {
			if name != "" {
				rest = strings.Replace(rest, name, "", 1)
			}
		}
	}
	rest = strings.NewReplacer(",", "", "&", "", "+", "").Replace(rest)
	letters := 0
	for _, word := range strings.Fields(rest) {
		letters += len([]rune(word))
	}
	return letters <= 4 && len(strings.Fields(rest)) <= len(participants)
}

func ravenViewMode(mode slidetypes.RavenViewMode) string {
	switch mode {
	case slidetypes.RavenViewModeViewTwice:
		return "replay"
	case slidetypes.RavenViewModeKeepInChat:
		return "keep"
	default:
		return "once"
	}
}

var loggedTypes sync.Map

// logUnknownType names, once per type, a message type Messenfeur does not read yet, with the
// names of its fields. Values are never logged.
func (c *client) logUnknownType(source *slidetypes.Message) {
	name := source.Content.TypeName
	if _, seen := loggedTypes.LoadOrStore(name, true); seen {
		return
	}
	var fields []string
	if unknown, ok := source.Content.Content.(slidetypes.MessageContentUnknown); ok {
		for field := range unknown {
			fields = append(fields, field)
		}
	}
	var messageFields []string
	for field := range source.Unrecognized {
		messageFields = append(messageFields, field)
	}
	sort.Strings(fields)
	sort.Strings(messageFields)
	c.log.Info().Str("type", name).Str("content_type", source.ContentType).Strs("fields", fields).
		Strs("message_fields", messageFields).Msg("Message type not rendered yet")
}

var loggedMessageFields sync.Map

// logMessageFields names, once per message type, the message fields Messenfeur does not read,
// such as where a sticker or drawing was placed. Names only, never values.
func (c *client) logMessageFields(source *slidetypes.Message) {
	if len(source.Unrecognized) == 0 {
		return
	}
	if _, seen := loggedMessageFields.LoadOrStore(source.Content.TypeName, true); seen {
		return
	}
	names := make([]string, 0, len(source.Unrecognized))
	for field := range source.Unrecognized {
		names = append(names, field)
	}
	sort.Strings(names)
	c.log.Info().Str("type", source.Content.TypeName).Strs("fields", names).Msg("Message fields not read yet")
}

// adminText puts an admin message's fragments together, without the in-app action Instagram
// links at its end ("Customize chat" after a theme change): Messenfeur opens nothing there.
func adminText(fragments []slidetypes.TextFragment) string {
	var parts []string
	for index, fragment := range fragments {
		if index == len(fragments)-1 && index > 0 && isActionLink(fragment.LinkFragment) {
			continue
		}
		parts = append(parts, fragment.Plaintext)
	}
	return strings.TrimSpace(strings.Join(parts, ""))
}

// isActionLink tells a link to an app screen from a link to someone's profile.
func isActionLink(link *slidetypes.LinkFragment) bool {
	if link == nil {
		return false
	}
	uri := strings.ToLower(link.URI)
	for _, profile := range []string{"user", "profile", "/_u/"} {
		if strings.Contains(uri, profile) {
			return false
		}
	}
	return true
}
