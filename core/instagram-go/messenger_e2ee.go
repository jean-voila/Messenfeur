package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"image"
	_ "image/gif"
	_ "image/jpeg"
	_ "image/png"
	"strings"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/proto/waArmadilloApplication"
	"go.mau.fi/whatsmeow/proto/waCommon"
	"go.mau.fi/whatsmeow/proto/waConsumerApplication"
	"go.mau.fi/whatsmeow/proto/waMediaTransport"
	waTypes "go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	"google.golang.org/protobuf/proto"
)

// Messenger's encrypted chats arrive through whatsmeow as consumer-application messages.
// Their media stay encrypted on Meta's servers: a message carries a reference with what
// downloading and decrypting needs, and the core asks for the bytes when they are shown.

const messengerMediaPrefix = "messenger-media:"

type mediaReference struct {
	Type     string `json:"t"`
	MimeType string `json:"m"`
	Integral string `json:"i"`
}

func encodeMediaReference(kind whatsmeow.MediaType, mime string, integral *waMediaTransport.WAMediaTransport_Integral) string {
	if integral == nil || integral.GetDirectPath() == "" {
		return ""
	}
	raw, err := proto.Marshal(integral)
	if err != nil {
		return ""
	}
	data, _ := json.Marshal(mediaReference{Type: string(kind), MimeType: mime, Integral: base64.StdEncoding.EncodeToString(raw)})
	return messengerMediaPrefix + base64.RawURLEncoding.EncodeToString(data)
}

func (c *messengerClient) downloadMedia(ctx context.Context, ref string) (any, error) {
	if !strings.HasPrefix(ref, messengerMediaPrefix) {
		return nil, withKind(errorInvalid, errors.New("not a Messenger media reference"))
	}
	data, err := base64.RawURLEncoding.DecodeString(strings.TrimPrefix(ref, messengerMediaPrefix))
	if err != nil {
		return nil, withKind(errorInvalid, err)
	}
	var reference mediaReference
	if err := json.Unmarshal(data, &reference); err != nil {
		return nil, withKind(errorInvalid, err)
	}
	raw, err := base64.StdEncoding.DecodeString(reference.Integral)
	if err != nil {
		return nil, withKind(errorInvalid, err)
	}
	var integral waMediaTransport.WAMediaTransport_Integral
	if err := proto.Unmarshal(raw, &integral); err != nil {
		return nil, withKind(errorInvalid, err)
	}
	wa, err := c.e2ee(ctx)
	if err != nil {
		return nil, err
	}
	bytes, err := wa.DownloadFB(ctx, &integral, whatsmeow.MediaType(reference.Type))
	if err != nil {
		return nil, err
	}
	return map[string]any{"data": base64.StdEncoding.EncodeToString(bytes), "mime_type": reference.MimeType}, nil
}

func (c *messengerClient) handleE2EE(raw any) {
	switch event := raw.(type) {
	case *events.FBMessage:
		c.handleFBMessage(event)
	case *events.UndecryptableMessage:
		if event.DecryptFailMode == events.DecryptFailHide {
			return
		}
		c.rememberSender(event.Info.ID, event.Info.Sender)
		message := msMessage{
			ID: event.Info.ID, Sender: event.Info.Sender.User, FromMe: event.Info.IsFromMe,
			Timestamp: event.Info.Timestamp.UnixMilli(), Kind: "unsupported", Description: "Waiting for this message",
		}
		c.emitter.emit(map[string]any{"type": "messages", "thread": event.Info.Chat.User, "messages": []msMessage{message}, "unread": !event.Info.IsFromMe})
	case *events.Receipt:
		switch event.Type {
		case waTypes.ReceiptTypeRead:
			c.emitter.emit(map[string]any{"type": "read_receipt", "thread": event.Chat.User, "participant": event.Sender.User, "timestamp_ms": event.Timestamp.UnixMilli()})
		case waTypes.ReceiptTypeReadSelf:
			c.emitter.emit(map[string]any{"type": "thread_read", "thread": event.Chat.User, "timestamp_ms": event.Timestamp.UnixMilli()})
		}
	case *events.ChatPresence:
		if event.IsFromMe {
			return
		}
		c.emitter.emit(map[string]any{"type": "typing", "thread": event.Chat.User, "sender": event.Sender.User, "active": event.State == waTypes.ChatPresenceComposing})
	case *events.LoggedOut:
		c.log.Warn().Msg("Encrypted device was signed out")
		c.sessionMu.Lock()
		if c.session != nil {
			c.session.WADevice = 0
		}
		c.sessionMu.Unlock()
		c.saveSession()
	}
}

