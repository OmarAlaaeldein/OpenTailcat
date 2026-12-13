package engine

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"log"
	"math"
	"net"
	"net/netip"
	"os"
	"reflect"
	"runtime"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tailcfg"
)

// TunnelClient abstracts the native WireGuard / Magicsock client for injection in testing.
type TunnelClient interface {
	DialTCP(ctx context.Context, dst netip.AddrPort) (net.Conn, error)
	DialUDP(ctx context.Context, dst netip.AddrPort) (net.Conn, error)
	Close() error
}

// TunBridge manages bidirectional packet pumping between the Android TUN descriptor
// and the Tailcat data plane / exit node using a unified gVisor proxy stack.
type TunBridge struct {
	sessionID  int64
	tunFile    *os.File
	client     TunnelClient
	token      *ParsedToken
	transport  string
	rttMs      int64
	mtu        int
	tcpOnly    atomic.Bool
	ipv6Egress atomic.Bool
	// countryBlock is the destination list snapshotted at attach (nil blocks
	// nothing). It is immutable once stored.
	countryBlock atomic.Pointer[countryBlocklist]

	// udpUnanswered counts UDP flows in a row that ended without a reply;
	// udpRelatching guards the probe it starts (noteUDPFlowEnded).
	udpUnanswered atomic.Int32
	udpRelatching atomic.Bool
	ipv6Reprobing atomic.Bool

	ctx    context.Context
	cancel context.CancelFunc

	// Protocol and drop metrics
	tcpPackets       atomic.Int64
	udpPackets       atomic.Int64
	dnsQueries       atomic.Int64 // plain DNS forwarded: UDP/53 datagrams + TCP/53 connections
	malformedIP      atomic.Int64
	mtuExceeded      atomic.Int64
	queueExhaustion  atomic.Int64
	policyRejections atomic.Int64
	udpEvictions     atomic.Int64 // idle UDP flows evicted to admit new ones
	linkQueueDrops   atomic.Int64 // gVisor packets dropped on a full queue to the TUN writer

	// ICMP error rate limit (errors per wall-clock second).
	icmpErrSecond atomic.Int64
	icmpErrCount  atomic.Int32

	// TUN interface counters
	txBytes    atomic.Int64
	rxBytes    atomic.Int64
	lastTx     int64
	lastRx     int64
	lastTime   time.Time
	txRateKbps atomic.Int64
	rxRateKbps atomic.Int64

	rttMu       sync.Mutex
	rttSamples  []int64
	rttSampling atomic.Bool

	// Egress probe audit results
	egressIP        atomic.Value // string
	egressTimestamp atomic.Int64 // unix seconds
	egressErr       atomic.Value // string

	dnsConfig atomic.Pointer[DNSConfig]

	netstack   *netstackProxy
	tunWriteMu sync.Mutex

	startMu  sync.Mutex
	started  bool
	closed   atomic.Bool
	wg       sync.WaitGroup
	readDone chan struct{}

	pumpDeadMu    sync.Mutex
	onPumpDead    func(error)
	onHealth      func()
	startupFailed atomic.Bool
	discoFresh    atomic.Bool // true after a successful live DiscoPing
	// lastDiscoOK is the unix second of the last gateway reply: the bridge
	// start (prepare just reached the gateway) or a successful DiscoPing.
	lastDiscoOK atomic.Int64
	// liveDerp is the region the running client reports relaying through,
	// sampled with the RTT probe. It is nil until the first sample, and
	// GetStats falls back to the token's embedded map while it is.
	liveDerp atomic.Pointer[derpRegionInfo]
}

// derpRegionInfo is a snapshot of the region the live client relays through.
// It is copied out of the client rather than referenced, so telemetry never
// reads upstream state that a reconnect could mutate.
type derpRegionInfo struct {
	id   int
	code string
	name string
}

// derpRegionReporter is implemented by the live tailcat client. The token's
// embedded region map describes what the gateway advertised; this reports the
// region the running client actually uses.
type derpRegionReporter interface {
	DERPRegion() *tailcfg.DERPRegion
}

// DNSConfig defines the active DNS resolver policy and optional forced resolver destination.
type DNSConfig struct {
	Policy    string         // "PROFILE_RESOLVER" (default) or "FORCED_RESOLVER"
	ForcedDNS netip.AddrPort // non-zero if Policy is FORCED_RESOLVER
}

// SetDNSConfig updates the active DNS policy and forced destination atomically.
func (b *TunBridge) SetDNSConfig(cfg DNSConfig) {
	b.dnsConfig.Store(&cfg)
}

// GetDNSConfig returns the current active DNS configuration, or nil if unset.
func (b *TunBridge) GetDNSConfig() *DNSConfig {
	return b.dnsConfig.Load()
}

