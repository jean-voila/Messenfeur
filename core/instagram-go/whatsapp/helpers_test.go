package whatsapp

import (
	"github.com/rs/zerolog"
	"go.mau.fi/whatsmeow/proto/waCommon"
	"google.golang.org/protobuf/proto"
)

var waCommonKey = waCommon.MessageKey{ID: proto.String("WA-TARGET")}

func newTestLogger() zerolog.Logger { return zerolog.Nop() }
