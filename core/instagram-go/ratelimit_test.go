package main

import (
	"context"
	"errors"
	"testing"
	"time"

	"go.mau.fi/mautrix-meta/pkg/messagix/httpclient"
)

// fakeLimiter runs on a clock that only moves when the limiter sleeps.
func fakeLimiter() (*limiter, *time.Time) {
	now := time.Date(2026, 11, 29, 12, 0, 0, 0, time.UTC)
	l := newLimiter()
	l.now = func() time.Time { return now }
	l.sleep = func(_ context.Context, d time.Duration) error { now = now.Add(d); return nil }
	l.jit = func() float64 { return 0.5 }
	return l, &now
}

func TestInteractiveRequestsAreSpacedWithinWindows(t *testing.T) {
	l, now := fakeLimiter()
	start := *now
	for i := 0; i < 6; i++ {
		if err := l.wait(context.Background(), interactive, 1); err != nil {
			t.Fatal(err)
		}
	}
	if !now.Equal(start) {
		t.Fatalf("the first six requests waited %v", now.Sub(start))
	}
	// The seventh waits for the 10-second window to free a slot.
	if err := l.wait(context.Background(), interactive, 1); err != nil {
		t.Fatal(err)
	}
	if waited := now.Sub(start); waited < 10*time.Second || waited > 11*time.Second {
		t.Fatalf("the seventh request waited %v", waited)
	}
	// Twenty a minute at most: a burst is refused rather than queued for long.
	refused := 0
	for i := 0; i < 40; i++ {
		if errors.Is(l.wait(context.Background(), interactive, 1), errThrottled) {
			refused++
		}
	}
	if refused == 0 {
		t.Fatal("a burst of 47 requests was never refused")
	}
	if got := countSince(l, *now, time.Minute); got > 20 {
		t.Fatalf("%d requests in a minute", got)
	}
}

func TestBackgroundWorkKeepsToItsShare(t *testing.T) {
	l, now := fakeLimiter()
	start := *now
	for i := 0; i < 6; i++ {
		if err := l.wait(context.Background(), background, 1); err != nil {
			t.Fatal(err)
		}
	}
	// Six background requests take at least five irregular gaps of 4 to 10 seconds.
	if waited := now.Sub(start); waited < 5*backgroundGap {
		t.Fatalf("six background requests took %v", waited)
	}
	if got := countSince(l, *now, time.Minute); got > 6 {
		t.Fatalf("%d background requests in a minute", got)
	}
}

func TestSuspicionPausesEverythingAndSurvivesARestart(t *testing.T) {
	l, now := fakeLimiter()
	var paused time.Time
	l.onPause = func(until time.Time, _ string) { paused = until }
	l.observe(httpclient.ErrChallengeRequired)
	if !paused.Equal(now.Add(integrityPause)) {
		t.Fatalf("paused until %v", paused)
	}
	if err := l.wait(context.Background(), interactive, 1); !errors.Is(err, errPaused) {
		t.Fatalf("a paused limiter answered %v", err)
	}
	// The pause is part of the session: a new process keeps it.
	restored, _ := fakeLimiter()
	restored.restore(l.snapshot())
	if err := restored.wait(context.Background(), background, 1); !errors.Is(err, errPaused) {
		t.Fatalf("a restored limiter answered %v", err)
	}
	// Signing in again lifts it.
	restored.clear()
	if err := restored.wait(context.Background(), interactive, 1); err != nil {
		t.Fatal(err)
	}
}

func TestRepeatedRefusalsPauseForAnHour(t *testing.T) {
	l, now := fakeLimiter()
	refusal := errors.New("graphql error at : Your Request Couldn't be Processed")
	l.observe(refusal)
	l.observe(refusal)
	if ok, _ := l.paused(); ok {
		t.Fatal("two refusals paused")
	}
	l.observe(refusal)
	ok, until := l.paused()
	if !ok || !until.Equal(now.Add(refusalPause)) {
		t.Fatalf("paused=%v until %v", ok, until)
	}
	// A network failure is not a refusal.
	l2, _ := fakeLimiter()
	for i := 0; i < 5; i++ {
		l2.observe(context.DeadlineExceeded)
	}
	if ok, _ := l2.paused(); ok {
		t.Fatal("network failures paused")
	}
}

func TestRestartsDoNotResetTheBudget(t *testing.T) {
	l, now := fakeLimiter()
	for i := 0; i < 6; i++ {
		_ = l.wait(context.Background(), interactive, 1)
	}
	restored, restoredNow := fakeLimiter()
	*restoredNow = *now
	restored.restore(l.snapshot())
	start := *restoredNow
	if err := restored.wait(context.Background(), interactive, 3); err != nil {
		t.Fatal(err)
	}
	if restoredNow.Sub(start) < 9*time.Second {
		t.Fatal("a restarted limiter forgot the requests made before")
	}
}

func countSince(l *limiter, now time.Time, span time.Duration) int {
	n := 0
	for _, t := range l.requests {
		if t.After(now.Add(-span)) {
			n++
		}
	}
	return n
}
