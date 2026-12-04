package main

import (
	"encoding/json"
	"strings"
	"testing"
	"time"

	"go.mau.fi/mautrix-meta/pkg/messagix/table"
	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/proto/waCommon"
	"go.mau.fi/whatsmeow/proto/waConsumerApplication"
	"go.mau.fi/whatsmeow/proto/waMediaTransport"
	waTypes "go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	"google.golang.org/protobuf/proto"
)

// Test vectors are synthetic: made-up ids and names.
const (
	ownFBID   = 1000
	otherFBID = 2000
	thirdFBID = 3000
	groupKey  = 9000
)

func testMessenger(t *testing.T) (*messengerClient, *[]map[string]any) {
	t.Helper()
	var got []map[string]any
	capture := func(event any) {
		data, err := json.Marshal(event)
		if err != nil {
			t.Fatalf("event does not encode: %v", err)
		}
		var decoded map[string]any
		_ = json.Unmarshal(data, &decoded)
		got = append(got, decoded)
	}
	session, _ := json.Marshal(messengerSession{Platform: "messenger", FBID: ownFBID})
	c := newMessengerClient(clientConfig{Platform: "messenger", RawSession: session}, emitter{capture: capture})
	return c, &got
}

func eventsOfType(list []map[string]any, kind string) []map[string]any {
	var result []map[string]any
	for _, event := range list {
		if event["type"] == kind {
			result = append(result, event)
		}
	}
	return result
}

func TestMessengerSessionKeepsItsPlatformAndID(t *testing.T) {
	c, _ := testMessenger(t)
	if c.ownFBID() != ownFBID {
		t.Fatalf("own id: %d", c.ownFBID())
	}
	data, _ := json.Marshal(c.session)
	if !strings.Contains(string(data), `"platform":"messenger"`) || !strings.Contains(string(data), `"fbid":"1000"`) {
		t.Fatalf("session JSON: %s", data)
	}
}

func TestMessengerInboxPageBecomesThreadsThenMessages(t *testing.T) {
	c, got := testMessenger(t)
	c.applyTable(&table.LSTable{
		LSDeleteThenInsertContact: []*table.LSDeleteThenInsertContact{
			{Id: otherFBID, Name: "Ada Example", ProfilePictureUrl: "https://example.invalid/ada.jpg"},
			{Id: thirdFBID, Name: "Bob Example"},
		},
		LSDeleteThenInsertThread: []*table.LSDeleteThenInsertThread{
			{ThreadKey: otherFBID, ThreadType: table.ONE_TO_ONE, LastActivityTimestampMs: 2_000, LastReadWatermarkTimestampMs: 1_000, UnreadMessageCount: 1},
			{ThreadKey: groupKey, ThreadType: table.GROUP_THREAD, ThreadName: "Synthetic group", LastActivityTimestampMs: 1_500},
			{ThreadKey: 4000, ThreadType: table.ONE_TO_ONE, FolderName: "spam"},
		},
		LSAddParticipantIdToGroupThread: []*table.LSAddParticipantIdToGroupThread{
			{ThreadKey: groupKey, ContactId: ownFBID},
			{ThreadKey: groupKey, ContactId: otherFBID, ReadWatermarkTimestampMs: 1_400},
			{ThreadKey: groupKey, ContactId: thirdFBID, Nickname: "Bobby"},
		},
		LSInsertMessage: []*table.LSInsertMessage{
			{ThreadKey: otherFBID, MessageId: "mid.1", OfflineThreadingId: "11", SenderId: otherFBID, TimestampMs: 2_000, Text: "MS-TEST-1"},
			{ThreadKey: groupKey, MessageId: "mid.2", SenderId: ownFBID, TimestampMs: 1_500, Text: "MS-TEST-2"},
		},
	}, false)

	if (*got)[0]["type"] != "threads" {
		t.Fatalf("threads must come first: %v", (*got)[0]["type"])
	}
	threads := (*got)[0]["threads"].([]any)
	if len(threads) != 2 {
		t.Fatalf("spam must stay out: %d threads", len(threads))
	}
	direct := threads[0].(map[string]any)
	if direct["id"] != "2000" || direct["title"] != "Ada Example" || direct["is_group"] != false || direct["unread_count"] != 1.0 {
		t.Fatalf("direct thread: %v", direct)
	}
	if people := direct["participants"].([]any); len(people) != 1 || people[0].(map[string]any)["avatar"] != "https://example.invalid/ada.jpg" {
		t.Fatalf("direct participants: %v", people)
	}
	group := threads[1].(map[string]any)
	if group["title"] != "Synthetic group" || group["is_group"] != true {
		t.Fatalf("group: %v", group)
	}
	people := group["participants"].([]any)
	if len(people) != 2 || people[1].(map[string]any)["name"] != "Bobby" {
		t.Fatalf("group members leave the account out and use nicknames: %v", people)
	}
	if group["read_watermarks"].(map[string]any)["2000"] != 1400.0 {
		t.Fatalf("watermarks: %v", group["read_watermarks"])
	}

	batches := eventsOfType(*got, "messages")
	if len(batches) != 2 {
		t.Fatalf("message batches: %d", len(batches))
	}
	for _, batch := range batches {
		message := batch["messages"].([]any)[0].(map[string]any)
		switch batch["thread"] {
		case "2000":
			if message["text"] != "MS-TEST-1" || message["from_me"] != false || message["otid"] != "11" {
				t.Fatalf("incoming: %v", message)
			}
		case "9000":
			if message["from_me"] != true {
				t.Fatalf("own message: %v", message)
			}
		default:
			t.Fatalf("unexpected thread %v", batch["thread"])
		}
		if batch["unread"] != false {
			t.Fatalf("a page read at connection is not new: %v", batch)
		}
	}
}

