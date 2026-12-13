package exitnode

import (
	"bytes"
	"context"
	"errors"
	"io"
	"net"
	"net/netip"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/tailscale/tailcat"
	"tailscale.com/types/key"
)

// fakeClock is a controllable time source.
type fakeClock struct {
	mu sync.Mutex
	t  time.Time
}

func newClock() *fakeClock { return &fakeClock{t: time.Unix(1_800_000_000, 0)} }
func (c *fakeClock) now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.t
}
func (c *fakeClock) advance(d time.Duration) {
	c.mu.Lock()
	c.t = c.t.Add(d)
	c.mu.Unlock()
}

func testNode(t *testing.T, mutate func(*Config)) (*Node, *fakeClock) {
	t.Helper()
	clk := newClock()
	cfg := Config{TTL: time.Hour, now: clk.now, AllowLocalDestinations: true}
	if mutate != nil {
		mutate(&cfg)
	}
	n := newNode(cfg)
	t.Cleanup(func() { n.Close() })
	return n, clk
}

func k() key.NodePublic { return key.NewNode().Public() }

// ---- admission -------------------------------------------------------------

func TestApprovalIsTheDefault(t *testing.T) {
	var cfg Config
	if cfg.Admission != AdmitApproval {
		t.Fatalf("zero-value Admission = %v, want AdmitApproval", cfg.Admission)
	}
}

func TestUnknownDeviceIsPendingUntilApproved(t *testing.T) {
	n, _ := testNode(t, nil)
	dev := k()

	if n.admit(dev) {
		t.Fatal("unknown device admitted without approval")
	}
	if got := n.Stats().Pending; len(got) != 1 || got[0].Key != dev.String() {
		t.Fatalf("pending = %+v, want exactly the unknown device", got)
	}
	// The device retries about once a second; it must stay refused and must
	// not multiply its entry.
	for range 5 {
		if n.admit(dev) {
			t.Fatal("retry admitted without approval")
		}
	}
	if got := len(n.Stats().Pending); got != 1 {
		t.Fatalf("pending entries after retries = %d, want 1", got)
	}

	if err := n.Approve(dev); err != nil {
		t.Fatal(err)
	}
	if !n.admit(dev) {
		t.Fatal("approved device refused")
	}
	if got := len(n.Stats().Pending); got != 0 {
		t.Fatalf("pending after approve = %d, want 0", got)
	}
}

func TestPreApprovedDeviceIsAdmittedImmediately(t *testing.T) {
	dev := k()
	n, _ := testNode(t, func(c *Config) { c.Approved = []key.NodePublic{dev} })
	if !n.admit(dev) {
		t.Fatal("pre-approved device refused")
	}
	if n.admit(k()) {
		t.Fatal("a different device was admitted")
	}
}

func TestDenyStopsTheRequestReappearing(t *testing.T) {
	n, _ := testNode(t, nil)
	dev := k()
	n.admit(dev)
	n.Deny(dev)
	for range 3 {
		if n.admit(dev) {
			t.Fatal("denied device admitted")
		}
	}
	if got := len(n.Stats().Pending); got != 0 {
		t.Fatalf("denied device is listed as pending (%d)", got)
	}
}

func TestApproveRevivesADeniedDevice(t *testing.T) {
	n, _ := testNode(t, nil)
	dev := k()
	n.Deny(dev)
	if err := n.Approve(dev); err != nil {
		t.Fatal(err)
	}
	if !n.admit(dev) {
		t.Fatal("device approved after deny was refused")
	}
}

func TestRevokeWithdrawsAdmission(t *testing.T) {
	n, _ := testNode(t, nil)
	dev := k()
	n.Approve(dev)
	if !n.Revoke(dev) {
		t.Fatal("Revoke reported nothing to revoke")
	}
	if n.admit(dev) {
		t.Fatal("revoked device was re-admitted")
	}
	if got := len(n.Stats().Pending); got != 0 {
		t.Fatalf("revoked device re-listed as pending (%d)", got)
	}
}

