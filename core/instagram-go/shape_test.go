package main

import (
	"encoding/json"
	"testing"
)

func TestShapeOfHidesStrings(t *testing.T) {
	var value any
	_ = json.Unmarshal([]byte(`{"text":"secret","x":0.25,"items":[{"url":"https://cdn.example/a"}],"ok":true}`), &value)
	encoded, _ := json.Marshal(shapeOf(value, 0))
	want := `{"items":["1 items",{"url":"string(21)"}],"ok":true,"text":"string(6)","x":0.25}`
	if string(encoded) != want {
		t.Fatalf("shape = %s", encoded)
	}
}
