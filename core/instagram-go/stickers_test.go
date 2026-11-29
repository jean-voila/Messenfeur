package main

import (
	"encoding/json"
	"testing"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

func TestNormalizeStickerTray(t *testing.T) {
	// Invented values in the shape of the tray query.
	raw := `{"xig_igd_stickers_query":{"sections":{"edges":[
		{"node":{"id":"recent","title":"Recent","type":"RECENT_STICKERS","stickers":{"edges":[
			{"node":{"id":"st-9","animated_info":{"webp":{"url":"https://cdn.example/9.webp"}}}}]}}},
		{"node":{"id":"pack-1","title":"Favourites","type":"FIRST_PARTY_STICKER","icon_v2":{"light_selected":"https://cdn.example/icon.png"},
		 "stickers":{"edges":[
			{"node":{"id":"st-1","alt_text":"Waving cat","animated_info":{"webp":{"url":"https://cdn.example/1.webp","width":256,"height":256}}}},
			{"node":{"id":"st-2","alt_text":"No picture"}}
		 ]}}},
		{"node":{"id":"pack-empty","title":"Empty","type":"FIRST_PARTY_STICKER","stickers":{"edges":[]}}}
	]}}}`
	var response slidetypes.StickerTrayResponse
	if err := json.Unmarshal([]byte(raw), &response); err != nil {
		t.Fatal(err)
	}
	packs := normalizeStickerTray(&response)
	if len(packs) != 1 || packs[0].ID != "pack-1" || packs[0].Icon == "" {
		t.Fatalf("packs = %+v", packs)
	}
	if len(packs[0].Stickers) != 1 || packs[0].Stickers[0].ID != "st-1" || packs[0].Stickers[0].Width != 256 {
		t.Fatalf("stickers = %+v", packs[0].Stickers)
	}
	if got := normalizeStickerTray(nil); got == nil || len(got) != 0 {
		t.Fatalf("nil tray = %+v", got)
	}
}
