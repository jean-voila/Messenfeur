package main

import (
	"testing"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

// Synthetic answers in the shape of Instagram's app API: invented ids, names and links.

func TestParseCatalog(t *testing.T) {
	data := []byte(`{"status":"ok","themes":[
		{"theme_id":1000000000000001,"theme_type":2,"name":"Night Sea","subtitle":"Art by Someone",
		 "gradient_colors":["FF1A2B3C"],"is_deprecated":false,
		 "background_asset":{"background_images":[],"one_thousand_twenty_four":"https://cdn.example.invalid/sea-1024.jpg","two_thousand_forty_eight":"https://cdn.example.invalid/sea-2048.jpg"},
		 "icon_url":"https://cdn.example.invalid/sea-icon.jpg",
		 "alternative_themes":[{"theme_id":1000000000000002,"name":"Night Sea","gradient_colors":["FFE0E8F0"],"is_deprecated":true,
		   "background_asset":{"one_thousand_twenty_four":"https://cdn.example.invalid/sea-light.jpg"},"alternative_themes":[]}]},
		{"theme_id":1000000000000003,"name":"Gradient","gradient_colors":["FFFF0000","#00FF00","bad"]},
		{"theme_id":0,"name":"Broken","gradient_colors":["FF000000"]},
		{"theme_id":1000000000000004,"name":"Empty","gradient_colors":[]}
	]}`)
	themes, err := parseCatalog(data)
	if err != nil {
		t.Fatal(err)
	}
	if len(themes) != 2 {
		t.Fatalf("want 2 themes, got %d", len(themes))
	}
	sea := themes[0]
	if sea.ID != "1000000000000001" || sea.Name != "Night Sea" || sea.Subtitle != "Art by Someone" {
		t.Fatalf("unexpected theme %+v", sea)
	}
	if len(sea.Colors) != 1 || sea.Colors[0] != 0xFF1A2B3C {
		t.Fatalf("unexpected colors %x", sea.Colors)
	}
	if sea.Background["2048"] != "https://cdn.example.invalid/sea-2048.jpg" || sea.Background["1024"] == "" {
		t.Fatalf("unexpected background %v", sea.Background)
	}
	if len(sea.Alternatives) != 1 || sea.Alternatives[0].Colors[0] != 0xFFE0E8F0 || !sea.Alternatives[0].Deprecated {
		t.Fatalf("unexpected alternative %+v", sea.Alternatives)
	}
	gradient := themes[1]
	if len(gradient.Colors) != 2 || gradient.Colors[1] != 0xFF00FF00 || gradient.Background != nil {
		t.Fatalf("unexpected gradient theme %+v", gradient)
	}
}

func TestParseThreadTheme(t *testing.T) {
	id, err := parseThreadTheme([]byte(`{"status":"ok","thread":{"thread_id":"1","theme":{"id":"1000000000000001"},"items":[]}}`))
	if err != nil || id != "1000000000000001" {
		t.Fatalf("got %q, %v", id, err)
	}
	id, err = parseThreadTheme([]byte(`{"thread":{"theme":{"id":1000000000000002}}}`))
	if err != nil || id != "1000000000000002" {
		t.Fatalf("got %q, %v", id, err)
	}
	id, err = parseThreadTheme([]byte(`{"thread":{"theme":null}}`))
	if err != nil || id != "" {
		t.Fatalf("got %q, %v", id, err)
	}
	if _, err = parseThreadTheme([]byte(`{"status":"fail"}`)); err == nil {
		t.Fatal("a thread is required")
	}
}

func TestAdminTextDropsTrailingAction(t *testing.T) {
	theme := []slidetypes.TextFragment{
		{Plaintext: "You changed the theme to Night Sea. "},
		{Plaintext: "Customize chat", LinkFragment: &slidetypes.LinkFragment{URI: "instagram://direct/thread_settings/theme"}},
	}
	if got := adminText(theme); got != "You changed the theme to Night Sea." {
		t.Fatalf("got %q", got)
	}
	people := []slidetypes.TextFragment{
		{Plaintext: "You added "},
		{Plaintext: "Someone", LinkFragment: &slidetypes.LinkFragment{URI: "instagram://user?username=someone.example"}},
	}
	if got := adminText(people); got != "You added Someone" {
		t.Fatalf("got %q", got)
	}
}
