package main

import (
	"context"
	"errors"
	"net/http"
	"net/url"
	"strings"
	"time"

	"go.mau.fi/mautrix-meta/pkg/messagix/responses"
)

type shareTarget struct {
	Kind          string `json:"kind"`
	MediaID       string `json:"media_id"`
	Shortcode     string `json:"shortcode"`
	CarouselChild string `json:"carousel_child"`
	CarouselIndex uint32 `json:"carousel_index"`
}

type sharedMedia struct {
	Author       string            `json:"author"`
	Caption      string            `json:"caption"`
	InitialIndex int               `json:"initial_index"`
	Items        []sharedMediaItem `json:"items"`
}

type sharedMediaItem struct {
	URL   string `json:"url"`
	Video bool   `json:"video"`
}

func instagramLink(u *url.URL) bool {
	return u.Scheme == "https" && u.User == nil &&
		(u.Host == "www.instagram.com" || u.Host == "instagram.com" || u.Host == "m.instagram.com")
}

func redirectShare(ctx context.Context, raw string) (*string, error) {
	ctx, cancel := context.WithTimeout(ctx, 15*time.Second)
	defer cancel()
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, raw, nil)
	if err != nil || !instagramLink(request.URL) {
		return nil, withKind(errorInvalid, errors.New("invalid Instagram share link"))
	}
	// Resolve the share link without the account's cookies, stopping at the canonical URL.
	client := http.Client{CheckRedirect: func(req *http.Request, via []*http.Request) error {
		if len(via) >= 5 || !instagramLink(req.URL) || !strings.HasPrefix(req.URL.Path, "/share/") {
			return http.ErrUseLastResponse
		}
		return nil
	}}
	response, err := client.Do(request)
	if err != nil {
		return nil, withKind(errorNetwork, errors.New("could not resolve the Instagram share link"))
	}
	defer response.Body.Close()
	target, err := response.Location()
	if response.StatusCode < 300 || response.StatusCode >= 400 || err != nil || !instagramLink(target) {
		return nil, nil
	}
	resolved := target.String()
	return &resolved, nil
}

func (c *client) loadShare(ctx context.Context, target shareTarget) (*sharedMedia, error) {
	ctx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	messaging, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	response, err := messaging.FetchMedia(ctx, target.MediaID, target.Shortcode)
	if err != nil || response == nil || len(response.Items) == 0 {
		return nil, err
	}
	return sharedMediaOf(response.Items[0], target.CarouselChild, target.CarouselIndex), nil
}

func sharedMediaOf(item *responses.Items, childID string, childIndex uint32) *sharedMedia {
	if item == nil {
		return nil
	}
	media := &sharedMedia{Author: item.User.Username, Caption: item.Caption.Text}
	slides := item.CarouselMedia
	if len(slides) == 0 {
		slides = []*responses.Items{item}
	}
	for index, slide := range slides {
		if slide == nil {
			continue
		}
		content := sharedMediaItemOf(slide)
		if content.URL == "" {
			continue
		}
		id, _, _ := strings.Cut(slide.ID, "_")
		if (childID != "" && (childID == slide.Pk.String() || childID == id)) ||
			(childID == "" && childIndex == uint32(index+1)) {
			media.InitialIndex = len(media.Items)
		}
		media.Items = append(media.Items, content)
	}
	if len(media.Items) == 0 {
		return nil
	}
	return media
}

func sharedMediaItemOf(item *responses.Items) sharedMediaItem {
	var result sharedMediaItem
	var area int
	for _, video := range item.VideoVersions {
		if strings.HasPrefix(video.URL, "https://") && (result.URL == "" || video.Width*video.Height > area) {
			result = sharedMediaItem{URL: video.URL, Video: true}
			area = video.Width * video.Height
		}
	}
	if result.Video || item.MediaType == 2 {
		return result
	}
	for _, image := range item.ImageVersions2.Candidates {
		if strings.HasPrefix(image.URL, "https://") && (result.URL == "" || image.Width*image.Height > area) {
			result = sharedMediaItem{URL: image.URL}
			area = image.Width * image.Height
		}
	}
	return result
}
