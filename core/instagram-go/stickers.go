package main

import (
	"context"
	"errors"
	"sync"
	"time"

	"go.mau.fi/util/ptr"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

// stickerPack and sticker are the shapes of Instagram's sticker tray for the apps.
type stickerPack struct {
	ID       string    `json:"id"`
	Title    string    `json:"title,omitempty"`
	Icon     string    `json:"icon,omitempty"`
	Stickers []sticker `json:"stickers"`
}

type sticker struct {
	ID      string `json:"id"`
	AltText string `json:"alt_text,omitempty"`
	URL     string `json:"url"`
	Width   int    `json:"width,omitempty"`
	Height  int    `json:"height,omitempty"`
}

// The tray changes rarely; the composer opens it often.
const stickerTrayLifetime = 10 * time.Minute

type stickerCache struct {
	mu        sync.Mutex
	packs     []stickerPack
	fetchedAt time.Time
}

// stickerTray returns the account's sticker packs, as the official composer shows them.
func (c *client) stickerTray(ctx context.Context) (any, error) {
	c.stickers.mu.Lock()
	defer c.stickers.mu.Unlock()
	if c.stickers.packs != nil && time.Since(c.stickers.fetchedAt) < stickerTrayLifetime {
		return map[string]any{"packs": c.stickers.packs}, nil
	}
	messaging, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	response, err := messaging.GetStickerTray(ctx)
	if err != nil {
		return nil, err
	}
	// Section kinds and sizes only: which kinds Messenfeur does not offer yet.
	kinds := map[string]int{}
	for _, edge := range response.Data.Sections.Edges {
		if edge.Node != nil {
			kinds[edge.Node.Type] += len(edge.Node.Stickers.Edges)
		}
	}
	c.log.Info().Interface("sections", kinds).Msg("Sticker tray sections")
	packs := normalizeStickerTray(response)
	c.stickers.packs, c.stickers.fetchedAt = packs, time.Now()
	c.log.Info().Int("packs", len(packs)).Msg("Loaded the sticker tray")
	return map[string]any{"packs": packs}, nil
}

func normalizeStickerTray(response *slidetypes.StickerTrayResponse) []stickerPack {
	packs := []stickerPack{}
	if response == nil {
		return packs
	}
	for _, edge := range response.Data.Sections.Edges {
		section := edge.Node
		// Only Instagram's own packs go through the store sticker mutation; recent, saved and
		// cut-out stickers are other kinds of items.
		if section == nil || section.Type != "FIRST_PARTY_STICKER" {
			continue
		}
		pack := stickerPack{ID: section.ID, Title: section.Title, Icon: section.IconV2.LightSelected, Stickers: []sticker{}}
		for _, item := range section.Stickers.Edges {
			node := item.Node
			if node == nil || node.ID == "" || node.AnimatedInfo == nil || node.AnimatedInfo.WebP == nil || node.AnimatedInfo.WebP.URL == "" {
				continue
			}
			webp := node.AnimatedInfo.WebP
			pack.Stickers = append(pack.Stickers, sticker{ID: node.ID, AltText: node.AltText, URL: webp.URL, Width: webp.Width, Height: webp.Height})
		}
		if len(pack.Stickers) > 0 {
			packs = append(packs, pack)
		}
	}
	return packs
}

// sendSticker sends a sticker from the tray in a thread.
func (c *client) sendSticker(ctx context.Context, threadID, stickerID, otid, replyTo string) (any, error) {
	messaging, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	if threadID == "" || stickerID == "" || otid == "" {
		return nil, withKind(errorInvalid, errors.New("thread, sticker and otid are required"))
	}
	request := &slidetypes.SendStoreStickerRequest{
		Data:     slidetypes.StoreStickerData{StickerID: stickerID},
		SendData: slidetypes.StickerSendData{ThreadID: threadID, OfflineThreadingID: otid},
	}
	if replyTo != "" {
		request.SendData.ReplyToMessageID = ptr.Ptr(replyTo)
	}
	response, err := messaging.SendStoreSticker(ctx, request)
	if err != nil {
		return nil, err
	}
	sent := response.GetMessage()
	c.log.Info().Msg("Sent a sticker")
	return map[string]any{"message_id": sent.MessageID, "timestamp_ms": sent.TimestampMS.UnixMilli()}, nil
}
