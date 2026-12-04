package main

import (
	"testing"
	"time"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/util/jsontime"
)

func at(ms int64) jsontime.UnixMilliString {
	return jsontime.UnixMilliString{Time: time.UnixMilli(ms)}
}

// A like on the account's message comes as "X reacted to a message": the inbox must not count it
// as unread, or the badge comes back after the conversation was read.
func TestReactionLogsAreNotUnread(t *testing.T) {
	c := &client{}
	info := &slidetypes.ThreadInfo{
		ThreadID: "1",
		SlideMessages: &slidetypes.SlideMessages{Edges: []slidetypes.Node[*slidetypes.Message]{
			{Node: &slidetypes.Message{
				MessageID: "m1", SenderFBID: 2, TimestampMS: at(10),
				Content: slidetypes.MessageContentWrapper{Content: &slidetypes.MessageContentAdminText{IsReactionActionLog: true}},
			}},
		}},
	}
	if unread := c.normalizeThread(info).UnreadCount; unread != 0 {
		t.Fatalf("a reaction log counted as %d unread", unread)
	}
	info.SlideMessages.Edges = append(info.SlideMessages.Edges, slidetypes.Node[*slidetypes.Message]{Node: &slidetypes.Message{
		MessageID: "m2", SenderFBID: 2, TimestampMS: at(20),
		Content: slidetypes.MessageContentWrapper{Content: &slidetypes.MessageContentText{TextBody: "hello"}},
	}})
	if unread := c.normalizeThread(info).UnreadCount; unread != 1 {
		t.Fatalf("a text from the other person counted as %d unread", unread)
	}
}
