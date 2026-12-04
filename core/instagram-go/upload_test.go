package main

import (
	"strings"
	"testing"
)

func TestUploadNamesArePlainASCII(t *testing.T) {
	cases := map[[2]string]string{
		{"Capture d’écran à 10.12.jpg", "image/jpeg"}: "Capturedcran1012.jpg",
		{"IMG_2026-12-03.heic", "image/jpeg"}:          "IMG_2026-12-03.jpg",
		{"clip.mov", "video/quicktime"}:                "clip.mp4",
	}
	for input, want := range cases {
		if got := uploadName(input[0], input[1]); got != want {
			t.Errorf("uploadName(%q) = %q, want %q", input[0], got, want)
		}
	}
	if got := uploadName("été", "image/png"); !strings.HasPrefix(got, "t") || !strings.HasSuffix(got, ".png") {
		t.Errorf("non-ASCII letters are dropped, got %q", got)
	}
	if got := uploadName("", "image/jpeg"); !strings.HasPrefix(got, "media_") {
		t.Errorf("an empty name gets one, got %q", got)
	}
}
