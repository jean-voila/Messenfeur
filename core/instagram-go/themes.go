package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/messagix/types"
	"go.mau.fi/mautrix-meta/pkg/messagix/useragent"
)

// Chat themes live in Instagram's app API, not in the web inbox Messenfeur syncs: the
// catalog is `direct_v2/selectable_themes/`, a thread's theme is in `direct_v2/threads/<id>/`
// and `direct_v2/threads/<id>/set_theme/<theme>/` changes it for everyone in the thread.
// They need the app session of the sign-in, and go through the limiter like every request.

const nativeAPI = "https://i.instagram.com/api/v1/"

// nativeRequest calls Instagram's app API with the account's app session.
func nativeRequest(ctx context.Context, messaging *instameow.Client, method, path string, form url.Values) ([]byte, error) {
	native := messaging.GetInstagramNativeSession()
	if native == nil || native.Authorization == "" {
		return nil, withKind(errorUnsupported, errors.New("this sign-in has no Instagram app session"))
	}
	headers := http.Header{}
	headers.Set("user-agent", useragent.IGAndroidUserAgent)
	headers.Set("x-ig-app-id", useragent.IGAndroidAppID)
	headers.Set("x-ig-capabilities", useragent.IGAndroidCapabilities)
	headers.Set("authorization", native.Authorization)
	headers.Set("ig-u-ds-user-id", native.UserID)
	headers.Set("ig-intended-user-id", native.UserID)
	if native.RUR != "" {
		headers.Set("ig-u-rur", native.RUR)
	}
	if native.WWWClaim != "" {
		headers.Set("x-ig-www-claim", native.WWWClaim)
	}
	headers.Set("x-ig-device-id", native.Device.DeviceID)
	headers.Set("x-ig-family-device-id", native.Device.PhoneID)
	headers.Set("x-ig-android-id", native.Device.AndroidDeviceID)
	if native.Device.MachineID != "" {
		headers.Set("x-mid", native.Device.MachineID)
	}
	headers.Set("accept-language", "en-US")
	var body []byte
	contentType := types.NONE
	if method == http.MethodPost {
		if form == nil {
			form = url.Values{}
		}
		form.Set("_uuid", native.Device.DeviceID)
		body = []byte(form.Encode())
		contentType = types.FORM
	}
	response, data, err := messaging.GetHTTP().MakeRequest(ctx, nativeAPI+path, method, headers, body, contentType)
	if err != nil {
		return nil, err
	}
	if response != nil && response.StatusCode >= 400 {
		return nil, fmt.Errorf("instagram answered %d", response.StatusCode)
	}
	return data, nil
}

// theme is one chat theme as Messenfeur keeps it. Colors are ARGB.
type theme struct {
	ID         string            `json:"id"`
	Name       string            `json:"name"`
	Subtitle   string            `json:"subtitle,omitempty"`
	Colors     []uint32          `json:"colors"`
	Background map[string]string `json:"background,omitempty"`
	Icon       string            `json:"icon,omitempty"`
	Deprecated bool              `json:"deprecated,omitempty"`
	// The same theme for the other appearance (light or dark).
	Alternatives []theme `json:"alternatives,omitempty"`
}

type rawTheme struct {
	ThemeID         json.Number    `json:"theme_id"`
	Name            string         `json:"name"`
	Subtitle        string         `json:"subtitle"`
	GradientColors  []string       `json:"gradient_colors"`
	BackgroundAsset map[string]any `json:"background_asset"`
	IconURL         string         `json:"icon_url"`
	IsDeprecated    bool           `json:"is_deprecated"`
	Alternatives    []rawTheme     `json:"alternative_themes"`
}

// Background sizes Instagram names in words, by height in pixels.
var backgroundSizes = map[string]string{
	"four_hundred_eighty":      "480",
	"seven_hundred_twenty":     "720",
	"one_thousand_twenty_four": "1024",
	"two_thousand_forty_eight": "2048",
}

// parseColor reads Instagram's "AARRGGBB" (or "RRGGBB") hex colors.
func parseColor(text string) (uint32, bool) {
	text = strings.TrimPrefix(strings.TrimSpace(text), "#")
	if len(text) == 6 {
		text = "FF" + text
	}
	if len(text) != 8 {
		return 0, false
	}
	value, err := strconv.ParseUint(text, 16, 32)
	if err != nil {
		return 0, false
	}
	return uint32(value), true
}

func normalizeTheme(raw rawTheme) (theme, bool) {
	id := raw.ThemeID.String()
	if id == "" || id == "0" {
		return theme{}, false
	}
	out := theme{ID: id, Name: raw.Name, Subtitle: raw.Subtitle, Icon: raw.IconURL, Deprecated: raw.IsDeprecated}
	for _, text := range raw.GradientColors {
		if color, ok := parseColor(text); ok {
			out.Colors = append(out.Colors, color)
		}
	}
	for key, size := range backgroundSizes {
		if link, ok := raw.BackgroundAsset[key].(string); ok && strings.HasPrefix(link, "https://") {
			if out.Background == nil {
				out.Background = map[string]string{}
			}
			out.Background[size] = link
		}
	}
	for _, alternative := range raw.Alternatives {
		if normalized, ok := normalizeTheme(alternative); ok {
			normalized.Alternatives = nil
			out.Alternatives = append(out.Alternatives, normalized)
		}
	}
	return out, len(out.Colors) > 0 || out.Background != nil
}

