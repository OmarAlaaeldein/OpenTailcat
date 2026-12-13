package engine

import (
	"context"
	"errors"
	"net"
	"net/netip"
	"os"
	"sync/atomic"
	"testing"
	"time"
)

func TestIsPublicIPv6Destination(t *testing.T) {
	cases := []struct {
		ap   string
		want bool
	}{
		{"[2606:4700:4700::1111]:443", true},
		{"[2001:4860:4860::8888]:53", true},
		{"[fd7a:115c:a1e0::2]:443", false}, // ULA TUN
		{"[fe80::1]:443", false},
		{"[::1]:443", false},
		{"1.1.1.1:443", false},
		{"[::ffff:1.1.1.1]:443", false},
	}
	for _, tc := range cases {
		got := isPublicIPv6Destination(netip.MustParseAddrPort(tc.ap))
		if got != tc.want {
			t.Errorf("%s: got %v want %v", tc.ap, got, tc.want)
		}
	}
}

func TestProbeIPv6EgressNilClient(t *testing.T) {
	if probeIPv6Egress(context.Background(), nil) {
		t.Fatal("nil client must not report IPv6 egress")
	}
}

type countingFailDialClient struct {
	dials        atomic.Int32
	lastDeadline atomic.Int64
}

func (c *countingFailDialClient) DialTCP(ctx context.Context, _ netip.AddrPort) (net.Conn, error) {
	c.dials.Add(1)
	if dl, ok := ctx.Deadline(); ok {
		c.lastDeadline.Store(int64(time.Until(dl)))
	}
	return nil, errors.New("dial failed")
}

func (c *countingFailDialClient) DialUDP(context.Context, netip.AddrPort) (net.Conn, error) {
	return nil, errors.New("not used")
}

func (c *countingFailDialClient) Close() error { return nil }

func TestProbeIPv6EgressRetriesAndUsesLongerTimeout(t *testing.T) {
	origDelay := ipv6EgressProbeRetryDelay
	ipv6EgressProbeRetryDelay = 10 * time.Millisecond
	t.Cleanup(func() { ipv6EgressProbeRetryDelay = origDelay })

	c := &countingFailDialClient{}
	if probeIPv6Egress(context.Background(), c) {
		t.Fatal("failing client must return false")
	}
	if got := c.dials.Load(); got < 2 {
		t.Fatalf("expected at least 2 probe attempts, got %d", got)
	}
	if rem := time.Duration(c.lastDeadline.Load()); rem < 4*time.Second {
		t.Fatalf("expected probe timeout >= 5s (got remaining %v)", rem)
	}
}

func TestProbeIPv6EgressSucceedsOnSecondAttempt(t *testing.T) {
	origFn := probeIPv6EgressAttempt
	origDelay := ipv6EgressProbeRetryDelay
	ipv6EgressProbeRetryDelay = 5 * time.Millisecond
	t.Cleanup(func() {
		probeIPv6EgressAttempt = origFn
		ipv6EgressProbeRetryDelay = origDelay
	})

	var calls atomic.Int32
	probeIPv6EgressAttempt = func(context.Context, TunnelClient) bool {
		return calls.Add(1) >= 2
	}
	if !probeIPv6Egress(context.Background(), &countingFailDialClient{}) {
		t.Fatal("expected probe to succeed on second attempt")
	}
	if calls.Load() != 2 {
		t.Fatalf("expected 2 attempts, got %d", calls.Load())
	}
}

func TestBridgeReprobesIPv6WhileRunning(t *testing.T) {
	origFn := probeIPv6EgressAttempt
	origInterval := ipv6EgressReprobeInterval
	ipv6EgressReprobeInterval = 10 * time.Millisecond
	t.Cleanup(func() {
		probeIPv6EgressAttempt = origFn
		ipv6EgressReprobeInterval = origInterval
	})

	var calls atomic.Int32
	probeIPv6EgressAttempt = func(context.Context, TunnelClient) bool {
		return calls.Add(1) >= 1
	}

	r, w, err := os.Pipe()
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()
	defer w.Close()

	b, err := newTunBridge(int(r.Fd()), &countingFailDialClient{}, nil, "DERP_RELAY", 10, 1, context.Background(), 1280)
	if err != nil {
		t.Fatal(err)
	}
	b.ipv6Egress.Store(false)
	if err := b.Start(); err != nil {
		t.Fatal(err)
	}
	defer func() { _ = b.Stop() }()

	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if b.ipv6Egress.Load() {
			return
		}
		time.Sleep(25 * time.Millisecond)
	}
	t.Fatalf("expected bridge reprobeIPv6 to flip ipv6Egress true (calls=%d)", calls.Load())
}
