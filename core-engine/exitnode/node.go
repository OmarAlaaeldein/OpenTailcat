// Package exitnode turns the device into a Tailcat exit gateway: it mints a
// session token, admits guests, and forwards their TCP and UDP flows to the
// Internet over the device's own network.
//
// It is the inverse of the client engine (package engine) and is deliberately
// a separate package. The engine's safety invariant 2 forbids ordinary OS
// sockets because every flow it carries is supposed to stay inside the tunnel
// (core-engine/no_os_socket_test.go). An exit node's whole job is to dial out
// over device routes, so it lives here, where that rule does not apply, rather
// than in an allowlist entry that would weaken the engine's guarantee. All OS
// sockets in this package are created in dial.go.
//
// Security model, in order of importance:
//
//   - A token is a bearer credential for the node's keys, so it is not enough
//     to admit a guest. By default (AdmitApproval) an unknown device is parked
//     as "pending" and refused until the host approves that device key.
//     AdmitOpen admits every holder of the token and exists only as an
//     explicit, time-boxed mode.
//   - Every session uses a fresh node key and preshared key, discarded on
//     Close. Stopping the node therefore revokes every token it ever issued.
//   - The node enforces its own expiry. A client-side expiry check is not
//     enforcement. A session may instead have no time limit (NoExpiry); it
//     then lasts until Close, and only with AdmitApproval.
//   - Destinations on the host's own machine and networks are refused (see
//     policy.go) unless a test opts in.
//   - Nothing here logs keys, tokens, or destinations.
package exitnode

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/netip"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/tailscale/tailcat"
	"tailscale.com/net/netmon"
	"tailscale.com/tailcfg"
	"tailscale.com/types/key"
)

// Admission selects how unknown devices are treated.
type Admission int

const (
	// AdmitApproval parks an unknown device as pending until the host approves
	// its key. This is the zero value, so an unconfigured node is the safe one.
	AdmitApproval Admission = iota
	// AdmitOpen admits any device that holds the token, until it expires. It
	// always has a time limit: Start refuses AdmitOpen with NoExpiry.
	AdmitOpen
)

const (
	// MaxTTL bounds a timed session. A share meant to outlast it uses NoExpiry,
	// which requires approval admission.
	MaxTTL = 24 * time.Hour

	DefaultMaxTCP = 256
	DefaultMaxUDP = 256

	maxPending = 16
	maxDenied  = 64
	// Open admission remembers device keys so a reconnect does not need a new
	// decision. Every reconnect uses a fresh key, so the set is capped and the
	// oldest idle device is forgotten; a forgotten device is simply admitted
	// again on its next attempt.
	maxOpenAdmitted = 256
	// Peer records are display counters, not admission state. They are capped
	// so a long session cannot grow with every key that ever connected.
	maxPeerRecords = 512
	// pendingTTL is how long an unapproved device stays listed after its last
	// attempt. Rejected clients retry about once a second, so a live request
	// never ages out.
	pendingTTL = 2 * time.Minute

	tcpDialTimeout = 15 * time.Second
	udpDialTimeout = 10 * time.Second
	closeTimeout   = 5 * time.Second
)

// State is the node's lifecycle state.
type State string

const (
	StateRunning State = "RUNNING"
	StateExpired State = "EXPIRED"
	StateStopped State = "STOPPED"
)

// Dialer opens the outbound side of a forwarded flow. The default dials over
// the device's own routes.
type Dialer interface {
	DialContext(ctx context.Context, network, address string) (net.Conn, error)
}

// Config describes one sharing session.
type Config struct {
	// TTL is how long the session lasts: more than zero and at most MaxTTL,
	// unless NoExpiry is set, in which case it must be zero.
	TTL time.Duration

	// NoExpiry makes the session last until Close. Allowed only with
	// AdmitApproval, so a leaked token alone never grants standing access.
	NoExpiry bool

	// Admission defaults to AdmitApproval.
	Admission Admission

	// Approved pre-approves device keys.
	Approved []key.NodePublic

	// MaxTCP and MaxUDP cap concurrent forwarded flows. Zero uses the default.
	MaxTCP, MaxUDP int

	// RegionID picks the DERP region; zero picks the nearest. Region, when
	// set, is used as-is and no DERP map is fetched.
	RegionID tailcfg.DERPRegionID
	Region   *tailcfg.DERPRegion

	// DERPMapURL overrides where the DERP map is fetched from.
	DERPMapURL string

	// AllowLocalDestinations lets guests reach the host's loopback and private
	// networks. It exists for tests and is not exposed through the bridge.
	AllowLocalDestinations bool

	// Dialer and Logf are for tests; the defaults are the OS dialer and no
	// logging.
	Dialer Dialer
	Logf   func(format string, args ...any)

	// now is replaceable in tests.
	now func() time.Time

	// localPrefixes lists the host's own addresses and on-link prefixes
	// (interfacePrefixes in production). Replaceable in tests.
	localPrefixes func() []netip.Prefix
}

