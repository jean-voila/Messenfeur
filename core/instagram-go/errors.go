package main

import (
	"context"
	"errors"

	"go.mau.fi/mautrix-meta/pkg/messagix/httpclient"
)

// Error kinds the Rust core understands.
const (
	errorSessionEnded = "session_ended"
	errorCheckpoint   = "checkpoint"
	errorLimited      = "limited"
	errorSuspended    = "suspended"
	errorNetwork      = "network"
	errorInvalid      = "invalid"
	errorUnsupported  = "unsupported"
	errorInternal     = "internal"
	// Messenfeur's own limiter held the request back; nothing reached Instagram.
	errorThrottled = "throttled"
)

type kindError struct {
	kind string
	err  error
}

func (e kindError) Error() string { return e.err.Error() }
func (e kindError) Unwrap() error { return e.err }

func withKind(kind string, err error) error { return kindError{kind: kind, err: err} }

func describeError(err error) map[string]any {
	kind := errorInternal
	var typed kindError
	switch {
	case errors.As(err, &typed):
		kind = typed.kind
	case errors.Is(err, httpclient.ErrTokenInvalidated):
		kind = errorSessionEnded
	case errors.Is(err, httpclient.ErrChallengeRequired), errors.Is(err, httpclient.ErrCheckpointRequired),
		errors.Is(err, httpclient.ErrConsentRequired):
		kind = errorCheckpoint
	case errors.Is(err, httpclient.ErrRateLimited):
		kind = errorLimited
	case errors.Is(err, httpclient.ErrAccountSuspended):
		kind = errorSuspended
	case errors.Is(err, httpclient.ErrRequestFailed), errors.Is(err, context.DeadlineExceeded):
		kind = errorNetwork
	}
	result := map[string]any{"kind": kind, "message": err.Error()}
	if url := httpclient.GetErrorRedirectURL(err); url != "" {
		result["url"] = url
	}
	return result
}
