package whatsapp

import (
	"testing"
	"time"

	"github.com/rs/zerolog"
	waBinary "go.mau.fi/whatsmeow/binary"
	"go.mau.fi/whatsmeow/proto/waCommon"
	"google.golang.org/protobuf/proto"
)

var waCommonKey = waCommon.MessageKey{ID: proto.String("WA-TARGET")}

func newTestLogger() zerolog.Logger { return zerolog.Nop() }

func TestPairCodeRefreshIsRecognized(t *testing.T) {
	refresh := &waBinary.Node{Tag: "notification", Attrs: waBinary.Attrs{"type": "link_code_companion_reg"}, Content: []waBinary.Node{
		{Tag: "link_code_companion_reg", Attrs: waBinary.Attrs{"stage": "refresh_code", "force_manual_refresh": "false"}},
	}}
	if !isPairCodeRefresh(refresh) {
		t.Fatal("refresh_code not recognized")
	}
	hello := &waBinary.Node{Tag: "notification", Attrs: waBinary.Attrs{"type": "link_code_companion_reg"}, Content: []waBinary.Node{
		{Tag: "link_code_companion_reg", Attrs: waBinary.Attrs{"stage": "primary_hello"}},
	}}
	if isPairCodeRefresh(hello) {
		t.Fatal("primary_hello taken for a refresh")
	}
	called := make(chan struct{}, 1)
	watcher := (&pairWatcher{onRefresh: func() { called <- struct{}{} }}).Sub("Recv")
	watcher.Debugf("%s", refresh)
	select {
	case <-called:
	case <-time.After(time.Second):
		t.Fatal("the watcher did not ask for a new code")
	}
}

func TestLogsMaskNumbers(t *testing.T) {
	if got := redactNumbers("failed for 33600000001@s.whatsapp.net:12 in 120363000000000001@g.us"); got != "failed for #@s.whatsapp.net:12 in #@g.us" {
		t.Fatalf("redactNumbers = %q", got)
	}
}