// Node is a running exit node. All methods are safe for concurrent use.
type Node struct {
	cfg     Config
	srv     *tailcat.Server
	dialer  Dialer
	now     func() time.Time
	started time.Time
	// expires is zero when the session has no time limit.
	expires time.Time

	// peerKey resolves a forwarded flow's remote address to the device key.
	// It is srv.PeerKey in production.
	peerKey func(net.Addr) (key.NodePublic, bool)

	ctx    context.Context
	cancel context.CancelFunc

	mu      sync.Mutex
	state   State
	allowed map[key.NodePublic]struct{}
	// openAdmitted records the open-admission keys that may be evicted, with
	// the last time each was admitted. Approved keys never appear here.
	openAdmitted map[key.NodePublic]time.Time
	// denied holds pending requests the host refused, with when. It is
	// bounded; the oldest refusal is forgotten first.
	denied map[key.NodePublic]time.Time
	// revoked holds keys the host withdrew. It is never evicted: a host
	// decision must not be undone by a flood of other keys.
	revoked map[key.NodePublic]struct{}
	pending map[key.NodePublic]*pendingPeer
	peers   map[key.NodePublic]*peerStats
	// peerFlows holds the cancel func of each open TCP/UDP flow for a peer so
	// Revoke immediately closes that guest's flows and releases its slots.
	peerFlows  map[key.NodePublic]map[uint64]context.CancelFunc
	nextFlowID uint64
	timer      *time.Timer

	tcpSlots, udpSlots chan struct{}

	local *hostLocal

	closeOnce sync.Once
	closeErr  error
	done      chan struct{}

	activeTCP, activeUDP        atomic.Int64
	totalTCP, totalUDP          atomic.Uint64
	rejPolicy, rejCap, rejDial  atomic.Uint64
	udpOversizeDrop             atomic.Uint64
	bytesFromPeers, bytesToPeer atomic.Uint64
}

type pendingPeer struct {
	firstSeen, lastSeen time.Time
}

// peerStats are the counters for one admitted device.
type peerStats struct {
	firstSeen  time.Time
	lastActive atomic.Int64 // unix seconds
	fromPeer   atomic.Uint64
	toPeer     atomic.Uint64
	activeTCP  atomic.Int64
	activeUDP  atomic.Int64
	flows      atomic.Uint64
}

// Start brings up a node with a fresh identity and returns once it is
// reachable. ctx bounds startup (DERP selection and connection) only;
// cancelling it afterwards does not stop the node, Close does.
func Start(ctx context.Context, cfg Config) (*Node, error) {
	if err := cfg.validate(); err != nil {
		return nil, err
	}
	n := newNode(cfg)

	srv := &tailcat.Server{
		Key:            key.NewNode(),
		PresharedKey:   tailcat.NewPresharedKey(),
		Logf:           n.logf,
		Region:         cfg.Region,
		RegionID:       cfg.RegionID,
		DERPMapURL:     cfg.DERPMapURL,
		AllowClient:    n.admit,
		OnTCPForward:   n.onTCPForward,
		OnUDPForward:   n.onUDPForward,
		UDPIdleTimeout: tailcat.DefaultUDPIdleTimeout,
		// OnTCP and OnUDP stay nil on purpose: the node exposes no services of
		// its own, so a guest dialing the node itself gets a reset.
	}
	if err := srv.StartContext(ctx); err != nil {
		n.cancel()
		_ = srv.Close()
		return nil, fmt.Errorf("exitnode: start: %w", err)
	}
	n.mu.Lock()
	n.srv = srv
	n.peerKey = srv.PeerKey
	n.mu.Unlock()
	n.arm()
	return n, nil
}

