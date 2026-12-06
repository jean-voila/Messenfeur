package main

import (
	"context"
	"errors"
	"strconv"

	"go.mau.fi/util/ptr"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

type person struct {
	FBID     string `json:"fbid"`
	IGID     string `json:"igid"`
	Username string `json:"username"`
	Name     string `json:"name"`
	Avatar   string `json:"avatar,omitempty"`
	Verified bool   `json:"verified,omitempty"`
}

// searchUsers finds accounts to write to, as the app's new message picker does.
func (c *client) searchUsers(ctx context.Context, query string) (any, error) {
	refs, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	response, err := refs.SearchUsers(ctx, query)
	if err != nil {
		return nil, err
	}
	people := []person{}
	for _, result := range response.Data.Results {
		if result == nil || result.InteropMessagingUserFBID == 0 {
			continue
		}
		people = append(people, person{
			FBID: strconv.FormatInt(result.InteropMessagingUserFBID, 10), IGID: result.PK,
			Username: result.Username, Name: result.FullName, Avatar: result.ProfilePicURL, Verified: result.IsVerified,
		})
	}
	return people, nil
}

// threadWith returns the direct thread with a person, publishing it, or "" when the two
// accounts never wrote to each other.
func (c *client) threadWith(ctx context.Context, fbid string) (any, error) {
	messaging, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	id, err := strconv.ParseInt(fbid, 10, 64)
	if err != nil {
		return nil, withKind(errorInvalid, err)
	}
	ids, err := messaging.FetchThreadID(ctx, id)
	if errors.Is(err, instameow.ErrThreadNotFound) {
		return map[string]any{"thread": ""}, nil
	} else if err != nil {
		return nil, err
	}
	thread, err := c.publishThread(ctx, messaging, ids.ShortID)
	if err != nil {
		return nil, err
	}
	return map[string]any{"thread": thread}, nil
}

// sendToUser starts a direct conversation with a first message, then returns its thread.
func (c *client) sendToUser(ctx context.Context, igid, fbid, text, otid string) (any, error) {
	messaging, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	response, err := messaging.SendMessage(ctx, &slidetypes.SendTextRequest{
		OfflineThreadingID: otid,
		RecipientIGIDs:     []string{igid},
		Text:               slidetypes.SensitiveString{Value: text},
		Mentions:           []slidetypes.InputMention{},
		MentionedUserIDs:   []string{},
		Commands:           []slidetypes.InputCommand{},
		SendAttribution:    ptr.Ptr("direct_thread"),
	})
	if err != nil {
		return nil, err
	}
	sent := response.GetMessage()
	thread, err := c.threadWith(ctx, fbid)
	if err != nil {
		return nil, err
	}
	result := thread.(map[string]any)
	result["message_id"] = sent.MessageID
	result["timestamp_ms"] = sent.TimestampMS.UnixMilli()
	return result, nil
}

// publishThread loads a thread, hands it to the core and returns the id the core knows it by.
func (c *client) publishThread(ctx context.Context, messaging *instameow.Client, threadID string) (string, error) {
	response, err := messaging.GetThread(ctx, slidetypes.MakeGetThreadInfoRequest(threadID))
	if err != nil {
		return "", err
	}
	info := response.ThreadInfo.AsIGDirectThread
	if info == nil {
		return "", withKind(errorInvalid, errors.New("Instagram returned no thread"))
	}
	c.threadsMu.Lock()
	c.threads[info.ID] = &threadRef{ID: info.ID, ThreadID: info.ThreadID, FBID: info.ThreadFBID, Key: info.ThreadKey}
	c.threadsMu.Unlock()
	c.emitter.emit(map[string]any{"type": "threads", "threads": []thread{c.normalizeThread(info)}})
	return info.ID, nil
}

func (c *client) readyClient() (*instameow.Client, error) {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.messaging == nil {
		return nil, withKind(errorNetwork, errors.New("not connected to Instagram"))
	}
	return c.messaging, nil
}