// defaultTunnelMTU is the fail-closed TUN/netstack MTU when Android does not
// supply a profile MTU. 1280 is the IPv6 minimum and the safe mobile default.
const (
	defaultTunnelMTU = 1280
	minTunnelMTU     = 1280
	maxTunnelMTU     = 1500
)

// newTunBridge creates a new packet bridge using a duplicated TUN file descriptor.
// mtu <= 0 selects defaultTunnelMTU.
func newTunBridge(
	tunFD int,
	client TunnelClient,
	token *ParsedToken,
	transport string,
	rttMs int64,
	sessionID int64,
	parentCtx context.Context,
	mtu int,
) (*TunBridge, error) {
	if tunFD < 0 {
		return nil, errors.New("invalid tun file descriptor")
	}

	dupFD, err := syscall.Dup(tunFD)
	if err != nil {
		return nil, fmt.Errorf("dup tun fd: %w", err)
	}
	// Android hands over a blocking fd. A blocking os.File bypasses the
	// runtime poller, so Close cannot interrupt a pending Read and Stop would
	// leak the reader until its timeout. Non-blocking makes it pollable.
	if err := syscall.SetNonblock(dupFD, true); err != nil {
		syscall.Close(dupFD)
		return nil, fmt.Errorf("set tun fd non-blocking: %w", err)
	}

	tunFile := os.NewFile(uintptr(dupFD), "tun")
	if tunFile == nil {
		syscall.Close(dupFD)
		return nil, errors.New("failed to wrap duplicated tun fd in os.File")
	}

	if parentCtx == nil {
		parentCtx = context.Background()
	}
	ctx, cancel := context.WithCancel(parentCtx)

	if mtu < minTunnelMTU {
		mtu = defaultTunnelMTU
	}
	if mtu > maxTunnelMTU {
		mtu = maxTunnelMTU
	}

	b := &TunBridge{
		sessionID: sessionID,
		tunFile:   tunFile,
		client:    client,
		token:     token,
		transport: transport,
		rttMs:     rttMs,
		mtu:       mtu,
		ctx:       ctx,
		cancel:    cancel,
		lastTime:  time.Now(),
		readDone:  make(chan struct{}),
	}
	b.lastDiscoOK.Store(time.Now().Unix())
	if rttMs > 0 {
		b.rttSamples = []int64{rttMs}
		// prepare already completed a live DiscoPing; seed freshness so the
		// first stats sample does not report a false discoStale/DEGRADED flap.
		b.discoFresh.Store(true)
	}

	netstack, err := newNetstackProxy(b)
	if err != nil {
		_ = tunFile.Close()
		cancel()
		return nil, fmt.Errorf("create gVisor netstack proxy: %w", err)
	}
	b.netstack = netstack

	return b, nil
}

func signalReady(ch chan struct{}) {
	if ch == nil {
		return
	}
	select {
	case <-ch:
	default:
		close(ch)
	}
}

func (b *TunBridge) setOnPumpDead(fn func(error)) {
	b.pumpDeadMu.Lock()
	b.onPumpDead = fn
	b.pumpDeadMu.Unlock()
}

func (b *TunBridge) reportPumpDead(err error) {
	if b == nil || err == nil || b.closed.Load() {
		return
	}
	if b.ctx != nil && b.ctx.Err() != nil {
		return
	}
	b.startupFailed.Store(true)
	b.discoFresh.Store(false)
	b.pumpDeadMu.Lock()
	fn := b.onPumpDead
	b.pumpDeadMu.Unlock()
	if fn != nil {
		fn(err)
	}
}

// recoverPump converts a pump-loop panic into a fail-closed FAILED signal via
// the existing reportPumpDead path instead of aborting the process.
func (b *TunBridge) recoverPump(name string) {
	if r := recover(); r != nil {
		err := fmt.Errorf("%s pump panic: %v @ %s", name, r, panicSite())
		log.Printf("Tailcat %s", err.Error())
		if b == nil {
			return
		}
		b.reportPumpDead(err)
	}
}

// recoverPumpLogOnly contains a panic in a non-required loop (egress audit,
// UDP re-probe) without marking the session FAILED.
func (b *TunBridge) recoverPumpLogOnly(name string) {
	if r := recover(); r != nil {
		log.Printf("Tailcat %s pump panic (contained, session kept): %v @ %s", name, r, panicSite())
	}
}