func (cfg Config) validate() error {
	if cfg.Admission != AdmitApproval && cfg.Admission != AdmitOpen {
		return errors.New("exitnode: unknown admission mode")
	}
	if cfg.NoExpiry {
		if cfg.TTL != 0 {
			return errors.New("exitnode: a session without a time limit takes no TTL")
		}
		if cfg.Admission != AdmitApproval {
			return errors.New("exitnode: a session without a time limit requires approval admission")
		}
		return nil
	}
	if cfg.TTL <= 0 {
		return errors.New("exitnode: TTL is required")
	}
	if cfg.TTL > MaxTTL {
		return fmt.Errorf("exitnode: TTL exceeds %v", MaxTTL)
	}
	return nil
}

// newNode builds the node without a network server. Tests drive the handlers
// of a node built this way directly.
func newNode(cfg Config) *Node {
	if cfg.MaxTCP <= 0 {
		cfg.MaxTCP = DefaultMaxTCP
	}
	if cfg.MaxUDP <= 0 {
		cfg.MaxUDP = DefaultMaxUDP
	}
	now := cfg.now
	if now == nil {
		now = time.Now
	}
	var d Dialer = cfg.Dialer
	if d == nil {
		d = osDialer()
	}
	ctx, cancel := context.WithCancel(context.Background())
	n := &Node{
		cfg:          cfg,
		dialer:       d,
		now:          now,
		ctx:          ctx,
		cancel:       cancel,
		state:        StateRunning,
		allowed:      map[key.NodePublic]struct{}{},
		openAdmitted: map[key.NodePublic]time.Time{},
		denied:       map[key.NodePublic]time.Time{},
		revoked:      map[key.NodePublic]struct{}{},
		pending:      map[key.NodePublic]*pendingPeer{},
		peers:        map[key.NodePublic]*peerStats{},
		peerFlows:    map[key.NodePublic]map[uint64]context.CancelFunc{},
		tcpSlots:     make(chan struct{}, cfg.MaxTCP),
		udpSlots:     make(chan struct{}, cfg.MaxUDP),
		done:         make(chan struct{}),
	}
	for _, k := range cfg.Approved {
		n.allowed[k] = struct{}{}
	}
	n.started = now()
	if !cfg.NoExpiry {
		n.expires = n.started.Add(cfg.TTL)
	}
	n.peerKey = func(net.Addr) (key.NodePublic, bool) { return key.NodePublic{}, false }
	src := cfg.localPrefixes
	if src == nil {
		src = interfacePrefixes
	}
	n.local = &hostLocal{source: src, now: now}
	return n
}

// arm starts the expiry timer. It is separate from newNode so a node whose
// server failed to start never leaves a timer behind.
func (n *Node) arm() {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.state != StateRunning || n.expires.IsZero() {
		return
	}
	n.timer = time.AfterFunc(n.expires.Sub(n.now()), func() { n.shutdown(StateExpired) })
}

func (n *Node) logf(format string, args ...any) {
	if n.cfg.Logf != nil {
		n.cfg.Logf(format, args...)
	}
}

// Token returns the shareable "tc..." string for this session. It carries the
// node's keys, so it is a credential: show it, never log it.
func (n *Node) Token() (string, error) {
	n.mu.Lock()
	srv := n.srv
	state := n.state
	exp := n.expired()
	n.mu.Unlock()
	if srv == nil {
		return "", errors.New("exitnode: not started")
	}
	if state != StateRunning || exp {
		return "", errors.New("exitnode: session is over")
	}
	return string(srv.TailcatAddr()), nil
}

// NetworkMonitor returns the started server's network monitor, or nil once stopped.
func (n *Node) NetworkMonitor() *netmon.Monitor {
	n.mu.Lock()
	srv := n.srv
	state := n.state
	n.mu.Unlock()
	if srv == nil || state != StateRunning {
		return nil
	}
	return srv.NetworkMonitor()
}

// State reports the lifecycle state.
func (n *Node) State() State {
	n.mu.Lock()
	defer n.mu.Unlock()
	return n.state
}

// ExpiresAt is when the node stops itself; the zero time when it has no
// time limit.
func (n *Node) ExpiresAt() time.Time { return n.expires }

// Done is closed once the node has stopped, for any reason.
func (n *Node) Done() <-chan struct{} { return n.done }

// Close stops the node and discards its keys, which revokes every token it
// issued. It is idempotent and returns within a bounded time.
func (n *Node) Close() error {
	n.shutdown(StateStopped)
	<-n.done
	return n.closeErr
}