func TestMessengerLiveUpdates(t *testing.T) {
	c, got := testMessenger(t)
	c.applyTable(&table.LSTable{LSDeleteThenInsertThread: []*table.LSDeleteThenInsertThread{{ThreadKey: otherFBID, ThreadType: table.ONE_TO_ONE}}}, false)
	*got = nil
	c.applyTable(&table.LSTable{
		LSInsertMessage:         []*table.LSInsertMessage{{ThreadKey: otherFBID, MessageId: "mid.3", SenderId: otherFBID, TimestampMs: 3_000, Text: "MS-TEST-3"}},
		LSUpsertReaction:        []*table.LSUpsertReaction{{ThreadKey: otherFBID, MessageId: "mid.3", ActorId: ownFBID, Reaction: "👍"}},
		LSEditMessage:           []*table.LSEditMessage{{MessageID: "mid.3", Text: "MS-TEST-3 edited"}},
		LSUpdateReadReceipt:     []*table.LSUpdateReadReceipt{{ThreadKey: otherFBID, ContactId: otherFBID, ReadWatermarkTimestampMs: 3_000}},
		LSUpdateTypingIndicator: []*table.LSUpdateTypingIndicator{{ThreadKey: otherFBID, SenderId: otherFBID, IsTyping: true}, {ThreadKey: otherFBID, SenderId: ownFBID, IsTyping: true}},
		LSMarkThreadReadV2:      []*table.LSMarkThreadReadV2{{ThreadKey: otherFBID, LastReadWatermarkTimestampMs: 3_000}},
		LSDeleteMessage:         []*table.LSDeleteMessage{{ThreadKey: otherFBID, MessageId: "mid.0"}},
	}, true)

	order := []string{}
	for _, event := range *got {
		order = append(order, event["type"].(string))
	}
	if order[0] != "messages" {
		t.Fatalf("messages before what refers to them: %v", order)
	}
	if batch := eventsOfType(*got, "messages")[0]; batch["unread"] != true {
		t.Fatalf("a live message is new: %v", batch)
	}
	if typing := eventsOfType(*got, "typing"); len(typing) != 1 || typing[0]["sender"] != "2000" || typing[0]["active"] != true {
		t.Fatalf("typing (own typing left out): %v", typing)
	}
	if receipt := eventsOfType(*got, "read_receipt"); len(receipt) != 1 || receipt[0]["participant"] != "2000" {
		t.Fatalf("seen: %v", receipt)
	}
	for _, kind := range []string{"reaction", "message_edited", "thread_read", "message_deleted"} {
		if len(eventsOfType(*got, kind)) != 1 {
			t.Fatalf("missing %s in %v", kind, order)
		}
	}
}