// panicSite names the innermost non-runtime function active when a panic is
// recovered, so contained pump/flow reports point at the faulting code instead
// of runtime.panicmem / gopanic frames. Anonymous defer wrappers (.funcN) are
// skipped when a named caller is available.
func panicSite() string {
	var pcs [16]uintptr
	n := runtime.Callers(3, pcs[:])
	if n == 0 {
		return "unknown"
	}
	frames := runtime.CallersFrames(pcs[:n])
	fallback := ""
	for {
		frame, more := frames.Next()
		fn := frame.Function
		if fn == "" {
			if !more {
				break
			}
			continue
		}
		base := fn
		if i := strings.LastIndex(fn, "/"); i >= 0 {
			base = fn[i+1:]
		}
		// Match helper names exactly on the base (do not use Contains("panicSite"),
		// which would also skip panicSiteHelper).
		if strings.HasPrefix(fn, "runtime.") ||
			base == "panicSite" ||
			strings.HasSuffix(base, ".panicSite") ||
			strings.Contains(base, "recoverFlow") ||
			strings.Contains(base, "recoverPump") {
			if !more {
				break
			}
			continue
		}
		if strings.Contains(fn, ".func") {
			if fallback == "" {
				fallback = fn
			}
			if !more {
				break
			}
			continue
		}
		return fn
	}
	if fallback != "" {
		return fallback
	}
	return "unknown"
}

// closeConn closes c only when it is a usable (non-nil, non-typed-nil) Conn.
// A plain `c != nil` check is true for typed-nil interfaces and Close panics.
func closeConn(c net.Conn) {
	if !isNilConn(c) {
		_ = c.Close()
	}
}

// isNilConn reports whether a dialed connection is unusable: either a nil
// interface or a typed-nil pointer inside the interface. Upstream dials must
// return (nil, err) on failure, but a (nil, nil) result dereferences to a
// "tcp proxy panic: invalid memory address" on flow teardown, so every dial
// consumption site rejects it fail-closed before tracking or copying.
func isNilConn(c net.Conn) bool {
	if c == nil {
		return true
	}
	v := reflect.ValueOf(c)
	switch v.Kind() {
	case reflect.Chan, reflect.Func, reflect.Interface, reflect.Map, reflect.Ptr, reflect.Slice:
		return v.IsNil()
	default:
		return false
	}
}

// Start launches the background packet pumps and returns after required loops are entered.
func (b *TunBridge) Start() error {
	tunReady := make(chan struct{})
	gvisorReady := make(chan struct{})
	udpReady := make(chan struct{})
	healthReady := make(chan struct{})

	b.startMu.Lock()
	if b.closed.Load() {
		b.startMu.Unlock()
		return context.Canceled
	}
	b.started = true
	b.wg.Add(5)
	b.startMu.Unlock()

	go func() {
		defer close(b.readDone)
		defer b.wg.Done()
		defer b.recoverPump("tun read")
		b.reportPumpDead(b.readLoop(tunReady))
	}()

	go func() {
		defer b.wg.Done()
		defer b.recoverPump("gvisor output")
		b.reportPumpDead(b.netstack.writeLoop(gvisorReady))
	}()

	go func() {
		defer b.wg.Done()
		defer b.recoverPump("udp gc")
		b.netstack.cleanupIdleUDPFlows(udpReady)
	}()

	go func() {
		defer b.wg.Done()
		defer b.recoverPump("health/rate")
		b.rateCalcLoop(healthReady)
	}()

	go func() {
		defer b.wg.Done()
		defer b.recoverPumpLogOnly("egress probe")
		b.egressProbeLoop()
	}()

	timer := time.NewTimer(2 * time.Second)
	defer timer.Stop()
	for _, ch := range []chan struct{}{tunReady, gvisorReady, udpReady, healthReady} {
		select {
		case <-ch:
			if b.startupFailed.Load() {
				return errors.New("packet pump failed during startup")
			}
		case <-b.ctx.Done():
			return b.ctx.Err()
		case <-timer.C:
			return errors.New("timeout starting packet bridge pumps")
		}
	}
	// Give an immediately-EOF reader a chance to fail after signaling ready
	// before we publish RUNNING (AUDIT H3).
	time.Sleep(20 * time.Millisecond)
	if b.startupFailed.Load() || b.closed.Load() || b.ctx.Err() != nil {
		return errors.New("packet pump failed during startup")
	}
	return nil
}

// Stop terminates packet pumps and closes open descriptors.
func (b *TunBridge) Stop() error {
	b.startMu.Lock()
	if b.closed.Swap(true) {
		b.startMu.Unlock()
		return nil
	}
	started := b.started
	b.startMu.Unlock()

	b.cancel()
	// Closing the pollable TUN file wakes the reader immediately.
	if b.tunFile != nil {
		b.tunFile.Close()
	}

	// Wait for readLoop to finish injecting packets before destroying the
	// gVisor stack, then close netstack and wait for remaining pumps within one
	// bounded deadline.
	done := make(chan struct{})
	go func() {
		defer close(done)
		defer func() {
			if r := recover(); r != nil {
				log.Printf("Tailcat bridge stop panic (contained): %v @ %s", r, panicSite())
			}
		}()
		if started && b.readDone != nil {
			timer := time.NewTimer(stopWaitTimeout / 2)
			select {
			case <-b.readDone:
				timer.Stop()
			case <-timer.C:
			}
		}
		if b.netstack != nil {
			b.netstack.Close()
		}
		b.wg.Wait()
	}()
	timer := time.NewTimer(stopWaitTimeout)
	defer timer.Stop()
	select {
	case <-done:
		return nil
	case <-timer.C:
		return errors.New("timeout waiting for packet pumps to stop")
	}
}