func (c *messengerClient) rememberSender(messageID string, sender waTypes.JID) {
	c.stateMu.Lock()
	defer c.stateMu.Unlock()
	if len(c.senders) > 2000 {
		c.senders = map[string]waTypes.JID{}
	}
	c.senders[messageID] = sender.ToNonAD()
}

func (c *messengerClient) handleFBMessage(event *events.FBMessage) {
	info := event.Info
	thread := info.Chat.User
	c.rememberSender(info.ID, info.Sender)
	base := msMessage{
		ID: info.ID, Sender: info.Sender.User, FromMe: info.IsFromMe, Timestamp: info.Timestamp.UnixMilli(), Kind: "text",
	}
	if info.IsFromMe {
		base.OTID = info.ID
	}
	if quoted := event.FBApplication.GetMetadata().GetQuotedMessage(); quoted != nil {
		base.ReplyTo = quoted.GetStanzaID()
	}
	emitMessage := func(message msMessage) {
		c.emitter.emit(map[string]any{"type": "messages", "thread": thread, "messages": []msMessage{message}, "unread": !info.IsFromMe})
	}
	switch message := event.Message.(type) {
	case *waConsumerApplication.ConsumerApplication:
		payload := message.GetPayload()
		if revoke := payload.GetApplicationData().GetRevoke(); revoke != nil {
			c.emitter.emit(map[string]any{"type": "message_deleted", "thread": thread, "message_id": revoke.GetKey().GetID()})
			return
		}
		content := payload.GetContent()
		if content == nil {
			return
		}
		if reaction := content.GetReactionMessage(); reaction != nil {
			c.emitter.emit(map[string]any{"type": "reaction", "thread": thread, "message_id": reaction.GetKey().GetID(), "sender": info.Sender.User, "emoji": reaction.GetText()})
			return
		}
		if edit := content.GetEditMessage(); edit != nil {
			c.emitter.emit(map[string]any{"type": "message_edited", "thread": thread, "message_id": edit.GetKey().GetID(), "text": edit.GetMessage().GetText()})
			return
		}
		emitMessage(c.consumerContent(base, content))
	case *waArmadilloApplication.Armadillo:
		if extended := message.GetPayload().GetContent().GetExtendedContentMessage(); extended != nil {
			lines := []string{}
			for _, line := range []string{extended.GetTitleText(), extended.GetSubtitleText()} {
				if line != "" {
					lines = append(lines, line)
				}
			}
			for _, cta := range extended.GetCtas() {
				if url := cta.GetNativeURL(); strings.HasPrefix(url, "http") {
					lines = append(lines, url)
					break
				}
			}
			if len(lines) > 0 {
				base.Text = strings.Join(lines, "\n")
				emitMessage(base)
				return
			}
		}
		if info.IsFromMe {
			// Read markers and other device bookkeeping.
			return
		}
		base.Kind, base.Description = "unsupported", "Message"
		emitMessage(base)
	}
}

func captionOf(text *waCommon.MessageText) string { return text.GetText() }