func TestPendingIsBoundedAndAgesOut(t *testing.T) {
	n, clk := testNode(t, nil)
	for range maxPending + 10 {
		clk.advance(time.Second)
		n.admit(k())
	}
	if got := len(n.Stats().Pending); got != maxPending {
		t.Fatalf("pending = %d, want cap %d", got, maxPending)
	}
	clk.advance(pendingTTL + time.Second)
	if got := len(n.Stats().Pending); got != 0 {
		t.Fatalf("stale pending entries survived: %d", got)
	}
}

func TestOpenAdmissionAdmitsAnyone(t *testing.T) {
	n, _ := testNode(t, func(c *Config) { c.Admission = AdmitOpen })
	if !n.admit(k()) {
		t.Fatal("open node refused a device")
	}
}

// Every reconnect mints a new key, so open admission must not remember an
// unbounded number of them. Idle keys are forgotten; active ones are not.
func TestOpenAdmissionIsBounded(t *testing.T) {
	n, clk := testNode(t, func(c *Config) { c.Admission = AdmitOpen })
	active := k()
	if !n.admit(active) {
		t.Fatal("active device refused")
	}
	p := n.peer(&net.TCPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 1})
	n.mu.Lock()
	n.peers[active] = p
	n.mu.Unlock()
	p.activeTCP.Store(1)
	t.Cleanup(func() { p.activeTCP.Store(0) })

	for range maxOpenAdmitted + 10 {
		clk.advance(time.Second)
		if !n.admit(k()) {
			t.Fatal("open node refused a new device")
		}
	}
	n.mu.Lock()
	openKeys, allowed := len(n.openAdmitted), len(n.allowed)
	_, activeStillAllowed := n.allowed[active]
	n.mu.Unlock()
	if openKeys != maxOpenAdmitted || allowed != maxOpenAdmitted {
		t.Fatalf("open bookkeeping = %d keys, %d allowed; want %d", openKeys, allowed, maxOpenAdmitted)
	}
	if !activeStillAllowed {
		t.Fatal("an active device was evicted from open admission")
	}
}

func TestPeerRecordsAreBounded(t *testing.T) {
	n, _ := testNode(t, nil)
	n.mu.Lock()
	for range maxPeerRecords {
		n.peers[k()] = &peerStats{}
	}
	n.mu.Unlock()

	n.peer(&net.TCPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 1})
	n.mu.Lock()
	got := len(n.peers)
	n.mu.Unlock()
	if got > maxPeerRecords {
		t.Fatalf("peer records = %d, want at most %d", got, maxPeerRecords)
	}
}

func TestApproveRejectsEmptyKey(t *testing.T) {
	n, _ := testNode(t, nil)
	if err := n.Approve(key.NodePublic{}); err == nil {
		t.Fatal("approved the zero key")
	}
}

func TestParseDeviceKey(t *testing.T) {
	want := k()
	for _, s := range []string{want.String(), strings.TrimPrefix(want.String(), "nodekey:"), "  " + want.String() + "\n"} {
		got, err := ParseDeviceKey(s)
		if err != nil || got != want {
			t.Errorf("ParseDeviceKey(%q) = %v, %v", s, got, err)
		}
	}
	for _, s := range []string{"", "nodekey:", "zz", "nodekey:" + strings.Repeat("0", 64), strings.Repeat("a", 63)} {
		if _, err := ParseDeviceKey(s); err == nil {
			t.Errorf("ParseDeviceKey(%q) accepted invalid input", s)
		}
	}
}

// ---- expiry and lifecycle ---------------------------------------------------