func (b *TunBridge) readLoop(ready chan struct{}) error {
	defer b.recoverPump("tun read")
	buf := make([]byte, 65535)
	signalReady(ready)
	for {
		select {
		case <-b.ctx.Done():
			return nil
		default:
		}

		n, err := b.tunFile.Read(buf)
		if err != nil {
			if b.closed.Load() || b.ctx.Err() != nil {
				return nil
			}
			if errors.Is(err, syscall.EAGAIN) || errors.Is(err, syscall.EWOULDBLOCK) {
				time.Sleep(time.Millisecond)
				continue
			}
			if errors.Is(err, io.EOF) || errors.Is(err, os.ErrClosed) {
				return err
			}
			return err
		}

		if n <= 0 {
			continue
		}

		b.txBytes.Add(int64(n))
		b.handleOutboundPacket(buf[:n])
	}
}

func (b *TunBridge) handleOutboundPacket(pkt []byte) {
	if len(pkt) < 20 {
		b.malformedIP.Add(1)
		return
	}

	version := pkt[0] >> 4
	switch version {
	case 4:
		ihl := int(pkt[0]&0x0f) * 4
		if ihl < 20 || len(pkt) < ihl {
			b.malformedIP.Add(1)
			return
		}
		if b.mtu > 0 && len(pkt) > b.mtu {
			b.mtuExceeded.Add(1)
			if ipv4DontFragment(pkt) {
				mtu := b.mtu
				if pkt[9] == 17 { // UDP must also fit the tunnel
					mtu = min(mtu, ipv4UDPTunnelMTU(pkt))
				}
				b.writeIPv4FragNeeded(pkt, mtu)
			}
			return
		}
		b.handleIPv4(pkt)
	case 6:
		if len(pkt) < 40 {
			b.malformedIP.Add(1)
			return
		}
		if b.mtu > 0 && len(pkt) > b.mtu {
			b.mtuExceeded.Add(1)
			b.writeICMPv6PacketTooBig(pkt, ipv6MinMTU)
			return
		}
		b.handleIPv6(pkt)
	default:
		b.malformedIP.Add(1)
	}
}

const ipv6MinMTU = 1280

func ipv4DontFragment(pkt []byte) bool {
	return len(pkt) >= 20 && pkt[6]&0x40 != 0
}

// ipv4Fragment reports a packet with More Fragments set or a non-zero
// fragment offset.
func ipv4Fragment(pkt []byte) bool {
	return len(pkt) >= 20 && binary.BigEndian.Uint16(pkt[6:8])&0x3fff != 0
}

// ipv4UDPTunnelMTU is the IPv4 packet size at which pkt's UDP payload
// reaches the tunnel limit (1260 without IP options).
func ipv4UDPTunnelMTU(pkt []byte) int {
	return int(pkt[0]&0x0f)*4 + 8 + maxTunnelUDPPayload
}

// dropOversizeUDP refuses an unfragmented UDP datagram whose payload the
// tunnel cannot carry, and reports the usable size to the sender (ICMP
// Fragmentation Needed for IPv4 with DF, Packet Too Big for IPv6) so path
// MTU discovery and QUIC adapt instead of retransmitting into a blackhole.
// Fragmented datagrams are checked after reassembly in runUDPFlow.
func (b *TunBridge) dropOversizeUDP(pkt []byte, l4off int, isIPv6 bool) bool {
	if len(pkt)-l4off-8 <= maxTunnelUDPPayload {
		return false
	}
	b.mtuExceeded.Add(1)
	if isIPv6 {
		b.writeICMPv6PacketTooBig(pkt, ipv6MinMTU)
	} else if ipv4DontFragment(pkt) {
		b.writeIPv4FragNeeded(pkt, ipv4UDPTunnelMTU(pkt))
	}
	return true
}

func (b *TunBridge) handleIPv4(pkt []byte) {
	ihl := int(pkt[0]&0x0f) * 4
	if len(pkt) < ihl || ihl < 20 {
		b.malformedIP.Add(1)
		return
	}

	protocol := pkt[9]
	fragment := ipv4Fragment(pkt)

	switch protocol {
	case 1: // ICMP
		// Tailcat carries only TCP and UDP. Answering echo locally would
		// report every host as reachable in about 0 ms, so ICMP is dropped
		// like ICMPv6.
		b.policyRejections.Add(1)
	case 6: // TCP
		b.tcpPackets.Add(1)
		b.netstack.inject(pkt, false)
	case 17: // UDP
		b.udpPackets.Add(1)
		if !fragment && len(pkt) >= ihl+8 && b.dropOversizeUDP(pkt, ihl, false) {
			return
		}
		b.netstack.inject(pkt, false)
	default:
		b.netstack.inject(pkt, false)
	}
}

