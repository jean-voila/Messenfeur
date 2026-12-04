package whatsapp

import (
	"testing"

	"go.mau.fi/whatsmeow/proto/waE2E"
	"google.golang.org/protobuf/proto"
)

// Businesses send their notifications and codes as templates and interactive messages;
// Messenfeur reads their text instead of calling them unsupported.
func TestBusinessMessagesAreReadAsText(t *testing.T) {
	cases := map[string]*waE2E.Message{
		"Your code is 000000\nDo not share it": {InteractiveMessage: &waE2E.InteractiveMessage{
			Body:   &waE2E.InteractiveMessage_Body{Text: proto.String("Your code is 000000")},
			Footer: &waE2E.InteractiveMessage_Footer{Text: proto.String("Do not share it")},
		}},
		"Order shipped": {TemplateMessage: &waE2E.TemplateMessage{
			HydratedTemplate: &waE2E.TemplateMessage_HydratedFourRowTemplate{HydratedContentText: proto.String("Order shipped")},
		}},
		"Template inside": {TemplateMessage: &waE2E.TemplateMessage{
			Format: &waE2E.TemplateMessage_InteractiveMessageTemplate{
				InteractiveMessageTemplate: &waE2E.InteractiveMessage{Body: &waE2E.InteractiveMessage_Body{Text: proto.String("Template inside")}},
			},
		}},
		"Yes": {ButtonsResponseMessage: &waE2E.ButtonsResponseMessage{
			Response: &waE2E.ButtonsResponseMessage_SelectedDisplayText{SelectedDisplayText: "Yes"},
		}},
	}
	for want, message := range cases {
		if got := businessText(message); got != want {
			t.Errorf("businessText = %q, want %q", got, want)
		}
	}
	if got := businessText(&waE2E.Message{}); got != "" {
		t.Errorf("an empty message has no text, got %q", got)
	}
}