func TestExpiryIsEnforcedByTheNode(t *testing.T) {
	dev := k()
	n, clk := testNode(t, func(c *Config) { c.Admission = AdmitOpen; c.Approved = []key.NodePublic{dev} })
	if !n.admit(dev) {
		t.Fatal("refused before expiry")
	}
	clk.advance(time.Hour + time.Second)
	if n.admit(dev) {
		t.Fatal("approved device admitted after expiry")
	}
	if n.admit(k()) {
		t.Fatal("open node admitted a new device after expiry")
	}
	if n.onTCPForward(netip.MustParseAddrPort("8.8.8.8:443")) != nil {
		t.Fatal("TCP forward handler offered after expiry")
	}
	if n.onUDPForward(netip.MustParseAddrPort("8.8.8.8:53")) != nil {
		t.Fatal("UDP forward handler offered after expiry")
	}
	if got, ok := n.TimeRemaining(); !ok || got != 0 {
		t.Fatalf("TimeRemaining = %v after expiry", got)
	}
}

func TestASessionWithoutATimeLimitRunsUntilClosed(t *testing.T) {
	dev := k()
	n, clk := testNode(t, func(c *Config) { c.TTL = 0; c.NoExpiry = true; c.Approved = []key.NodePublic{dev} })
	n.arm()
	if n.timer != nil {
		t.Fatal("a session without a time limit armed an expiry timer")
	}
	clk.advance(30 * 24 * time.Hour)
	if !n.admit(dev) {
		t.Fatal("an approved device was refused a month in")
	}
	if n.onTCPForward(netip.MustParseAddrPort("127.0.0.1:443")) == nil {
		t.Fatal("forwarding stopped without an expiry")
	}
	if _, ok := n.TimeRemaining(); ok {
		t.Fatal("TimeRemaining reported a limit")
	}
	if !n.ExpiresAt().IsZero() {
		t.Fatalf("ExpiresAt = %v, want the zero time", n.ExpiresAt())
	}
	if s := n.Stats(); s.ExpiresUnixSec != 0 || s.State != StateRunning {
		t.Fatalf("stats = %s expires %d, want RUNNING with expiresUnixSec 0", s.State, s.ExpiresUnixSec)
	}
	// Approval still applies: a new device waits.
	if n.admit(k()) {
		t.Fatal("an unknown device was admitted without approval")
	}
	if err := n.Close(); err != nil {
		t.Fatal(err)
	}
	if n.admit(dev) {
		t.Fatal("admitted after Close")
	}
}

func TestExpiryTimerStopsTheNode(t *testing.T) {
	n := newNode(Config{TTL: 30 * time.Millisecond})
	n.arm()
	select {
	case <-n.Done():
	case <-time.After(5 * time.Second):
		t.Fatal("node did not stop itself at expiry")
	}
	if got := n.State(); got != StateExpired {
		t.Fatalf("state = %s, want EXPIRED", got)
	}
}

func TestCloseIsIdempotentAndFinal(t *testing.T) {
	n := newNode(Config{TTL: time.Hour})
	n.arm()
	for range 3 {
		if err := n.Close(); err != nil {
			t.Fatal(err)
		}
	}
	if got := n.State(); got != StateStopped {
		t.Fatalf("state = %s, want STOPPED", got)
	}
	if err := n.Approve(k()); err == nil {
		t.Fatal("Approve succeeded on a stopped node")
	}
	if n.admit(k()) {
		t.Fatal("stopped node admitted a device")
	}
	select {
	case <-n.Done():
	default:
		t.Fatal("Done not closed after Close")
	}
}

func TestCloseDoesNotChangeAnExpiredState(t *testing.T) {
	n := newNode(Config{TTL: 20 * time.Millisecond})
	n.arm()
	<-n.Done()
	if err := n.Close(); err != nil {
		t.Fatal(err)
	}
	if got := n.State(); got != StateExpired {
		t.Fatalf("state = %s after Close of an expired node, want EXPIRED", got)
	}
}