// consumerContent reads the visible content of an encrypted message.
func (c *messengerClient) consumerContent(base msMessage, content *waConsumerApplication.ConsumerApplication_Content) msMessage {
	attach := func(kind string, mediaType whatsmeow.MediaType, transport *waMediaTransport.WAMediaTransport, width, height uint32, seconds uint32, name string) {
		mime := transport.GetAncillary().GetMimetype()
		ref := encodeMediaReference(mediaType, mime, transport.GetIntegral())
		if ref == "" {
			base.Kind, base.Description = "unsupported", "Media"
			return
		}
		base.Attachments = append(base.Attachments, msAttachment{
			Kind: kind, URL: ref, MimeType: mime, Width: int64(width), Height: int64(height), DurationMS: int64(seconds) * 1000, Title: name,
		})
	}
	switch inner := content.GetContent().(type) {
	case *waConsumerApplication.ConsumerApplication_Content_MessageText:
		base.Text = inner.MessageText.GetText()
	case *waConsumerApplication.ConsumerApplication_Content_ExtendedTextMessage:
		base.Text = inner.ExtendedTextMessage.GetText().GetText()
		if url := inner.ExtendedTextMessage.GetMatchedText(); url != "" && !strings.Contains(base.Text, url) {
			base.Text = strings.TrimSpace(base.Text + "\n" + url)
		}
	case *waConsumerApplication.ConsumerApplication_Content_ImageMessage:
		if decoded, err := inner.ImageMessage.Decode(); err == nil {
			attach("image", whatsmeow.MediaImage, decoded.GetIntegral().GetTransport(), decoded.GetAncillary().GetWidth(), decoded.GetAncillary().GetHeight(), 0, "")
		}
		base.Text = captionOf(inner.ImageMessage.GetCaption())
	case *waConsumerApplication.ConsumerApplication_Content_VideoMessage:
		if decoded, err := inner.VideoMessage.Decode(); err == nil {
			kind := "video"
			if decoded.GetAncillary().GetGifPlayback() {
				kind = "gif"
			}
			attach(kind, whatsmeow.MediaVideo, decoded.GetIntegral().GetTransport(), decoded.GetAncillary().GetWidth(), decoded.GetAncillary().GetHeight(), decoded.GetAncillary().GetSeconds(), "")
		}
		base.Text = captionOf(inner.VideoMessage.GetCaption())
	case *waConsumerApplication.ConsumerApplication_Content_AudioMessage:
		if decoded, err := inner.AudioMessage.Decode(); err == nil {
			attach("voice", whatsmeow.MediaAudio, decoded.GetIntegral().GetTransport(), 0, 0, decoded.GetAncillary().GetSeconds(), "")
		}
	case *waConsumerApplication.ConsumerApplication_Content_DocumentMessage:
		if decoded, err := inner.DocumentMessage.Decode(); err == nil {
			attach("file", whatsmeow.MediaDocument, decoded.GetIntegral().GetTransport(), 0, 0, 0, inner.DocumentMessage.GetFileName())
		}
	case *waConsumerApplication.ConsumerApplication_Content_StickerMessage:
		if decoded, err := inner.StickerMessage.Decode(); err == nil {
			attach("sticker", whatsmeow.MediaImage, decoded.GetIntegral().GetTransport(), decoded.GetAncillary().GetWidth(), decoded.GetAncillary().GetHeight(), 0, "")
			base.Kind = "sticker"
		}
	case *waConsumerApplication.ConsumerApplication_Content_ViewOnceMessage:
		base.ViewMode = "once"
		if image := inner.ViewOnceMessage.GetImageMessage(); image != nil {
			base.Kind = "ephemeral_image"
			if decoded, err := image.Decode(); err == nil {
				attach("image", whatsmeow.MediaImage, decoded.GetIntegral().GetTransport(), decoded.GetAncillary().GetWidth(), decoded.GetAncillary().GetHeight(), 0, "")
			}
		} else if video := inner.ViewOnceMessage.GetVideoMessage(); video != nil {
			base.Kind = "ephemeral_video"
			if decoded, err := video.Decode(); err == nil {
				attach("video", whatsmeow.MediaVideo, decoded.GetIntegral().GetTransport(), decoded.GetAncillary().GetWidth(), decoded.GetAncillary().GetHeight(), decoded.GetAncillary().GetSeconds(), "")
			}
		}
	case *waConsumerApplication.ConsumerApplication_Content_LocationMessage:
		location := inner.LocationMessage.GetLocation()
		base.Text = strings.TrimSpace(fmt.Sprintf("%s\nhttps://maps.google.com/?q=%f,%f", location.GetName(), location.GetDegreesLatitude(), location.GetDegreesLongitude()))
	case *waConsumerApplication.ConsumerApplication_Content_ContactMessage:
		base.Kind, base.Description = "unsupported", "Contact"
	default:
		base.Kind, base.Description = "unsupported", "Message"
	}
	if base.Kind == "text" && base.Text == "" && len(base.Attachments) == 0 {
		base.Kind, base.Description = "unsupported", "Message"
	}
	return base
}