func (n *Node) shutdown(final State) {
	n.closeOnce.Do(func() {
		n.mu.Lock()
		n.state = final
		if n.timer != nil {
			n.timer.Stop()
		}
		srv := n.srv
		n.mu.Unlock()

		// Cancelling first makes in-flight dials and proxies unwind while the
		// server is torn down.
		n.cancel()
		if srv != nil {
			errc := make(chan error, 1)
			go func() { errc <- srv.Close() }()
			select {
			case err := <-errc:
				n.closeErr = err
			case <-time.After(closeTimeout):
				n.closeErr = errors.New("exitnode: server close timed out")
			}
		}
		// Drop server and key references so private, preshared, and guest keys
		// are no longer reachable after shutdown. Aggregate counters stay readable.
		n.mu.Lock()
		n.srv = nil
		n.peerKey = nil
		n.cfg.Approved = nil
		n.allowed = nil
		n.openAdmitted = nil
		n.denied = nil
		n.revoked = nil
		n.pending = nil
		n.peers = nil
		n.peerFlows = nil
		n.mu.Unlock()
		close(n.done)
	})
}

// expired checks both the monotonic reading and the wall clock (Round(0)).
// Monotonic clocks pause during Android deep sleep / Doze, so checking the wall
// clock as well ensures a timed share cannot outlive its displayed end time.
func (n *Node) expired() bool {
	if n.expires.IsZero() {
		return false
	}
	now := n.now()
	return !now.Before(n.expires) || !now.Round(0).Before(n.expires.Round(0))
}

func (n *Node) running() bool {
	n.mu.Lock()
	if n.state != StateRunning {
		n.mu.Unlock()
		return false
	}
	exp := n.expired()
	n.mu.Unlock()
	if exp {
		go n.shutdown(StateExpired)
		return false
	}
	return true
}

// ---- admission --------------------------------------------------------------

// admit is the server's AllowClient hook. It is called about once a second per
// retrying device, so it must stay cheap, and it must not block.
func (n *Node) admit(k key.NodePublic) bool {
	if !n.running() {
		return false
	}
	var evicted key.NodePublic
	var srv *tailcat.Server
	defer func() {
		// A forgotten open key may still be configured as a WireGuard peer.
		// Drop it so no live peer is left that admission no longer tracks.
		// Async and outside n.mu: this runs inside the server's AllowClient
		// hook, and DisconnectClient takes the server's own lock.
		if !evicted.IsZero() && srv != nil {
			go srv.DisconnectClient(evicted)
		}
	}()
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.state != StateRunning || n.expired() {
		return false
	}
	srv = n.srv
	if _, ok := n.allowed[k]; ok {
		if _, open := n.openAdmitted[k]; open {
			n.openAdmitted[k] = n.now()
		}
		return true
	}
	// Host refusals apply in every admission mode, open included.
	if _, ok := n.revoked[k]; ok {
		return false
	}
	if _, ok := n.denied[k]; ok {
		return false
	}
	if n.cfg.Admission == AdmitOpen {
		ok, ev := n.admitOpenLocked(k, n.now())
		evicted = ev
		return ok
	}
	now := n.now()
	n.prunePendingLocked(now)
	if p, ok := n.pending[k]; ok {
		p.lastSeen = now
		return false
	}
	if len(n.pending) >= maxPending {
		n.evictOldestPendingLocked()
	}
	n.pending[k] = &pendingPeer{firstSeen: now, lastSeen: now}
	return false
}

// admitOpenLocked admits a token holder while keeping the remembered keys
// bounded. Only idle, open-admitted keys can be evicted: an active flow and a
// key the host approved are never forgotten under it.
// It returns the key it evicted to make room, if any, so the caller can drop
// that peer from the server once n.mu is released.
func (n *Node) admitOpenLocked(k key.NodePublic, now time.Time) (bool, key.NodePublic) {
	if _, ok := n.allowed[k]; ok {
		if _, open := n.openAdmitted[k]; open {
			n.openAdmitted[k] = now
		}
		return true, key.NodePublic{}
	}
	var evicted key.NodePublic
	if len(n.openAdmitted) >= maxOpenAdmitted {
		ev, ok := n.evictOpenLocked()
		if !ok {
			return false, key.NodePublic{}
		}
		evicted = ev
	}
	n.allowed[k] = struct{}{}
	n.openAdmitted[k] = now
	return true, evicted
}

