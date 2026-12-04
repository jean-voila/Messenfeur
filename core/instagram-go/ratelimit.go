package main

import (
	"context"
	"errors"
	"math/rand/v2"
	"strings"
	"sync"
	"time"

	"go.mau.fi/mautrix-meta/pkg/messagix/httpclient"
)

// The limiter keeps Messenfeur's requests to Instagram within what a person using the app
// would send. Every request the wrapper makes goes through it; it refuses rather than queue
// without end, and it remembers its history across restarts (it is part of the session), so
// restarting the app does not reset it.
//
// Two priorities share the budget. What the person does (send, open a conversation, scroll)
// is interactive and may use all of it; what Messenfeur does on its own (previews, a new
// conversation's details) is background work, which keeps to a small share, spaced out
// irregularly, and stops first.

type priority int

const (
	interactive priority = iota
	background
)

// window is "at most count requests in span".
type window struct {
	span  time.Duration
	count int
}

var (
	interactiveWindows = []window{{10 * time.Second, 6}, {time.Minute, 20}, {time.Hour, 200}}
	backgroundWindows  = []window{{10 * time.Second, 2}, {time.Minute, 6}, {time.Hour, 60}}
)

const (
	// The longest a person waits for a free slot before being told to try again.
	maxInteractiveWait = 15 * time.Second
	// Background work waits longer, then gives up until the next occasion.
	maxBackgroundWait = 5 * time.Minute
	// Background requests are at least this far apart, plus a random part.
	backgroundGap    = 4 * time.Second
	backgroundJitter = 6 * time.Second
	// Instagram refused in a way that signals suspicion: everything stops this long.
	integrityPause = 6 * time.Hour
	// Repeated plain refusals in a short time: everything stops this long.
	refusalPause  = time.Hour
	refusalWindow = 10 * time.Minute
	refusalLimit  = 3
)

var (
	errThrottled = withKind(errorThrottled, errors.New("Messenfeur is spacing out its requests to Instagram; try again in a moment"))
	errPaused    = withKind(errorThrottled, errors.New("Messenfeur paused its requests to Instagram after Instagram refused some; it resumes later"))
)

// limiterState is what the session keeps of the limiter.
type limiterState struct {
	// Times of the requests of the last hour, in milliseconds.
	Requests []int64 `json:"requests,omitempty"`
	// Times of recent refusals, in milliseconds.
	Refusals    []int64 `json:"refusals,omitempty"`
	PausedUntil int64   `json:"paused_until_ms,omitempty"`
}

type limiter struct {
	mu             sync.Mutex
	requests       []time.Time
	refusals       []time.Time
	pausedUntil    time.Time
	lastBackground time.Time

	now   func() time.Time
	sleep func(context.Context, time.Duration) error
	jit   func() float64
	// Called when a pause starts, to log it and save the session.
	onPause func(until time.Time, reason string)
}

func newLimiter() *limiter {
	return &limiter{
		now: time.Now,
		sleep: func(ctx context.Context, d time.Duration) error {
			select {
			case <-time.After(d):
				return nil
			case <-ctx.Done():
				return ctx.Err()
			}
		},
		jit: rand.Float64,
	}
}

// wait blocks until a request of this priority (counting cost requests) may go, or fails.
func (l *limiter) wait(ctx context.Context, p priority, cost int) error {
	if cost < 1 {
		cost = 1
	}
	deadline := maxInteractiveWait
	if p == background {
		deadline = maxBackgroundWait
	}
	start := l.now()
	for {
		l.mu.Lock()
		now := l.now()
		if now.Before(l.pausedUntil) {
			l.mu.Unlock()
			return errPaused
		}
		delay := l.delayLocked(p, cost, now)
		if delay <= 0 {
			for i := 0; i < cost; i++ {
				l.requests = append(l.requests, now)
			}
			if p == background {
				l.lastBackground = now
			}
			l.mu.Unlock()
			return nil
		}
		l.mu.Unlock()
		if now.Add(delay).Sub(start) > deadline {
			return errThrottled
		}
		if err := l.sleep(ctx, delay); err != nil {
			return err
		}
	}
}

// try takes a slot only if one is free now: for signals that are worthless late (typing).
func (l *limiter) try(p priority, cost int) bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	now := l.now()
	if now.Before(l.pausedUntil) || l.delayLocked(p, cost, now) > 0 {
		return false
	}
	for i := 0; i < cost; i++ {
		l.requests = append(l.requests, now)
	}
	if p == background {
		l.lastBackground = now
	}
	return true
}

// record counts requests made without waiting (signing in, signing out).
func (l *limiter) record(cost int) {
	l.mu.Lock()
	defer l.mu.Unlock()
	now := l.now()
	for i := 0; i < cost; i++ {
		l.requests = append(l.requests, now)
	}
}