func TestConcurrentCloseAndExpiry(t *testing.T) {
	for range 50 {
		n := newNode(Config{TTL: time.Millisecond})
		n.arm()
		var wg sync.WaitGroup
		for range 4 {
			wg.Add(1)
			go func() { defer wg.Done(); n.Close() }()
		}
		wg.Wait()
	}
}

func TestStartValidatesConfig(t *testing.T) {
	for name, cfg := range map[string]Config{
		"no ttl":     {},
		"negative":   {TTL: -time.Second},
		"too long":   {TTL: MaxTTL + time.Second},
		"bad policy": {TTL: time.Hour, Admission: 7},
		// A session without a time limit names no TTL and never admits openly.
		"no limit with ttl":   {NoExpiry: true, TTL: time.Hour},
		"no limit open":       {NoExpiry: true, Admission: AdmitOpen},
		"no limit open + ttl": {NoExpiry: true, TTL: time.Hour, Admission: AdmitOpen},
	} {
		if n, err := Start(context.Background(), cfg); err == nil {
			n.Close()
			t.Errorf("%s: Start accepted %+v", name, cfg)
		}
	}
}

func TestTokenRequiresAStartedNode(t *testing.T) {
	n := newNode(Config{TTL: time.Hour})
	defer n.Close()
	if _, err := n.Token(); err == nil {
		t.Fatal("Token succeeded on a node with no server")
	}
}

// ---- forwarding -------------------------------------------------------------

// echoServer accepts connections on loopback and echoes until EOF, then
// half-closes so the half-close path is exercised too.
func echoServer(t *testing.T) netip.AddrPort {
	t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { l.Close() })
	go func() {
		for {
			c, err := l.Accept()
			if err != nil {
				return
			}
			go func() {
				io.Copy(c, c)
				c.(*net.TCPConn).CloseWrite()
				c.Close()
			}()
		}
	}()
	return l.Addr().(*net.TCPAddr).AddrPort()
}