func (b *TunBridge) handleIPv6(pkt []byte) {
	if len(pkt) < 40 {
		b.malformedIP.Add(1)
		return
	}
	nextHeader, l4off, fragment, ok := ipv6FinalNextHeader(pkt)
	if !ok {
		b.malformedIP.Add(1)
		return
	}
	switch nextHeader {
	case 58:
		b.policyRejections.Add(1)
		return
	case 6:
		b.tcpPackets.Add(1)
		b.netstack.inject(pkt, true)
	case 17:
		b.udpPackets.Add(1)
		if !fragment && len(pkt) >= l4off+8 && b.dropOversizeUDP(pkt, l4off, true) {
			return
		}
		b.netstack.inject(pkt, true)
	default:
		b.netstack.inject(pkt, true)
	}
}

// ipv6FinalNextHeader walks the extension header chain and returns the
// upper-layer protocol, its offset, and whether a Fragment header was seen
// (the upper-layer header is then absent or incomplete).
func ipv6FinalNextHeader(pkt []byte) (nh byte, off int, fragment bool, ok bool) {
	if len(pkt) < 40 {
		return 0, 0, false, false
	}
	nh = pkt[6]
	off = 40
	for i := 0; i < 8; i++ {
		switch nh {
		case 0, 43, 60:
			if len(pkt) < off+2 {
				return 0, 0, false, false
			}
			hdrLen := (int(pkt[off+1]) + 1) * 8
			if len(pkt) < off+hdrLen {
				return 0, 0, false, false
			}
			nh = pkt[off]
			off += hdrLen
		case 44:
			if len(pkt) < off+8 {
				return 0, 0, false, false
			}
			fragOff := binary.BigEndian.Uint16(pkt[off+2:off+4]) & 0xfff8
			nh = pkt[off]
			off += 8
			if fragOff != 0 {
				return nh, off, true, true
			}
			fragment = true
		case 51:
			if len(pkt) < off+2 {
				return 0, 0, false, false
			}
			hdrLen := (int(pkt[off+1]) + 2) * 4
			if len(pkt) < off+hdrLen {
				return 0, 0, false, false
			}
			nh = pkt[off]
			off += hdrLen
		default:
			return nh, off, fragment, true
		}
	}
	return 0, 0, false, false
}

// maxICMPErrorsPerSecond bounds locally generated ICMP errors.
const maxICMPErrorsPerSecond = 100

func (b *TunBridge) allowICMPError() bool {
	now := time.Now().Unix()
	if prev := b.icmpErrSecond.Load(); prev != now && b.icmpErrSecond.CompareAndSwap(prev, now) {
		b.icmpErrCount.Store(0)
	}
	return b.icmpErrCount.Add(1) <= maxICMPErrorsPerSecond
}

// isICMPv4Error reports ICMP error types, which must never trigger another
// ICMP error (RFC 1122 3.2.2).
func isICMPv4Error(icmpType byte) bool {
	switch icmpType {
	case 3, 4, 5, 11, 12:
		return true
	}
	return false
}

// writeICMPv6PacketTooBig sends an ICMPv6 Packet Too Big reporting mtu for
// pkt. The whole message stays within the IPv6 minimum MTU (RFC 4443 2.4).
func (b *TunBridge) writeICMPv6PacketTooBig(pkt []byte, mtu int) {
	if len(pkt) < 40 {
		return
	}
	if nh, off, fragment, ok := ipv6FinalNextHeader(pkt); ok && !fragment && nh == 58 && len(pkt) > off && pkt[off] < 128 {
		return // never answer an ICMPv6 error
	}
	if !b.allowICMPError() {
		return
	}
	maxBody := ipv6MinMTU - 48
	invoking := pkt
	if len(invoking) > maxBody {
		invoking = pkt[:maxBody]
	}
	reply := make([]byte, 40+8+len(invoking))
	reply[0] = 0x60
	binary.BigEndian.PutUint16(reply[4:6], uint16(8+len(invoking)))
	reply[6] = 58
	reply[7] = 64
	copy(reply[8:24], pkt[24:40])
	copy(reply[24:40], pkt[8:24])
	reply[40] = 2
	binary.BigEndian.PutUint32(reply[44:48], uint32(mtu))
	copy(reply[48:], invoking)
	pseudo := make([]byte, 40)
	copy(pseudo[0:16], reply[8:24])
	copy(pseudo[16:32], reply[24:40])
	binary.BigEndian.PutUint32(pseudo[32:36], uint32(8+len(invoking)))
	pseudo[39] = 58
	chk := checksum(pseudo, reply[40:])
	binary.BigEndian.PutUint16(reply[42:44], chk)
	_ = b.writeTunPacket(reply)
}