func (l *limiter) delayLocked(p priority, cost int, now time.Time) time.Duration {
	l.requests = trim(l.requests, now.Add(-time.Hour))
	windows := interactiveWindows
	if p == background {
		windows = backgroundWindows
	}
	var delay time.Duration
	for _, w := range windows {
		// Requests of every priority count against both budgets, so background work
		// leaves room for the person.
		since := now.Add(-w.span)
		inWindow := 0
		for _, t := range l.requests {
			if t.After(since) {
				inWindow++
			}
		}
		if over := inWindow + cost - w.count; over > 0 {
			if cost > w.count {
				over = inWindow // a large cost waits for an empty window
			}
			// The window frees up when its oldest requests leave it.
			index := len(l.requests) - inWindow + over - 1
			if index >= 0 && index < len(l.requests) {
				delay = max(delay, l.requests[index].Add(w.span).Sub(now)+time.Millisecond)
			}
		}
	}
	if p == background && !l.lastBackground.IsZero() {
		gap := backgroundGap + time.Duration(l.jit()*float64(backgroundJitter))
		delay = max(delay, l.lastBackground.Add(gap).Sub(now))
	}
	return delay
}

// observe looks at a request's error: some refusals pause everything.
func (l *limiter) observe(err error) {
	if err == nil || errors.Is(err, errThrottled) || errors.Is(err, errPaused) || errors.Is(err, context.Canceled) {
		return
	}
	l.mu.Lock()
	now := l.now()
	var reason string
	var pause time.Duration
	switch {
	case isIntegrityRefusal(err):
		reason, pause = "Instagram refused a request as suspicious", integrityPause
	case isPlainRefusal(err):
		l.refusals = append(trim(l.refusals, now.Add(-refusalWindow)), now)
		if len(l.refusals) >= refusalLimit {
			reason, pause = "Instagram refused several requests in a row", refusalPause
			l.refusals = nil
		}
	}
	var until time.Time
	if pause > 0 && now.Add(pause).After(l.pausedUntil) {
		l.pausedUntil = now.Add(pause)
		until = l.pausedUntil
	}
	onPause := l.onPause
	l.mu.Unlock()
	if !until.IsZero() && onPause != nil {
		onPause(until, reason)
	}
}

// isIntegrityRefusal: Instagram asks for a check, limits the account, or ends the session.
func isIntegrityRefusal(err error) bool {
	if errors.Is(err, httpclient.ErrChallengeRequired) || errors.Is(err, httpclient.ErrCheckpointRequired) ||
		errors.Is(err, httpclient.ErrRateLimited) || errors.Is(err, httpclient.ErrAccountSuspended) ||
		errors.Is(err, httpclient.ErrTokenInvalidated) {
		return true
	}
	text := strings.ToLower(err.Error())
	for _, sign := range []string{"feedback_required", "checkpoint", "challenge", "spam", "rate limit", "please wait a few minutes", "too many requests", "automated"} {
		if strings.Contains(text, sign) {
			return true
		}
	}
	return false
}

// isPlainRefusal: the service answered but would not do it (not a network failure).
func isPlainRefusal(err error) bool {
	text := strings.ToLower(err.Error())
	return strings.Contains(text, "graphql error") || strings.Contains(text, "couldn't be processed") || strings.Contains(text, "unexpected response status")
}

func (l *limiter) snapshot() *limiterState {
	l.mu.Lock()
	defer l.mu.Unlock()
	now := l.now()
	state := &limiterState{}
	for _, t := range trim(l.requests, now.Add(-time.Hour)) {
		state.Requests = append(state.Requests, t.UnixMilli())
	}
	for _, t := range trim(l.refusals, now.Add(-refusalWindow)) {
		state.Refusals = append(state.Refusals, t.UnixMilli())
	}
	if l.pausedUntil.After(now) {
		state.PausedUntil = l.pausedUntil.UnixMilli()
	}
	return state
}

func (l *limiter) restore(state *limiterState) {
	if state == nil {
		return
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	now := l.now()
	for _, ms := range state.Requests {
		// A clock moved backwards must not make old requests count forever.
		if t := time.UnixMilli(ms); !t.After(now) {
			l.requests = append(l.requests, t)
		}
	}
	for _, ms := range state.Refusals {
		if t := time.UnixMilli(ms); !t.After(now) {
			l.refusals = append(l.refusals, t)
		}
	}
	if until := time.UnixMilli(state.PausedUntil); state.PausedUntil > 0 && until.After(now) && until.Sub(now) <= integrityPause {
		l.pausedUntil = until
	}
}

// clear forgets refusals and pauses: after the person signs in again.
func (l *limiter) clear() {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.refusals = nil
	l.pausedUntil = time.Time{}
}

func (l *limiter) paused() (bool, time.Time) {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.now().Before(l.pausedUntil), l.pausedUntil
}

// trim drops the times before since; times are in order.
func trim(times []time.Time, since time.Time) []time.Time {
	first := 0
	for first < len(times) && !times[first].After(since) {
		first++
	}
	return append(times[:0:0], times[first:]...)
}