// tcpPair returns two connected TCP conns: the guest's end and the one the
// node receives from the library.
func tcpPair(t *testing.T) (guest, node net.Conn) {
	t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	accepted := make(chan net.Conn, 1)
	go func() {
		c, _ := l.Accept()
		accepted <- c
	}()
	g, err := net.Dial("tcp", l.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	nc := <-accepted
	t.Cleanup(func() { g.Close(); nc.Close() })
	return g, nc
}

func TestTCPForwardProxiesBothWaysAndHalfCloses(t *testing.T) {
	n, _ := testNode(t, nil)
	dst := echoServer(t)

	guest, nodeSide := tcpPair(t)
	h := n.onTCPForward(dst)
	if h == nil {
		t.Fatal("no handler for a permitted destination")
	}
	go h(nodeSide)

	msg := []byte("hello through the node")
	if _, err := guest.Write(msg); err != nil {
		t.Fatal(err)
	}
	// Half-close: the echo server only finishes after it sees our EOF, and the
	// reply must still arrive.
	guest.(*net.TCPConn).CloseWrite()
	guest.SetReadDeadline(time.Now().Add(5 * time.Second))
	got, err := io.ReadAll(guest)
	if err != nil {
		t.Fatal(err)
	}
	if string(got) != string(msg) {
		t.Fatalf("echo = %q, want %q", got, msg)
	}

	// Counters reflect real bytes in both directions.
	waitFor(t, func() bool {
		s := n.Stats()
		return s.BytesFromGuests == uint64(len(msg)) && s.BytesToGuests == uint64(len(msg)) && s.ActiveTCP == 0
	})
	if s := n.Stats(); s.TotalTCP != 1 {
		t.Fatalf("totalTcp = %d, want 1", s.TotalTCP)
	}
}

func TestTCPForwardRefusesHostNetworkByDefault(t *testing.T) {
	n, _ := testNode(t, func(c *Config) { c.AllowLocalDestinations = false })
	for _, dst := range []string{"127.0.0.1:22", "192.168.1.1:80", "169.254.169.254:80", "[::1]:80"} {
		if h := n.onTCPForward(netip.MustParseAddrPort(dst)); h != nil {
			t.Errorf("handler offered for %s", dst)
		}
		if h := n.onUDPForward(netip.MustParseAddrPort(dst)); h != nil {
			t.Errorf("UDP handler offered for %s", dst)
		}
	}
	if got := n.Stats().PolicyRejections; got != 8 {
		t.Fatalf("policyRejections = %d, want 8", got)
	}
}

// A UDP datagram that does not fit the tunnel is dropped in either direction,
// never truncated and forwarded: half a payload is corruption, not traffic.
func TestUDPDoesNotForwardOversizeDatagrams(t *testing.T) {
	n, _ := testNode(t, nil)

	server, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { server.Close() })
	type datagram struct {
		n       int
		payload []byte
	}
	received := make(chan datagram, 4)
	go func() {
		buf := make([]byte, 64<<10)
		for {
			nr, from, err := server.ReadFromUDP(buf)
			if err != nil {
				return
			}
			received <- datagram{n: nr, payload: append([]byte(nil), buf[:nr]...)}
			_, _ = server.WriteToUDP(buf[:nr], from)
		}
	}()

	guest, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { guest.Close() })
	nodeSide, err := net.DialUDP("udp4", nil, guest.LocalAddr().(*net.UDPAddr))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { nodeSide.Close() })

	dst := server.LocalAddr().(*net.UDPAddr).AddrPort()
	go n.serveUDP(nodeSide, dst)

	oversize := bytes.Repeat([]byte("x"), tailcat.MaxUDPPayload+100)
	if _, err := guest.WriteToUDP(oversize, nodeSide.LocalAddr().(*net.UDPAddr)); err != nil {
		t.Fatal(err)
	}
	waitFor(t, func() bool { return n.Stats().UDPOversizeDrops == 1 })
	select {
	case got := <-received:
		t.Fatalf("oversize datagram reached the Internet as %d bytes", got.n)
	case <-time.After(300 * time.Millisecond):
	}

	payload := bytes.Repeat([]byte("y"), tailcat.MaxUDPPayload-32)
	if _, err := guest.WriteToUDP(payload, nodeSide.LocalAddr().(*net.UDPAddr)); err != nil {
		t.Fatal(err)
	}
	select {
	case got := <-received:
		if got.n != len(payload) || !bytes.Equal(got.payload, payload) {
			t.Fatalf("forwarded datagram = %d bytes, want %d intact", got.n, len(payload))
		}
	case <-time.After(5 * time.Second):
		t.Fatal("a datagram within the tunnel MTU did not arrive")
	}

	guest.SetReadDeadline(time.Now().Add(5 * time.Second))
	buf := make([]byte, 2048)
	nr, _, err := guest.ReadFromUDP(buf)
	if err != nil {
		t.Fatalf("reply: %v", err)
	}
	if nr != len(payload) || !bytes.Equal(buf[:nr], payload) {
		t.Fatalf("reply = %d bytes, want %d intact", nr, len(payload))
	}
}

// failingDialer never reaches the network.
type failingDialer struct{}

func (failingDialer) DialContext(context.Context, string, string) (net.Conn, error) {
	return nil, errors.New("no route")
}

func TestDialFailureClosesTheFlowWithoutSynthesizingSuccess(t *testing.T) {
	n, _ := testNode(t, func(c *Config) { c.Dialer = failingDialer{} })
	guest, nodeSide := tcpPair(t)
	h := n.onTCPForward(netip.MustParseAddrPort("8.8.8.8:443"))
	go h(nodeSide)

	guest.SetReadDeadline(time.Now().Add(5 * time.Second))
	if nr, err := guest.Read(make([]byte, 1)); err != io.EOF || nr != 0 {
		t.Fatalf("guest read = %d, %v; want a clean close with no data", nr, err)
	}
	waitFor(t, func() bool { return n.Stats().DialFailures == 1 })
	if s := n.Stats(); s.BytesFromGuests != 0 || s.BytesToGuests != 0 {
		t.Fatalf("bytes counted for a flow that never connected: %+v", s)
	}
}