func (n *Node) evictOpenLocked() (key.NodePublic, bool) {
	var oldest key.NodePublic
	var at time.Time
	found := false
	for k, seen := range n.openAdmitted {
		if p := n.peers[k]; p != nil && p.activeTCP.Load()+p.activeUDP.Load() > 0 {
			continue
		}
		if !found || seen.Before(at) {
			oldest, at, found = k, seen, true
		}
	}
	if !found {
		return key.NodePublic{}, false
	}
	delete(n.openAdmitted, oldest)
	delete(n.allowed, oldest)
	delete(n.peers, oldest)
	return oldest, true
}

func (n *Node) prunePendingLocked(now time.Time) {
	for k, p := range n.pending {
		if now.Sub(p.lastSeen) > pendingTTL {
			delete(n.pending, k)
		}
	}
}

func (n *Node) evictOldestPendingLocked() {
	var oldest key.NodePublic
	var at time.Time
	first := true
	for k, p := range n.pending {
		if first || p.lastSeen.Before(at) {
			oldest, at, first = k, p.lastSeen, false
		}
	}
	if !first {
		delete(n.pending, oldest)
	}
}

// Approve admits a device. The device's next connection attempt, which it
// makes within about a second, succeeds.
func (n *Node) Approve(k key.NodePublic) error {
	if k.IsZero() {
		return errors.New("exitnode: empty device key")
	}
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.state != StateRunning {
		return errors.New("exitnode: session is over")
	}
	delete(n.pending, k)
	delete(n.denied, k)
	delete(n.revoked, k)
	delete(n.openAdmitted, k)
	n.allowed[k] = struct{}{}
	return nil
}

// Deny refuses a pending device for the rest of the session, so it stops
// appearing as a request.
func (n *Node) Deny(k key.NodePublic) {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.state != StateRunning {
		return
	}
	delete(n.pending, k)
	n.denyLocked(k)
}

// denyLocked records a refusal, forgetting the oldest one when full. A
// forgotten device simply reappears as pending.
func (n *Node) denyLocked(k key.NodePublic) {
	if _, ok := n.denied[k]; !ok && len(n.denied) >= maxDenied {
		var oldest key.NodePublic
		var at time.Time
		first := true
		for dk, t := range n.denied {
			if first || t.Before(at) {
				oldest, at, first = dk, t, false
			}
		}
		delete(n.denied, oldest)
	}
	n.denied[k] = n.now()
}

// Revoke removes a device, cancels all of its active TCP/UDP flows so its
// slots are freed immediately, and drops its WireGuard connection. Admission is
// withdrawn before the disconnect, as the library requires, so it cannot
// reconnect.
func (n *Node) Revoke(k key.NodePublic) bool {
	n.mu.Lock()
	if n.state != StateRunning {
		n.mu.Unlock()
		return false
	}
	_, was := n.allowed[k]
	delete(n.allowed, k)
	delete(n.openAdmitted, k)
	delete(n.pending, k)
	delete(n.denied, k)
	delete(n.peers, k)
	n.revoked[k] = struct{}{}
	var cancels []context.CancelFunc
	if flows := n.peerFlows[k]; len(flows) > 0 {
		cancels = make([]context.CancelFunc, 0, len(flows))
		for _, cancel := range flows {
			cancels = append(cancels, cancel)
		}
		delete(n.peerFlows, k)
	}
	srv := n.srv
	n.mu.Unlock()

	for _, cancel := range cancels {
		cancel()
	}
	dropped := false
	if srv != nil {
		dropped = srv.DisconnectClient(k)
	}
	return was || dropped || len(cancels) > 0
}

// ParseDeviceKey accepts "nodekey:<64 hex>" or bare 64 hex.
func ParseDeviceKey(s string) (key.NodePublic, error) {
	s = strings.TrimSpace(s)
	if !strings.HasPrefix(s, "nodekey:") {
		s = "nodekey:" + s
	}
	var k key.NodePublic
	if err := k.UnmarshalText([]byte(s)); err != nil {
		return key.NodePublic{}, errors.New("exitnode: invalid device key")
	}
	if k.IsZero() {
		return key.NodePublic{}, errors.New("exitnode: invalid device key")
	}
	return k, nil
}

// ---- forwarding -------------------------------------------------------------

func (n *Node) onTCPForward(dst netip.AddrPort) func(net.Conn) {
	if !n.running() {
		return nil
	}
	if !n.destinationAllowed(dst) {
		n.rejPolicy.Add(1)
		return nil // the library answers with a reset
	}
	return func(c net.Conn) { n.serveTCP(c, dst) }
}