// writeIPv4FragNeeded sends ICMP Fragmentation Needed with next-hop mtu for
// pkt. Callers only use it for packets with DF set.
func (b *TunBridge) writeIPv4FragNeeded(pkt []byte, mtu int) {
	if len(pkt) < 20 {
		return
	}
	ihl := int(pkt[0]&0x0f) * 4
	if ihl < 20 || len(pkt) < ihl {
		return
	}
	if binary.BigEndian.Uint16(pkt[6:8])&0x1fff != 0 {
		return // only the first fragment carries the transport header
	}
	if pkt[9] == 1 && len(pkt) > ihl && isICMPv4Error(pkt[ihl]) {
		return
	}
	if !b.allowICMPError() {
		return
	}
	quoted := ihl + 8
	if quoted > len(pkt) {
		quoted = len(pkt)
	}
	total := 20 + 8 + quoted
	reply := make([]byte, total)
	reply[0] = 0x45
	binary.BigEndian.PutUint16(reply[2:4], uint16(total))
	reply[8] = 64
	reply[9] = 1
	copy(reply[12:16], pkt[16:20])
	copy(reply[16:20], pkt[12:16])
	binary.BigEndian.PutUint16(reply[10:12], checksum(reply[:20]))
	reply[20] = 3
	reply[21] = 4
	binary.BigEndian.PutUint16(reply[26:28], uint16(mtu))
	copy(reply[28:], pkt[:quoted])
	icmpChk := checksum(reply[20:])
	binary.BigEndian.PutUint16(reply[22:24], icmpChk)
	_ = b.writeTunPacket(reply)
}

// writeTunPacket writes pkt to the TUN and counts the bytes written.
//
// The two telemetry byte counters have one definition: txBytes is every byte
// read from the TUN (readLoop) and rxBytes is every byte written to it (here),
// IP headers included, whether or not the engine forwards the packet. That is
// exactly what the kernel's own counters for the TUN interface report, so the
// numbers can be checked against /proc/net/dev. They are not gateway payload
// or WireGuard bytes: packets the engine refuses (oversize, ICMP echo, policy)
// and its locally generated replies (TCP ACKs, ICMP errors) cross the TUN too.
func (b *TunBridge) writeTunPacket(pkt []byte) error {
	b.tunWriteMu.Lock()
	defer b.tunWriteMu.Unlock()
	n, err := b.tunFile.Write(pkt)
	if n > 0 {
		b.rxBytes.Add(int64(n))
	}
	return err
}

// rateKbps converts a byte count moved over elapsed into kilobits per second
// (1 kb = 1000 bits), rounded to the nearest integer. A non-positive interval
// or byte count (including a counter reset) gives 0.
func rateKbps(deltaBytes int64, elapsed time.Duration) int64 {
	if deltaBytes <= 0 || elapsed <= 0 {
		return 0
	}
	return int64(math.Round(float64(deltaBytes) * 8 / (elapsed.Seconds() * 1000)))
}

const (
	rttSampleInterval = 5 * time.Second
	rttSampleTimeout  = 2 * time.Second
	// udpProbeTimeout bounds the gateway UDP capability check. The previous 1s
	// bound could latch tcpOnly on a slow DERP-relayed mobile path even though
	// gateway UDP works, dropping all non-DNS UDP for the whole session while
	// the TCP-only speedtest stayed green.
	udpProbeTimeout = 5 * time.Second
	// udpReprobeInterval clears a stale tcpOnly latch when gateway UDP
	// recovers. Re-probing only ever re-enables gateway-proxied UDP via
	// Client.DialUDP, never direct OS sockets.
	udpReprobeInterval = 30 * time.Second
)

type discoPinger interface {
	DiscoPing(context.Context) (*ipnstate.PingResult, error)
}