// blockingDialer holds every dial open until released.
type blockingDialer struct{ release chan struct{} }

func (d blockingDialer) DialContext(ctx context.Context, _, _ string) (net.Conn, error) {
	select {
	case <-d.release:
		return nil, errors.New("released")
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

func TestTCPCapIsEnforced(t *testing.T) {
	bd := blockingDialer{release: make(chan struct{})}
	n, _ := testNode(t, func(c *Config) { c.Dialer = bd; c.MaxTCP = 2 })
	dst := netip.MustParseAddrPort("8.8.8.8:443")

	var guests []net.Conn
	for range 2 {
		g, nc := tcpPair(t)
		guests = append(guests, g)
		go n.onTCPForward(dst)(nc)
	}
	waitFor(t, func() bool { return n.Stats().ActiveTCP == 2 })

	// The third flow is over the cap and is closed at once, not queued.
	g3, nc3 := tcpPair(t)
	go n.onTCPForward(dst)(nc3)
	g3.SetReadDeadline(time.Now().Add(5 * time.Second))
	if _, err := g3.Read(make([]byte, 1)); err != io.EOF {
		t.Fatalf("over-cap flow read err = %v, want EOF", err)
	}
	waitFor(t, func() bool { return n.Stats().CapRejections == 1 })

	// Releasing a slot lets a new flow in.
	close(bd.release)
	waitFor(t, func() bool { return n.Stats().ActiveTCP == 0 })
	_ = guests
}

func TestCloseUnwindsInFlightFlows(t *testing.T) {
	bd := blockingDialer{release: make(chan struct{})}
	n, _ := testNode(t, func(c *Config) { c.Dialer = bd })
	g, nc := tcpPair(t)
	go n.onTCPForward(netip.MustParseAddrPort("8.8.8.8:443"))(nc)
	waitFor(t, func() bool { return n.Stats().ActiveTCP == 1 })

	start := time.Now()
	if err := n.Close(); err != nil {
		t.Fatal(err)
	}
	if time.Since(start) > 2*time.Second {
		t.Fatalf("Close took %v with a flow in flight", time.Since(start))
	}
	g.SetReadDeadline(time.Now().Add(5 * time.Second))
	if _, err := g.Read(make([]byte, 1)); err != io.EOF {
		t.Fatalf("guest flow survived Close: %v", err)
	}
	waitFor(t, func() bool { return n.Stats().ActiveTCP == 0 })
}

func TestPerGuestAccounting(t *testing.T) {
	n, _ := testNode(t, nil)
	a, b := k(), k()
	n.Approve(a)
	n.Approve(b)
	n.peerKey = func(r net.Addr) (key.NodePublic, bool) {
		// The test encodes the guest in the connection's remote port parity.
		if r.(*net.TCPAddr).Port%2 == 0 {
			return a, true
		}
		return b, true
	}
	dst := echoServer(t)
	for range 4 {
		g, nc := tcpPair(t)
		go n.onTCPForward(dst)(nc)
		g.Write([]byte("x"))
		g.(*net.TCPConn).CloseWrite()
		io.ReadAll(g)
	}
	waitFor(t, func() bool { return n.Stats().ActiveTCP == 0 })
	var flows uint64
	for _, gs := range n.Stats().Guests {
		flows += gs.Flows
	}
	if flows != 4 {
		t.Fatalf("per-guest flows sum to %d, want 4", flows)
	}
	if got := len(n.Stats().Guests); got != 2 {
		t.Fatalf("guests listed = %d, want 2 approved guests", got)
	}
}

func TestStatsJSONShape(t *testing.T) {
	n, _ := testNode(t, nil)
	n.admit(k())
	js, err := n.StatsJSON()
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{`"schema":1`, `"state":"RUNNING"`, `"admission":"approval"`, `"pending":[{`, `"guests":[]`} {
		if !strings.Contains(js, want) {
			t.Errorf("stats JSON missing %s: %s", want, js)
		}
	}
}

func waitFor(t *testing.T, cond func() bool) {
	t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for !cond() {
		if time.Now().After(deadline) {
			t.Fatal("condition not met in time")
		}
		time.Sleep(5 * time.Millisecond)
	}
}

func TestRevokedOpenGuestStaysDeniedAfterOtherDenies(t *testing.T) {
	n, _ := testNode(t, func(c *Config) { c.Admission = AdmitOpen })
	guest := k()
	if !n.admit(guest) {
		t.Fatal("expected initial guest admission in open mode")
	}
	if !n.Revoke(guest) {
		t.Fatal("expected Revoke to report true for admitted guest")
	}
	if n.admit(guest) {
		t.Fatal("revoked guest was re-admitted in open mode")
	}
	// Flooding bounded denied map must never evict explicit revocations.
	for range maxDenied + 10 {
		other := k()
		if !n.admit(other) {
			t.Fatal("expected unrelated guest to be admitted")
		}
		n.Deny(other)
	}
	if n.admit(guest) {
		t.Fatal("revoked guest was re-admitted after denied-map eviction")
	}
}

func TestRevokeClosesEstablishedTCPAndUDPFlowsAndHidesGuest(t *testing.T) {
	n, _ := testNode(t, func(c *Config) {
		c.MaxTCP = 2
		c.MaxUDP = 1
	})
	guestA := k()
	guestB := k()
	if err := n.Approve(guestA); err != nil {
		t.Fatal(err)
	}
	if err := n.Approve(guestB); err != nil {
		t.Fatal(err)
	}

	// Open two TCP flows (guestA and guestB) and one UDP flow (guestA).
	dstTCP := echoServer(t)
	gA, nA := tcpPair(t)
	gB, nB := tcpPair(t)

	udpEcho, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { udpEcho.Close() })
	go func() {
		buf := make([]byte, 2048)
		for {
			nr, from, err := udpEcho.ReadFromUDP(buf)
			if err != nil {
				return
			}
			_, _ = udpEcho.WriteToUDP(buf[:nr], from)
		}
	}()
	uGuest, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { uGuest.Close() })
	uNode, err := net.DialUDP("udp4", nil, uGuest.LocalAddr().(*net.UDPAddr))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { uNode.Close() })

	// Map each flow's RemoteAddr to its guest key.
	addrA := nA.RemoteAddr().String()
	addrB := nB.RemoteAddr().String()
	addrUA := uNode.RemoteAddr().String()
	n.mu.Lock()
	n.peerKey = func(a net.Addr) (key.NodePublic, bool) {
		switch a.String() {
		case addrA, addrUA:
			return guestA, true
		case addrB:
			return guestB, true
		default:
			return key.NodePublic{}, false
		}
	}
	n.mu.Unlock()

	go n.onTCPForward(dstTCP)(nA)
	go n.onTCPForward(dstTCP)(nB)
	go n.onUDPForward(udpEcho.LocalAddr().(*net.UDPAddr).AddrPort())(uNode)

	// Prove both TCP flows are live.
	for _, pair := range []struct {
		name string
		c    net.Conn
	}{{"guestA", gA}, {"guestB", gB}} {
		if _, err := pair.c.Write([]byte("hi")); err != nil {
			t.Fatalf("%s write: %v", pair.name, err)
		}
		buf := make([]byte, 2)
		pair.c.SetReadDeadline(time.Now().Add(3 * time.Second))
		if _, err := io.ReadFull(pair.c, buf); err != nil {
			t.Fatalf("%s read: %v", pair.name, err)
		}
	}
	waitFor(t, func() bool {
		s := n.Stats()
		return s.ActiveTCP == 2 && s.ActiveUDP == 1
	})

	// Revoking guestA must close its open TCP and UDP flows, free its slots,
	// and remove guestA from Stats().Guests, while leaving guestB untouched.
	if !n.Revoke(guestA) {
		t.Fatal("Revoke(guestA) returned false")
	}

	gA.SetReadDeadline(time.Now().Add(3 * time.Second))
	if _, err := gA.Read(make([]byte, 1)); err == nil {
		t.Fatal("guestA TCP flow stayed open after Revoke")
	}
	waitFor(t, func() bool {
		s := n.Stats()
		return s.ActiveTCP == 1 && s.ActiveUDP == 0
	})

	// guestA must not appear in Stats().Guests; guestB must still be listed.
	s := n.Stats()
	for _, g := range s.Guests {
		if g.Key == guestA.String() {
			t.Fatalf("revoked guestA still listed in Stats().Guests: %+v", g)
		}
	}
	// guestB's open flow must still forward traffic.
	if _, err := gB.Write([]byte("ok")); err != nil {
		t.Fatalf("guestB write after revoking guestA: %v", err)
	}
	buf := make([]byte, 2)
	gB.SetReadDeadline(time.Now().Add(3 * time.Second))
	if _, err := io.ReadFull(gB, buf); err != nil || string(buf) != "ok" {
		t.Fatalf("guestB read = %q, %v; want ok", buf, err)
	}
}

