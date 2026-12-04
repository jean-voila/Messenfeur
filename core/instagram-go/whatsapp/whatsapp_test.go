package whatsapp

import (
	"encoding/hex"
	"path/filepath"
	"os"
	"strings"
	"testing"

	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	"google.golang.org/protobuf/proto"
)

func open(t *testing.T) (*Client, string) {
	t.Helper()
	path := filepath.Join(t.TempDir(), "wa.db")
	key := hex.EncodeToString(make([]byte, 32))
	client, err := New(Config{Store: path, Key: key}, func(any) {}, newTestLogger())
	if err != nil {
		t.Fatal(err)
	}
	return client, path
}

// The store is encrypted: no SQLite header, no table names in clear.
func TestStoreIsEncrypted(t *testing.T) {
	client, path := open(t)
	client.Close()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(string(data), "SQLite format") || strings.Contains(string(data), "whatsmeow_device") {
		t.Fatal("the WhatsApp store is readable without its key")
	}
	// Without a linked device, connecting says the session ended.
	again, err := New(Config{Store: path, Key: hex.EncodeToString(make([]byte, 32))}, func(any) {}, newTestLogger())
	if err != nil {
		t.Fatal(err)
	}
	defer again.Close()
	if _, err := again.Call("connect", nil); err == nil || Describe(err)["kind"] != KindSessionEnded {
		t.Fatalf("connect without a device: %v", err)
	}
	// A wrong key does not open it.
	wrong := hex.EncodeToString([]byte(strings.Repeat("x", 32)))
	if bad, err := New(Config{Store: path, Key: wrong}, func(any) {}, newTestLogger()); err == nil {
		bad.Close()
		t.Fatal("a wrong key opened the store")
	}
}

func TestNormalizesMessages(t *testing.T) {
	client, _ := open(t)
	defer client.Close()
	chat := types.NewJID("33600000001", types.DefaultUserServer)
	info := types.MessageInfo{MessageSource: types.MessageSource{Chat: chat, Sender: chat}, ID: "WA-VECTOR-1"}
	text := client.normalize(&events.Message{Info: info, Message: &waE2E.Message{ExtendedTextMessage: &waE2E.ExtendedTextMessage{
		Text: proto.String("WA-TEXT-1"), ContextInfo: &waE2E.ContextInfo{StanzaID: proto.String("WA-QUOTED")},
	}}})
	if text.Kind != "text" || text.Text != "WA-TEXT-1" || text.ReplyTo != "WA-QUOTED" || text.Chat != "33600000001@s.whatsapp.net" {
		t.Fatalf("text: %+v", text)
	}
	voice := client.normalize(&events.Message{Info: info, Message: &waE2E.Message{AudioMessage: &waE2E.AudioMessage{
		PTT: proto.Bool(true), Seconds: proto.Uint32(3), DirectPath: proto.String("/v/x"), MediaKey: []byte{1},
	}}})
	if voice.Kind != "media" || voice.Attachments[0].Kind != "voice" || voice.Attachments[0].DurationMs != 3000 || voice.Attachments[0].Ref == nil {
		t.Fatalf("voice: %+v", voice)
	}
	sticker := client.normalize(&events.Message{Info: info, Message: &waE2E.Message{StickerMessage: &waE2E.StickerMessage{
		DirectPath: proto.String("/v/s"), MediaKey: []byte{2}, Mimetype: proto.String("image/webp"),
	}}})
	if sticker.Attachments[0].Kind != "sticker" || sticker.Attachments[0].Mime != "image/webp" {
		t.Fatalf("sticker: %+v", sticker)
	}
	reaction := client.normalize(&events.Message{Info: info, Message: &waE2E.Message{ReactionMessage: &waE2E.ReactionMessage{
		Key: &waCommonKey, Text: proto.String("👍"),
	}}})
	if reaction.Kind != "reaction" || reaction.Target != "WA-TARGET" || reaction.Emoji != "👍" {
		t.Fatalf("reaction: %+v", reaction)
	}
	revoke := client.normalize(&events.Message{Info: info, Message: &waE2E.Message{ProtocolMessage: &waE2E.ProtocolMessage{
		Type: waE2E.ProtocolMessage_REVOKE.Enum(), Key: &waCommonKey,
	}}})
	if revoke.Kind != "revoke" || revoke.Target != "WA-TARGET" {
		t.Fatalf("revoke: %+v", revoke)
	}
	edit := client.normalize(&events.Message{Info: info, Message: &waE2E.Message{ProtocolMessage: &waE2E.ProtocolMessage{
		Type: waE2E.ProtocolMessage_MESSAGE_EDIT.Enum(), Key: &waCommonKey, EditedMessage: &waE2E.Message{Conversation: proto.String("WA-EDITED")},
	}}})
	if edit.Kind != "edit" || edit.Text != "WA-EDITED" {
		t.Fatalf("edit: %+v", edit)
	}
	// Key distribution alone, and statuses (stories), are not shown.
	if keys := client.normalize(&events.Message{Info: info, Message: &waE2E.Message{SenderKeyDistributionMessage: &waE2E.SenderKeyDistributionMessage{}}}); keys != nil {
		t.Fatalf("keys: %+v", keys)
	}
	status := info
	status.Chat = types.StatusBroadcastJID
	if story := client.normalize(&events.Message{Info: status, Message: &waE2E.Message{Conversation: proto.String("story")}}); story != nil {
		t.Fatalf("status: %+v", story)
	}
}