func (b *TunBridge) rateCalcLoop(ready chan struct{}) {
	defer b.recoverPump("health/rate")
	ticker := time.NewTicker(1 * time.Second)
	defer ticker.Stop()
	signalReady(ready)
	if b.onHealth != nil {
		b.onHealth()
	}
	var lastRTTSample time.Time
	var lastUDPReprobe time.Time
	lastIPv6Reprobe := time.Now()

	for {
		select {
		case <-b.ctx.Done():
			return
		case t := <-ticker.C:
			// Pumps-alive heartbeat: health tracks required-loop liveness, not
			// disco freshness. Health freshness still gates Kotlin CONNECTED;
			// disco staleness is exposed separately via discoStale so callers
			// can distinguish "pumps alive, RTT stale" from a dead data plane.
			if b.onHealth != nil && !b.closed.Load() && !b.startupFailed.Load() && b.ctx != nil && b.ctx.Err() == nil {
				b.onHealth()
			}
			currentTx := b.txBytes.Load()
			currentRx := b.rxBytes.Load()

			elapsed := t.Sub(b.lastTime)
			b.txRateKbps.Store(rateKbps(currentTx-b.lastTx, elapsed))
			b.rxRateKbps.Store(rateKbps(currentRx-b.lastRx, elapsed))

			b.lastTx = currentTx
			b.lastRx = currentRx
			b.lastTime = t

			if lastRTTSample.IsZero() || t.Sub(lastRTTSample) >= rttSampleInterval {
				if !b.closed.Load() && b.rttSampling.CompareAndSwap(false, true) {
					lastRTTSample = t
					b.wg.Add(1)
					go func() {
						defer b.wg.Done()
						// RTT sampling is not a required pump: a panic here must
						// not mark the session FAILED.
						defer b.recoverPumpLogOnly("rtt sample")
						defer b.rttSampling.Store(false)
						b.sampleLiveRTT()
					}()
				}
			}

			if !b.closed.Load() && b.tcpOnly.Load() &&
				(lastUDPReprobe.IsZero() || t.Sub(lastUDPReprobe) >= udpReprobeInterval) {
				lastUDPReprobe = t
				b.wg.Add(1)
				go func() {
					defer b.wg.Done()
					b.reprobeUDP()
				}()
			}

			if !b.closed.Load() && !b.ipv6Egress.Load() &&
				t.Sub(lastIPv6Reprobe) >= ipv6EgressReprobeInterval {
				if b.ipv6Reprobing.CompareAndSwap(false, true) {
					lastIPv6Reprobe = t
					b.wg.Add(1)
					go func() {
						defer b.wg.Done()
						defer b.ipv6Reprobing.Store(false)
						b.reprobeIPv6()
					}()
				}
			}
		}
	}
}

func (b *TunBridge) sampleLiveRTT() {
	if b.client == nil {
		return
	}
	// The region is independent of the probe: sample it even when DiscoPing
	// fails, so a relayed session still reports where it is relayed through.
	if reporter, ok := b.client.(derpRegionReporter); ok {
		if reg := reporter.DERPRegion(); reg != nil {
			b.liveDerp.Store(&derpRegionInfo{
				id:   int(reg.RegionID),
				code: reg.RegionCode,
				name: reg.RegionName,
			})
		}
	}
	sampler, ok := b.client.(discoPinger)
	if !ok {
		return
	}
	ctx, cancel := context.WithTimeout(b.ctx, rttSampleTimeout)
	defer cancel()
	res, err := sampler.DiscoPing(ctx)
	if err != nil || res == nil || res.LatencySeconds <= 0 {
		// A failed DiscoPing must not kill a relayed tunnel: user traffic
		// can flow over DERP while disco probes fail. Keep the last known
		// transport and mark disco stale. Only a real required-pump exit
		// marks FAILED via reportPumpDead.
		b.discoFresh.Store(false)
		return
	}
	b.discoFresh.Store(true)
	b.lastDiscoOK.Store(time.Now().Unix())
	if b.onHealth != nil {
		b.onHealth()
	}
	transport := "DERP_RELAY"
	if res.Endpoint != "" {
		transport = "DIRECT_P2P"
	}
	b.rttMu.Lock()
	b.transport = transport
	b.rttMu.Unlock()
	b.RecordRTT(latencyMs(res.LatencySeconds))
}

// latencyMs converts a positive latency to whole milliseconds, reporting a
// sub-millisecond (same-LAN) gateway as 1 ms instead of 0 (no sample).
func latencyMs(seconds float64) int64 {
	if seconds <= 0 {
		return 0
	}
	return max(int64(seconds*1000), 1)
}

// reprobeUDP clears a stale tcpOnly latch when gateway UDP recovers.
// It only re-enables gateway-proxied UDP via Client.DialUDP; a failed probe
// keeps tcpOnly and never touches direct OS sockets.
func (b *TunBridge) reprobeUDP() {
	defer b.recoverPumpLogOnly("udp reprobe")
	if b.client == nil {
		return
	}
	prober, ok := b.client.(udpCapability)
	if !ok {
		return
	}
	ctx, cancel := context.WithTimeout(b.ctx, udpProbeTimeout)
	defer cancel()
	if prober.SupportsUDP(ctx) {
		b.tcpOnly.Store(false)
	}
}

// reprobeIPv6 clears a false ipv6Egress latch when gateway IPv6 WAN recovers.
// It probes only through Tailcat Client.DialTCP, never direct OS sockets.
func (b *TunBridge) reprobeIPv6() {
	defer b.recoverPumpLogOnly("ipv6 reprobe")
	if b.client == nil {
		return
	}
	if probeIPv6EgressAttempt(b.ctx, b.client) {
		b.ipv6Egress.Store(true)
	}
}

