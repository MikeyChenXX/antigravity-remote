package main

import (
	"sync"
	"time"

	"golang.org/x/time/rate"
)

// Limiter tracks per-IP consecutive auth failures with exponential backoff.
type Limiter struct {
	mu          sync.Mutex
	maxFailures int
	window      time.Duration
	entries     map[string]*failEntry
}

type failEntry struct {
	count      int
	firstAt    time.Time
	blockedTil time.Time
}

func NewLimiter(maxFailures int, window time.Duration) *Limiter {
	return &Limiter{
		maxFailures: maxFailures,
		window:      window,
		entries:     make(map[string]*failEntry),
	}
}

func (l *Limiter) Allow(ip string) (bool, time.Duration) {
	l.mu.Lock()
	defer l.mu.Unlock()

	now := time.Now()
	l.evictStaleLocked(now)

	ent, ok := l.entries[ip]
	if !ok {
		return true, 0
	}
	if now.Before(ent.blockedTil) {
		return false, ent.blockedTil.Sub(now)
	}
	if now.Sub(ent.firstAt) > l.window {
		delete(l.entries, ip)
		return true, 0
	}
	return true, 0
}

func (l *Limiter) Fail(ip string) {
	l.mu.Lock()
	defer l.mu.Unlock()

	now := time.Now()
	ent, ok := l.entries[ip]
	if !ok || now.Sub(ent.firstAt) > l.window {
		ent = &failEntry{firstAt: now}
		l.entries[ip] = ent
	}
	ent.count++
	if ent.count >= l.maxFailures {
		shift := ent.count - l.maxFailures
		if shift > 6 {
			shift = 6
		}
		backoff := (15 * time.Second) << shift
		if backoff > 15*time.Minute {
			backoff = 15 * time.Minute
		}
		ent.blockedTil = now.Add(backoff)
	}
}

func (l *Limiter) Reset(ip string) {
	l.mu.Lock()
	delete(l.entries, ip)
	l.mu.Unlock()
}

func (l *Limiter) evictStaleLocked(now time.Time) {
	if len(l.entries) < 256 {
		return
	}
	for ip, ent := range l.entries {
		if now.After(ent.blockedTil) && now.Sub(ent.firstAt) > l.window {
			delete(l.entries, ip)
		}
	}
}

// GlobalGate applies a process-wide token bucket rate limit.
type GlobalGate struct {
	lim *rate.Limiter
}

func NewGlobalGate(rps float64, burst int) *GlobalGate {
	return &GlobalGate{lim: rate.NewLimiter(rate.Limit(rps), burst)}
}

func (g *GlobalGate) Allow() (bool, time.Duration) {
	r := g.lim.Reserve()
	if !r.OK() {
		return false, time.Second
	}
	d := r.Delay()
	if d > 0 {
		r.Cancel()
		if d < time.Second {
			d = time.Second
		}
		return false, d
	}
	return true, 0
}
