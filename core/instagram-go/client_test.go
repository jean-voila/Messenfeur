package main

import (
	"encoding/json"
	"testing"
	"time"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

// instameow calls the event handler synchronously while connecting, when the client holds
// its main lock. The handler must never wait for that lock.
func TestEventsDuringConnectDoNotBlock(t *testing.T) {
	c := newClient(clientConfig{Session: &session{FBID: 1}}, emitter{})
	c.lock.Lock()
	defer c.lock.Unlock()
	done := make(chan struct{})
	go func() {
		_ = c.handleEvent(t.Context(), &slidetypes.ReconnectionStateUpdate{State: json.RawMessage(`{}`)})
		_ = c.handleEvent(t.Context(), &slidetypes.SeqIDUpdate{SeqID: 42, Timestamp: time.Now()})
		_ = c.handleEvent(t.Context(), &slidetypes.Delta{ThreadIGID: "known", Data: &slidetypes.MarkReadEvent{}})
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("event handling blocked on the client lock")
	}
	if got := c.currentSession().SeqID; got != 42 {
		t.Fatalf("sequence id not recorded: %d", got)
	}
}

func TestGeneratedGroupTitles(t *testing.T) {
	people := []participant{{Name: "Ada Example", Username: "ada_example"}, {Name: "Bob Example", Username: "bob_example"}}
	for title, generated := range map[string]bool{
		"Ada Example and Bob Example":        true,
		"Ada Example et Bob Example":         true,
		"Bob Example, Ada Example":           true,
		"Les copains":                       false,
		"Ada Example and Bob Example 🎉 trip": false,
	} {
		if got := isGeneratedTitle(title, people); got != generated {
			t.Errorf("%q: got %v", title, got)
		}
	}
}
