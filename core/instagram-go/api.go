// Package main builds the Instagram library of Messenfeur: the mautrix-meta implementation
// of Instagram's Android client (instameow), behind a small C interface the Rust core calls.
//
// Every call takes and returns JSON. Calls block; the Rust core runs them on worker threads.
// Events (new messages, read receipts, session updates) are delivered through a callback,
// from Go's own threads.
package main

/*
#include <stdint.h>
#include <stdlib.h>

typedef void (*mf_ig_event_cb)(uintptr_t context, const char *json);

static inline void mf_ig_emit(mf_ig_event_cb cb, uintptr_t context, const char *json) {
    cb(context, json);
}
*/
import "C"

import (
	"encoding/json"

	"github.com/rs/zerolog"
	"runtime/cgo"
	"unsafe"
)

// emitter sends events to the Rust core.
type emitter struct {
	callback C.mf_ig_event_cb
	context  C.uintptr_t
	// capture receives the events instead, in tests.
	capture func(event any)
}

func (e emitter) emit(event any) {
	if e.capture != nil {
		e.capture(event)
		return
	}
	if e.callback == nil {
		return
	}
	data, err := json.Marshal(event)
	if err != nil {
		return
	}
	text := C.CString(string(data))
	defer C.free(unsafe.Pointer(text))
	C.mf_ig_emit(e.callback, e.context, text)
}

// mf_ig_client_new creates a client. config is {"session": <saved session or null>,
// "locale": "fr_FR"}. Events go to callback with context. Returns a handle.
//
//export mf_ig_client_new
func mf_ig_client_new(config *C.char, callback C.mf_ig_event_cb, context C.uintptr_t) C.uintptr_t {
	raw := []byte(C.GoString(config))
	var parsed clientConfig
	var platform struct {
		Session json.RawMessage `json:"session"`
	}
	_ = json.Unmarshal(raw, &platform)
	if err := json.Unmarshal(raw, &parsed); err != nil {
		// A Messenger session does not read as an Instagram one.
		parsed.Session = nil
		var rest struct {
			Locale    string `json:"locale"`
			Platform  string `json:"platform"`
			Directory string `json:"directory"`
		}
		_ = json.Unmarshal(raw, &rest)
		parsed.Locale, parsed.Platform, parsed.Directory = rest.Locale, rest.Platform, rest.Directory
	}
	parsed.RawSession = platform.Session
	events := emitter{callback: callback, context: context}
	var client metaClient
	if parsed.Platform == "messenger" {
		client = newMessengerClient(parsed, events)
	} else {
		client = newClient(parsed, events)
	}
	return C.uintptr_t(cgo.NewHandle(client))
}

// mf_ig_call runs method with JSON params and returns {"ok": result} or
// {"error": {"kind": ..., "message": ...}}. The caller frees the result with mf_ig_free.
//
//export mf_ig_call
func mf_ig_call(handle C.uintptr_t, method *C.char, params *C.char) *C.char {
	client := cgo.Handle(handle).Value().(metaClient)
	name := C.GoString(method)
	result, err := client.call(name, []byte(C.GoString(params)))
	return respond(client, name, result, err)
}

// mf_ig_call_data is mf_ig_call for methods that carry bytes (media to send). The bytes are
// copied before the call returns.
//
//export mf_ig_call_data
func mf_ig_call_data(handle C.uintptr_t, method *C.char, params *C.char, data *C.uint8_t, length C.size_t) *C.char {
	client := cgo.Handle(handle).Value().(metaClient)
	name := C.GoString(method)
	bytes := C.GoBytes(unsafe.Pointer(data), C.int(length))
	result, err := client.callData(name, []byte(C.GoString(params)), bytes)
	return respond(client, name, result, err)
}

// metaClient is an Instagram or a Messenger account.
type metaClient interface {
	call(method string, params []byte) (any, error)
	callData(method string, params, data []byte) (any, error)
	close()
	logger() *zerolog.Logger
}

func respond(client metaClient, name string, result any, err error) *C.char {
	var response any
	if err != nil {
		if name != "login.submit" && name != "share.load" && name != "share.redirect" {
			client.logger().Warn().Str("method", name).Err(err).Msg("Call failed")
		}
		response = map[string]any{"error": describeError(err)}
	} else {
		response = map[string]any{"ok": result}
	}
	data, marshalErr := json.Marshal(response)
	if marshalErr != nil {
		data = []byte(`{"error":{"kind":"internal","message":"response could not be encoded"}}`)
	}
	return C.CString(string(data))
}

// mf_ig_client_free stops the client and releases its handle.
//
//export mf_ig_client_free
func mf_ig_client_free(handle C.uintptr_t) {
	h := cgo.Handle(handle)
	h.Value().(metaClient).close()
	h.Delete()
}

// mf_ig_free releases a string returned by mf_ig_call.
//
//export mf_ig_free
func mf_ig_free(text *C.char) {
	C.free(unsafe.Pointer(text))
}

func main() {}