// GetStats returns current measured metrics from the live bridge and client.
// RecordRTT appends an RTT sample and maintains jitter statistics.
func (b *TunBridge) RecordRTT(rtt int64) {
	if rtt <= 0 {
		return
	}
	b.rttMu.Lock()
	defer b.rttMu.Unlock()
	b.rttMs = rtt
	b.rttSamples = append(b.rttSamples, rtt)
	if len(b.rttSamples) > 50 {
		b.rttSamples = b.rttSamples[len(b.rttSamples)-50:]
	}
}

func (b *TunBridge) currentRTTMs() int64 {
	b.rttMu.Lock()
	defer b.rttMu.Unlock()
	return b.rttMs
}

func (b *TunBridge) currentJitterMs() *int64 {
	b.rttMu.Lock()
	defer b.rttMu.Unlock()

	if len(b.rttSamples) < 3 {
		return nil
	}

	var sumDiff int64
	for i := 1; i < len(b.rttSamples); i++ {
		diff := b.rttSamples[i] - b.rttSamples[i-1]
		if diff < 0 {
			diff = -diff
		}
		sumDiff += diff
	}
	jitter := sumDiff / int64(len(b.rttSamples)-1)
	return &jitter
}

func (b *TunBridge) GetStats() EngineStats {
	if b.closed.Load() {
		return EngineStats{Version: 2, SessionID: b.sessionID, State: "STOPPING", Transport: "DISCONNECTED"}
	}
	regionID := 0
	if b.token != nil {
		regionID = int(b.token.RegionID)
	}
	egressIP, _ := b.egressIP.Load().(string)
	egressErr, _ := b.egressErr.Load().(string)

	b.rttMu.Lock()
	transport := b.transport
	b.rttMu.Unlock()

	stats := EngineStats{
		Version:          2,
		SessionID:        b.sessionID,
		State:            "RUNNING",
		Transport:        transport,
		TcpOnly:          b.tcpOnly.Load(),
		Ipv6Egress:       b.ipv6Egress.Load(),
		DiscoStale:       !b.discoFresh.Load(),
		LastDiscoOkSec:   b.lastDiscoOK.Load(),
		DerpRegionID:     regionID,
		TunnelEgressIP:   egressIP,
		EgressAuditError: egressErr,
		TunTxBytes:       b.txBytes.Load(),
		TunRxBytes:       b.rxBytes.Load(),
		TxRateKbps:       b.txRateKbps.Load(),
		RxRateKbps:       b.rxRateKbps.Load(),
		TCPPackets:       b.tcpPackets.Load(),
		UDPPackets:       b.udpPackets.Load(),
		DNSQueries:       b.dnsQueries.Load(),
		DropCounters: DropCounters{
			MalformedIP:      b.malformedIP.Load(),
			MTUExceeded:      b.mtuExceeded.Load(),
			QueueExhaustion:  b.queueExhaustion.Load(),
			PolicyRejections: b.policyRejections.Load(),
			UDPEvictions:     b.udpEvictions.Load(),
			LinkQueueDrops:   b.linkQueueDrops.Load(),
		},
	}
	if b.netstack != nil {
		stats.DropCounters.UDPBufferDrops = b.netstack.udpReceiveBufferDrops()
	}

	if b.egressTimestamp.Load() > 0 {
		stats.EgressAuditTimestampSec = b.egressTimestamp.Load()
	}

	// Prefer the region the running client reports: it is what actually relays
	// traffic, and it follows a mid-session switch. The token's embedded map is
	// only a description of what the gateway advertised, so it is the fallback
	// until the first RTT sample lands.
	if live := b.liveDerp.Load(); live != nil {
		stats.DerpRegionID = live.id
		stats.DerpRegionCode = live.code
		stats.DerpRegionName = live.name
	} else if b.token != nil {
		for _, reg := range b.token.Region {
			if reg != nil && int(reg.RegionID) == regionID {
				stats.DerpRegionName = reg.RegionName
				stats.DerpRegionCode = reg.RegionCode
				break
			}
		}
	}

	stats.RTTMs = b.currentRTTMs()
	stats.JitterMs = b.currentJitterMs()

	return stats
}

// checksum is the Internet checksum (RFC 1071) over parts, each of even
// length except the last. Over data that includes its checksum field it is
// 0 when the checksum is valid.
func checksum(parts ...[]byte) uint16 {
	var sum uint32
	for _, b := range parts {
		for i := 0; i < len(b)-1; i += 2 {
			sum += uint32(binary.BigEndian.Uint16(b[i : i+2]))
		}
		if len(b)%2 == 1 {
			sum += uint32(b[len(b)-1]) << 8
		}
	}
	for sum > 0xffff {
		sum = (sum >> 16) + (sum & 0xffff)
	}
	return ^uint16(sum)
}