// encryptedMedia uploads media to Meta's encrypted media servers and wraps it.
func (c *messengerClient) encryptedMedia(ctx context.Context, request mediaRequest, data []byte) (*waConsumerApplication.ConsumerApplication_Content, error) {
	wa, err := c.e2ee(ctx)
	if err != nil {
		return nil, err
	}
	mime := request.MimeType
	var mediaType whatsmeow.MediaType
	switch {
	case strings.HasPrefix(mime, "image/") && mime != "image/gif":
		mediaType = whatsmeow.MediaImage
	case strings.HasPrefix(mime, "video/"), mime == "image/gif":
		mediaType = whatsmeow.MediaVideo
	case strings.HasPrefix(mime, "audio/"):
		mediaType = whatsmeow.MediaAudio
	default:
		mediaType = whatsmeow.MediaDocument
	}
	uploaded, err := wa.Upload(ctx, data, mediaType)
	if err != nil {
		return nil, err
	}
	transport := &waMediaTransport.WAMediaTransport{
		Integral: &waMediaTransport.WAMediaTransport_Integral{
			FileSHA256: uploaded.FileSHA256, MediaKey: uploaded.MediaKey, FileEncSHA256: uploaded.FileEncSHA256,
			DirectPath: proto.String(uploaded.DirectPath), MediaKeyTimestamp: proto.Int64(time.Now().Unix()),
		},
		Ancillary: &waMediaTransport.WAMediaTransport_Ancillary{
			FileLength: proto.Uint64(uint64(len(data))), Mimetype: proto.String(mime), ObjectID: proto.String(uploaded.ObjectID),
		},
	}
	switch mediaType {
	case whatsmeow.MediaImage:
		width, height := 0, 0
		if config, _, err := image.DecodeConfig(bytes.NewReader(data)); err == nil {
			width, height = config.Width, config.Height
		}
		message := &waConsumerApplication.ConsumerApplication_ImageMessage{Caption: &waCommon.MessageText{}}
		err = message.Set(&waMediaTransport.ImageTransport{
			Integral:  &waMediaTransport.ImageTransport_Integral{Transport: transport},
			Ancillary: &waMediaTransport.ImageTransport_Ancillary{Width: proto.Uint32(uint32(width)), Height: proto.Uint32(uint32(height))},
		})
		return &waConsumerApplication.ConsumerApplication_Content{Content: &waConsumerApplication.ConsumerApplication_Content_ImageMessage{ImageMessage: message}}, err
	case whatsmeow.MediaVideo:
		transport.Ancillary.FileLength = nil
		message := &waConsumerApplication.ConsumerApplication_VideoMessage{Caption: &waCommon.MessageText{}}
		err = message.Set(&waMediaTransport.VideoTransport{
			Integral: &waMediaTransport.VideoTransport_Integral{Transport: transport},
			Ancillary: &waMediaTransport.VideoTransport_Ancillary{
				Seconds: proto.Uint32(uint32((request.DurationMS + 999) / 1000)), GifPlayback: proto.Bool(mime == "image/gif"),
				Sidecar: uploaded.StreamingSidecar, IsHd: proto.Bool(false),
			},
		})
		return &waConsumerApplication.ConsumerApplication_Content{Content: &waConsumerApplication.ConsumerApplication_Content_VideoMessage{VideoMessage: message}}, err
	case whatsmeow.MediaAudio:
		message := &waConsumerApplication.ConsumerApplication_AudioMessage{PTT: proto.Bool(request.Voice)}
		err = message.Set(&waMediaTransport.AudioTransport{
			Integral:  &waMediaTransport.AudioTransport_Integral{Transport: transport},
			Ancillary: &waMediaTransport.AudioTransport_Ancillary{Seconds: proto.Uint32(uint32(request.DurationMS / 1000))},
		})
		return &waConsumerApplication.ConsumerApplication_Content{Content: &waConsumerApplication.ConsumerApplication_Content_AudioMessage{AudioMessage: message}}, err
	default:
		name := uploadName(request.FileName, mime)
		message := &waConsumerApplication.ConsumerApplication_DocumentMessage{FileName: proto.String(name)}
		err = message.Set(&waMediaTransport.DocumentTransport{
			Integral:  &waMediaTransport.DocumentTransport_Integral{Transport: transport},
			Ancillary: &waMediaTransport.DocumentTransport_Ancillary{},
		})
		return &waConsumerApplication.ConsumerApplication_Content{Content: &waConsumerApplication.ConsumerApplication_Content_DocumentMessage{DocumentMessage: message}}, err
	}
}