func TestMessengerEncryptedGroupUsesItsWhatsAppID(t *testing.T) {
	c, got := testMessenger(t)
	c.applyTable(&table.LSTable{
		LSVerifyHybridThreadExists: []*table.LSVerifyHybridThreadExists{{ThreadKey: groupKey, ThreadJID: 120363000, ThreadType: table.ENCRYPTED_OVER_WA_GROUP}},
		LSUpdateOrInsertThread:     []*table.LSUpdateOrInsertThread{{ThreadKey: groupKey, ThreadType: table.ENCRYPTED_OVER_WA_GROUP, ThreadName: "Encrypted group"}},
	}, false)
	threads := eventsOfType(*got, "threads")[0]["threads"].([]any)
	if len(threads) != 1 || threads[0].(map[string]any)["id"] != "120363000" {
		t.Fatalf("encrypted group id: %v", threads)
	}
	thread, err := c.target("120363000")
	if err != nil || thread.chat.Server != waTypes.GroupServer {
		t.Fatalf("send target: %+v %v", thread, err)
	}
}

func TestLightspeedAttachmentsAndShares(t *testing.T) {
	message := &table.WrappedMessage{
		LSInsertMessage: &table.LSInsertMessage{MessageId: "mid.4", SenderId: otherFBID, TimestampMs: 4_000, Text: "look"},
		Attachments: []*table.LSInsertAttachment{
			{AttachmentType: table.AttachmentTypeImage, PreviewUrl: "https://example.invalid/p.jpg", PreviewWidth: 640, PreviewHeight: 480},
			{AttachmentType: table.AttachmentTypeVideo, PlayableUrl: "https://example.invalid/v.mp4", PreviewUrl: "https://example.invalid/v.jpg", PreviewUrlMimeType: "image/jpeg"},
			{AttachmentType: table.AttachmentTypeAudio, PlayableUrl: "https://example.invalid/a.mp4", PlayableDurationMs: 3_000},
		},
		XMAAttachments: []*table.WrappedXMA{{LSInsertXmaAttachment: &table.LSInsertXmaAttachment{TitleText: "A page", ActionUrl: "https://example.invalid/page"}}},
	}
	normalized, ok := normalizeLightspeed(message, ownFBID)
	if !ok || len(normalized.Attachments) != 3 {
		t.Fatalf("attachments: %+v", normalized)
	}
	if normalized.Attachments[1].Kind != "video" || normalized.Attachments[1].MimeType != "video/mp4" || normalized.Attachments[1].PreviewURL == "" {
		t.Fatalf("video keeps its preview and a video type: %+v", normalized.Attachments[1])
	}
	if normalized.Attachments[2].Kind != "voice" || normalized.Attachments[2].DurationMS != 3_000 {
		t.Fatalf("voice: %+v", normalized.Attachments[2])
	}
	if normalized.Text != "look\nA page\nhttps://example.invalid/page" {
		t.Fatalf("shared link text: %q", normalized.Text)
	}
	if _, ok := normalizeLightspeed(&table.WrappedMessage{LSInsertMessage: &table.LSInsertMessage{MessageId: "mid.5", IsUnsent: true}}, ownFBID); ok {
		t.Fatal("unsent messages are left out")
	}
}

