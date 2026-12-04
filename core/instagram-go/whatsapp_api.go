package main

// WhatsApp shares this library with Instagram: a process can hold only one Go runtime.

/*
#include <stdint.h>
#include <stdlib.h>

typedef void (*mf_wa_event_cb)(uintptr_t context, const char *json);

static inline void mf_wa_emit(mf_wa_event_cb cb, uintptr_t context, const char *json) {
    cb(context, json);
}
*/
import "C"

import (
	"encoding/json"
	"runtime/cgo"
	"unsafe"

	"fr.messenfeur/instagram/whatsapp"
)

// mf_wa_client_new opens a WhatsApp client on its encrypted store. config is
// {"store": <path>, "key": <64 hex digits>}. Returns 0 and writes nothing when the store
// cannot be opened; the error is in *error (free it with mf_wa_free).
//
//export mf_wa_client_new
func mf_wa_client_new(config *C.char, callback C.mf_wa_event_cb, context C.uintptr_t, failure **C.char) C.uintptr_t {
	var parsed whatsapp.Config
	_ = json.Unmarshal([]byte(C.GoString(config)), &parsed)
	emit := func(event any) {
		if callback == nil {
			return
		}
		data, err := json.Marshal(event)
		if err != nil {
			return
		}
		text := C.CString(string(data))
		defer C.free(unsafe.Pointer(text))
		C.mf_wa_emit(callback, context, text)
	}
	client, err := whatsapp.New(parsed, emit, newLogger())
	if err != nil {
		data, _ := json.Marshal(whatsapp.Describe(err))
		*failure = C.CString(string(data))
		return 0
	}
	return C.uintptr_t(cgo.NewHandle(client))
}

// mf_wa_call runs a method; mf_wa_call_data one that carries bytes. They return
// {"ok": result} or {"error": {"kind", "message"}}, freed with mf_wa_free.
//
//export mf_wa_call
func mf_wa_call(handle C.uintptr_t, method *C.char, params *C.char) *C.char {
	client := cgo.Handle(handle).Value().(*whatsapp.Client)
	result, err := client.Call(C.GoString(method), []byte(C.GoString(params)))
	return waRespond(result, err)
}

//export mf_wa_call_data
func mf_wa_call_data(handle C.uintptr_t, method *C.char, params *C.char, data *C.uint8_t, length C.size_t) *C.char {
	client := cgo.Handle(handle).Value().(*whatsapp.Client)
	bytes := C.GoBytes(unsafe.Pointer(data), C.int(length))
	result, err := client.CallData(C.GoString(method), []byte(C.GoString(params)), bytes)
	return waRespond(result, err)
}

func waRespond(result any, err error) *C.char {
	var response any
	if err != nil {
		response = map[string]any{"error": whatsapp.Describe(err)}
	} else {
		response = map[string]any{"ok": result}
	}
	data, marshalErr := json.Marshal(response)
	if marshalErr != nil {
		data = []byte(`{"error":{"kind":"internal","message":"response could not be encoded"}}`)
	}
	return C.CString(string(data))
}

//export mf_wa_client_free
func mf_wa_client_free(handle C.uintptr_t) {
	h := cgo.Handle(handle)
	h.Value().(*whatsapp.Client).Close()
	h.Delete()
}

//export mf_wa_free
func mf_wa_free(text *C.char) {
	C.free(unsafe.Pointer(text))
}