// parseCatalog reads the answer of `direct_v2/selectable_themes/`.
func parseCatalog(data []byte) ([]theme, error) {
	var response struct {
		Themes []rawTheme `json:"themes"`
	}
	decoder := json.NewDecoder(strings.NewReader(string(data)))
	decoder.UseNumber()
	if err := decoder.Decode(&response); err != nil {
		return nil, fmt.Errorf("unexpected theme catalog: %w", err)
	}
	themes := make([]theme, 0, len(response.Themes))
	for _, raw := range response.Themes {
		if normalized, ok := normalizeTheme(raw); ok {
			themes = append(themes, normalized)
		}
	}
	return themes, nil
}

// parseThreadTheme reads the theme id of `direct_v2/threads/<id>/`; empty for none.
func parseThreadTheme(data []byte) (string, error) {
	var response struct {
		Thread *struct {
			Theme *struct {
				ID json.Number `json:"id"`
			} `json:"theme"`
		} `json:"thread"`
	}
	decoder := json.NewDecoder(strings.NewReader(string(data)))
	decoder.UseNumber()
	if err := decoder.Decode(&response); err != nil {
		return "", fmt.Errorf("unexpected thread: %w", err)
	}
	if response.Thread == nil {
		return "", errors.New("unexpected thread: no thread")
	}
	if response.Thread.Theme == nil {
		return "", nil
	}
	return response.Thread.Theme.ID.String(), nil
}

// themeCatalog loads the themes the account may choose from.
func (c *client) themeCatalog(ctx context.Context) (any, error) {
	messaging, err := c.readyClient()
	if err != nil {
		return nil, err
	}
	data, err := nativeRequest(ctx, messaging, http.MethodGet, "direct_v2/selectable_themes/", nil)
	if err != nil {
		return nil, err
	}
	themes, err := parseCatalog(data)
	if err != nil {
		return nil, err
	}
	defaults := 0
	for _, theme := range themes {
		if strings.EqualFold(strings.TrimSpace(theme.Name), "default") {
			defaults++
		}
	}
	c.log.Info().Int("themes", len(themes)).Int("named_default", defaults).Msg("Loaded the theme catalog")
	return map[string]any{"themes": themes}, nil
}

// longThreadID is the id the app API knows a thread by.
func (c *client) longThreadID(threadID string) (string, error) {
	c.threadsMu.Lock()
	ref := c.threads[threadID]
	c.threadsMu.Unlock()
	if ref == nil || ref.ThreadID == "" {
		return "", withKind(errorInvalid, errors.New("this conversation is not loaded yet"))
	}
	return ref.ThreadID, nil
}

// refreshThemeLater reads a thread's theme as background work and reports it: when a
// conversation is opened, or when its admin messages say something changed.
func (c *client) refreshThemeLater(threadID string) {
	c.lock.Lock()
	messaging := c.messaging
	c.lock.Unlock()
	if messaging == nil {
		return
	}
	long, err := c.longThreadID(threadID)
	if err != nil {
		return
	}
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), maxBackgroundWait+time.Minute)
		defer cancel()
		if c.limiter.wait(ctx, background, 1) != nil {
			return
		}
		data, err := nativeRequest(ctx, messaging, http.MethodGet, "direct_v2/threads/"+long+"/?limit=1", nil)
		c.limiter.observe(err)
		if err != nil {
			c.log.Warn().Err(err).Msg("Could not read a thread's theme")
			return
		}
		id, err := parseThreadTheme(data)
		if err != nil {
			c.log.Warn().Err(err).Msg("Could not read a thread's theme")
			return
		}
		c.log.Info().Str("theme", id).Msg("Read a thread's theme")
		c.emitter.emit(map[string]any{"type": "thread_theme", "thread": threadID, "theme": id})
	}()
}

// setTheme changes a thread's theme for everyone in it.
func (c *client) setTheme(ctx context.Context, threadID, themeID string) error {
	messaging, err := c.readyClient()
	if err != nil {
		return err
	}
	if _, err := strconv.ParseUint(themeID, 10, 64); err != nil {
		return withKind(errorInvalid, errors.New("invalid theme"))
	}
	long, err := c.longThreadID(threadID)
	if err != nil {
		return err
	}
	if _, err := nativeRequest(ctx, messaging, http.MethodPost, "direct_v2/threads/"+long+"/set_theme/"+themeID+"/", nil); err != nil {
		return err
	}
	c.emitter.emit(map[string]any{"type": "thread_theme", "thread": threadID, "theme": themeID})
	return nil
}