func (n *Node) onUDPForward(dst netip.AddrPort) func(tailcat.ConnPacketConn) {
	if !n.running() {
		return nil
	}
	if !n.destinationAllowed(dst) {
		n.rejPolicy.Add(1)
		return nil // the flow is dropped
	}
	return func(c tailcat.ConnPacketConn) { n.serveUDP(c, dst) }
}

// destinationAllowed applies the fixed policy and, unless a test opted in,
// refuses the host's own addresses and on-link LAN prefixes.
func (n *Node) destinationAllowed(dst netip.AddrPort) bool {
	if checkDestination(dst, n.cfg.AllowLocalDestinations) != nil {
		return false
	}
	if !n.cfg.AllowLocalDestinations && n.local.contains(dst.Addr()) {
		return false
	}
	return true
}

// peer returns the counters for the device behind remote, creating them on
// first use. An unresolvable device is accounted under the zero key.
func (n *Node) peer(remote net.Addr) *peerStats {
	n.mu.Lock()
	pk := n.peerKey
	n.mu.Unlock()
	var k key.NodePublic
	if pk != nil {
		k, _ = pk(remote)
	}
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.peers == nil {
		return &peerStats{firstSeen: n.now()}
	}
	return n.peerLocked(k)
}

func (n *Node) peerLocked(k key.NodePublic) *peerStats {
	p, ok := n.peers[k]
	if !ok {
		if len(n.peers) >= maxPeerRecords {
			n.evictIdlePeerLocked()
		}
		p = &peerStats{firstSeen: n.now()}
		n.peers[k] = p
	}
	p.lastActive.Store(n.now().Unix())
	return p
}

// beginPeerFlow resolves the peer behind remote, rejects revoked peers, and
// registers a per-flow context that Revoke cancels immediately.
func (n *Node) beginPeerFlow(remote net.Addr) (*peerStats, context.Context, func(), bool) {
	n.mu.Lock()
	pk := n.peerKey
	n.mu.Unlock()
	var k key.NodePublic
	if pk != nil {
		k, _ = pk(remote)
	}
	n.mu.Lock()
	if n.state != StateRunning || n.expired() || n.peers == nil {
		n.mu.Unlock()
		return nil, nil, nil, false
	}
	if !k.IsZero() {
		if _, revoked := n.revoked[k]; revoked {
			n.mu.Unlock()
			return nil, nil, nil, false
		}
	}
	p := n.peerLocked(k)
	flowCtx, flowCancel := context.WithCancel(n.ctx)
	n.nextFlowID++
	id := n.nextFlowID
	flows := n.peerFlows[k]
	if flows == nil {
		flows = make(map[uint64]context.CancelFunc)
		n.peerFlows[k] = flows
	}
	flows[id] = flowCancel
	n.mu.Unlock()

	cleanup := func() {
		flowCancel()
		n.mu.Lock()
		if flows := n.peerFlows[k]; flows != nil {
			delete(flows, id)
			if len(flows) == 0 {
				delete(n.peerFlows, k)
			}
		}
		n.mu.Unlock()
	}
	return p, flowCtx, cleanup, true
}

// evictIdlePeerLocked drops the oldest display record that is neither
// approved nor carrying a flow. Admitted keys and active flows keep theirs.
func (n *Node) evictIdlePeerLocked() {
	var oldest key.NodePublic
	var at int64
	found := false
	for k, p := range n.peers {
		if k.IsZero() || p.activeTCP.Load()+p.activeUDP.Load() > 0 {
			continue
		}
		if _, allowed := n.allowed[k]; allowed {
			continue
		}
		if !found || p.lastActive.Load() < at {
			oldest, at, found = k, p.lastActive.Load(), true
		}
	}
	if found {
		delete(n.peers, oldest)
	}
}

func acquire(slots chan struct{}) bool {
	select {
	case slots <- struct{}{}:
		return true
	default:
		return false
	}
}

func release(slots chan struct{}) { <-slots }