func TestMessengerMediaReferenceRoundTrip(t *testing.T) {
	integral := &waMediaTransport.WAMediaTransport_Integral{
		FileSHA256: []byte{1, 2}, MediaKey: []byte{3, 4}, FileEncSHA256: []byte{5, 6}, DirectPath: proto.String("/v/t62/synthetic"),
	}
	ref := encodeMediaReference(whatsmeow.MediaImage, "image/jpeg", integral)
	if !strings.HasPrefix(ref, messengerMediaPrefix) {
		t.Fatalf("prefix: %s", ref)
	}
	if encodeMediaReference(whatsmeow.MediaImage, "image/jpeg", &waMediaTransport.WAMediaTransport_Integral{}) != "" {
		t.Fatal("media without a path has no reference")
	}
}

func TestMessengerEncryptedMessages(t *testing.T) {
	c, got := testMessenger(t)
	chat := waTypes.JID{User: "2000", Server: waTypes.MessengerServer}
	info := waTypes.MessageInfo{
		MessageSource: waTypes.MessageSource{Chat: chat, Sender: waTypes.JID{User: "2000", Device: 3, Server: waTypes.MessengerServer}},
		ID:            "E2EE-1", Timestamp: time.UnixMilli(5_000),
	}
	text := func(content *waConsumerApplication.ConsumerApplication_Content) *events.FBMessage {
		return &events.FBMessage{Info: info, Message: &waConsumerApplication.ConsumerApplication{
			Payload: &waConsumerApplication.ConsumerApplication_Payload{Payload: &waConsumerApplication.ConsumerApplication_Payload_Content{Content: content}},
		}}
	}
	c.handleE2EE(text(&waConsumerApplication.ConsumerApplication_Content{Content: &waConsumerApplication.ConsumerApplication_Content_MessageText{
		MessageText: &waCommon.MessageText{Text: proto.String("MS-TEST-E2EE")},
	}}))
	c.handleE2EE(text(&waConsumerApplication.ConsumerApplication_Content{Content: &waConsumerApplication.ConsumerApplication_Content_ReactionMessage{
		ReactionMessage: &waConsumerApplication.ConsumerApplication_ReactionMessage{Key: &waCommon.MessageKey{ID: proto.String("E2EE-0")}, Text: proto.String("❤️")},
	}}))
	c.handleE2EE(&events.ChatPresence{MessageSource: info.MessageSource, State: waTypes.ChatPresenceComposing})
	c.handleE2EE(&events.Receipt{MessageSource: info.MessageSource, Type: waTypes.ReceiptTypeRead, Timestamp: time.UnixMilli(6_000)})

	messages := eventsOfType(*got, "messages")
	if len(messages) != 1 || messages[0]["thread"] != "2000" || messages[0]["unread"] != true {
		t.Fatalf("encrypted text: %v", messages)
	}
	if message := messages[0]["messages"].([]any)[0].(map[string]any); message["text"] != "MS-TEST-E2EE" || message["sender"] != "2000" {
		t.Fatalf("encrypted text: %v", message)
	}
	if reaction := eventsOfType(*got, "reaction"); len(reaction) != 1 || reaction[0]["message_id"] != "E2EE-0" {
		t.Fatalf("encrypted reaction: %v", reaction)
	}
	if typing := eventsOfType(*got, "typing"); len(typing) != 1 || typing[0]["active"] != true {
		t.Fatalf("encrypted typing: %v", typing)
	}
	if receipt := eventsOfType(*got, "read_receipt"); len(receipt) != 1 || receipt[0]["timestamp_ms"] != 6000.0 {
		t.Fatalf("encrypted seen: %v", receipt)
	}
	if sender := c.senderOf("E2EE-1", target{}); sender.User != "2000" || sender.Device != 0 {
		t.Fatalf("the sender of a message is remembered without its device: %v", sender)
	}
}
