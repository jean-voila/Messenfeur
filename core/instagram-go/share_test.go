package main

import (
	"encoding/json"
	"testing"

	"go.mau.fi/mautrix-meta/pkg/messagix/responses"
)

func TestSharedCarouselKeepsPlayableSlidesAndTheirOrder(t *testing.T) {
	var post responses.Items
	err := json.Unmarshal([]byte(`{
		"user": {"username": "example"},
		"caption": {"text": "A photo and a film"},
		"carousel_media": [
			{"pk": 31, "image_versions2": {"candidates": [{"url": "https://cdn.example/photo", "width": 400, "height": 600}]}},
			{"pk": 32, "media_type": 2, "image_versions2": {"candidates": [{"url": "https://cdn.example/poster"}]}},
			{"id": "33_5", "media_type": 2, "video_versions": [
				{"url": "https://cdn.example/small", "width": 200, "height": 300},
				{"url": "https://cdn.example/film", "width": 400, "height": 600}
			]}
		]
	}`), &post)
	if err != nil {
		t.Fatal(err)
	}
	for _, result := range []*sharedMedia{sharedMediaOf(&post, "33", 0), sharedMediaOf(&post, "", 3)} {
		if result == nil || result.InitialIndex != 1 || len(result.Items) != 2 {
			t.Fatalf("wrong carousel: %+v", result)
		}
		if result.Items[0].Video || result.Items[0].URL != "https://cdn.example/photo" ||
			!result.Items[1].Video || result.Items[1].URL != "https://cdn.example/film" {
			t.Fatalf("wrong slide order or source: %+v", result.Items)
		}
	}
}
