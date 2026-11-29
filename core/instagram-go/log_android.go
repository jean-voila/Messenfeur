//go:build android

package main

/*
#cgo LDFLAGS: -llog
#include <android/log.h>
#include <stdlib.h>

static void mf_ig_log(const char *line) {
    __android_log_write(ANDROID_LOG_INFO, "MessenfeurInstagram", line);
}
*/
import "C"

import (
	"unsafe"

	"github.com/rs/zerolog"
)

type logcatWriter struct{}

func (logcatWriter) Write(line []byte) (int, error) {
	text := C.CString(string(line))
	defer C.free(unsafe.Pointer(text))
	C.mf_ig_log(text)
	return len(line), nil
}

// The connection's progress and errors go to logcat. Info level: no message contents.
func newLogger() zerolog.Logger {
	return zerolog.New(logcatWriter{}).Level(zerolog.InfoLevel).With().Timestamp().Logger()
}