func TestWallClockExpiryEnforcedWithoutMonotonicTimer(t *testing.T) {
	var mu sync.Mutex
	cur := time.Now()
	n := newNode(Config{
		TTL: time.Hour,
		now: func() time.Time {
			mu.Lock()
			defer mu.Unlock()
			return cur
		},
	})
	// Deliberately do NOT arm the monotonic timer: simulate a device that
	// suspended past the wall-clock deadline so the timer never fired.
	dev := k()
	if err := n.Approve(dev); err != nil {
		t.Fatal(err)
	}
	mu.Lock()
	cur = cur.Round(0).Add(time.Hour + time.Second)
	mu.Unlock()

	if !n.expired() {
		t.Fatal("expired() returned false after wall-clock passed expires")
	}
	if rem, ok := n.TimeRemaining(); !ok || rem != 0 {
		t.Fatalf("TimeRemaining = (%v, %v), want (0, true)", rem, ok)
	}
	if st := n.Stats(); st.State != StateExpired {
		t.Fatalf("Stats().State = %s, want EXPIRED", st.State)
	}
	select {
	case <-n.Done():
	case <-time.After(3 * time.Second):
		t.Fatal("Stats() on a wall-clock-expired node did not trigger shutdown")
	}
	if n.admit(dev) {
		t.Fatal("admitted guest after wall-clock expiry")
	}
}

func TestShutdownClearsServerAndKeyReferences(t *testing.T) {
	dev := k()
	n, _ := testNode(t, func(c *Config) { c.Approved = []key.NodePublic{dev} })
	n.admit(k()) // pending entry
	if err := n.Close(); err != nil {
		t.Fatal(err)
	}
	n.mu.Lock()
	srvNil := n.srv == nil
	keysCleared := n.allowed == nil && n.peers == nil && n.pending == nil && n.revoked == nil && n.denied == nil && n.peerFlows == nil && n.cfg.Approved == nil
	n.mu.Unlock()
	if !srvNil || !keysCleared {
		t.Fatalf("shutdown retained references: srvNil=%v keysCleared=%v", srvNil, keysCleared)
	}
	s := n.Stats()
	if s.State != StateStopped || len(s.Guests) != 0 || len(s.Pending) != 0 {
		t.Fatalf("stats after shutdown = %+v", s)
	}
}