func (n *Node) serveTCP(c net.Conn, dst netip.AddrPort) {
	if !acquire(n.tcpSlots) {
		n.rejCap.Add(1)
		c.Close()
		return
	}
	defer release(n.tcpSlots)

	p, flowCtx, finishFlow, ok := n.beginPeerFlow(c.RemoteAddr())
	if !ok {
		c.Close()
		return
	}
	defer finishFlow()

	n.activeTCP.Add(1)
	p.activeTCP.Add(1)
	n.totalTCP.Add(1)
	p.flows.Add(1)
	defer func() { n.activeTCP.Add(-1); p.activeTCP.Add(-1) }()

	ctx, cancel := context.WithTimeout(flowCtx, tcpDialTimeout)
	remote, err := n.dialer.DialContext(ctx, "tcp", dst.String())
	cancel()
	if err != nil {
		// A failed dial closes the flow; success is never synthesized.
		n.rejDial.Add(1)
		c.Close()
		return
	}
	n.proxyTCP(flowCtx, c, remote, p)
}

// proxyTCP copies both directions, forwards half-close, and tears the pair
// down when the node stops or the peer is revoked.
func (n *Node) proxyTCP(flowCtx context.Context, peer, remote net.Conn, p *peerStats) {
	stop := context.AfterFunc(flowCtx, func() { peer.Close(); remote.Close() })
	defer stop()

	var wg sync.WaitGroup
	wg.Add(2)
	abort := func() { peer.Close(); remote.Close() }
	cp := func(dst, src net.Conn, total, per *atomic.Uint64) {
		defer wg.Done()
		buf := make([]byte, 32<<10)
		for {
			nr, rerr := src.Read(buf)
			if nr > 0 {
				nw, werr := dst.Write(buf[:nr])
				total.Add(uint64(nw))
				per.Add(uint64(nw))
				p.lastActive.Store(n.now().Unix())
				if werr != nil {
					// The other direction would otherwise block in Read
					// forever, holding a goroutine and a TCP slot.
					abort()
					return
				}
			}
			if rerr == nil {
				continue
			}
			if !errors.Is(rerr, io.EOF) {
				abort()
				return
			}
			// Clean EOF: forward the half-close and let the other
			// direction finish.
			if cw, ok := dst.(interface{ CloseWrite() error }); ok {
				if cw.CloseWrite() != nil {
					abort()
				}
			} else {
				dst.Close()
			}
			return
		}
	}
	go cp(remote, peer, &n.bytesFromPeers, &p.fromPeer)
	go cp(peer, remote, &n.bytesToPeer, &p.toPeer)
	wg.Wait()
	peer.Close()
	remote.Close()
}

func (n *Node) serveUDP(c tailcat.ConnPacketConn, dst netip.AddrPort) {
	if !acquire(n.udpSlots) {
		n.rejCap.Add(1)
		c.Close()
		return
	}
	defer release(n.udpSlots)

	p, flowCtx, finishFlow, ok := n.beginPeerFlow(c.RemoteAddr())
	if !ok {
		c.Close()
		return
	}
	defer finishFlow()

	n.activeUDP.Add(1)
	p.activeUDP.Add(1)
	n.totalUDP.Add(1)
	p.flows.Add(1)
	defer func() { n.activeUDP.Add(-1); p.activeUDP.Add(-1) }()

	ctx, cancel := context.WithTimeout(flowCtx, udpDialTimeout)
	remote, err := n.dialer.DialContext(ctx, "udp", dst.String())
	cancel()
	if err != nil {
		n.rejDial.Add(1)
		c.Close()
		return
	}
	stop := context.AfterFunc(flowCtx, func() { c.Close(); remote.Close() })
	defer stop()

	done := make(chan struct{}, 2)
	pump := func(dst, src net.Conn, total, per *atomic.Uint64) {
		defer func() { done <- struct{}{} }()
		buf := make([]byte, 2048)
		for {
			nr, err := src.Read(buf)
			if err != nil {
				return
			}
			if nr > tailcat.MaxUDPPayload {
				// A datagram that cannot fit the tunnel is dropped and
				// counted in either direction; it does not end the flow.
				// Forwarding a truncated prefix would corrupt the payload.
				n.udpOversizeDrop.Add(1)
				continue
			}
			nw, err := dst.Write(buf[:nr])
			total.Add(uint64(nw))
			per.Add(uint64(nw))
			p.lastActive.Store(n.now().Unix())
			if err != nil {
				return
			}
		}
	}
	go pump(remote, c, &n.bytesFromPeers, &p.fromPeer)
	go pump(c, remote, &n.bytesToPeer, &p.toPeer)
	<-done
	c.Close()
	remote.Close()
	<-done
}
