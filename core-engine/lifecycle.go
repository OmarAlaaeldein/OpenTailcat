package engine

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"sync"
	"sync/atomic"
	"time"

	"github.com/tailscale/tailcat"
)

type EngineState int

const (
	StateStopped EngineState = iota
	StatePreparing
	StatePrepared
	StateAttaching
	StateRunning
	StateStopping
	StateFailed
)

func (s EngineState) String() string {
	switch s {
	case StateStopped:
		return "STOPPED"
	case StatePreparing:
		return "PREPARING"
	case StatePrepared:
		return "PREPARED"
	case StateAttaching:
		return "ATTACHING"
	case StateRunning:
		return "RUNNING"
	case StateStopping:
		return "STOPPING"
	case StateFailed:
		return "FAILED"
	default:
		return "STOPPED"
	}
}

type session struct {
	id          int64
	ctx         context.Context
	cancel      context.CancelFunc
	prepareDone chan struct{}
	token       *ParsedToken
	client      preparedClient
	bridge      *TunBridge
	transport   string
	rttMs       int64
	tcpOnly     bool
	ipv6Egress  bool
	closeOnce   sync.Once
}

type TailcatCore struct {
	mu         sync.Mutex
	state      EngineState
	sess       *session
	sessionID  int64
	lastErr    string
	healthUnix atomic.Int64
	pendingDNS atomic.Pointer[DNSConfig]
	// countryBlock is the list SetCountryBlocklist installed. Unlike
	// pendingDNS it is not reset by Prepare or Stop: Kotlin sets it before
	// every start, and AttachTun snapshots it into each bridge.
	countryBlock atomic.Pointer[countryBlocklist]
	// pendingMTU is the profile TUN MTU staged by UpdateNetworkState (0 = default).
	pendingMTU atomic.Int64
	stopping   bool
	stopWait   chan struct{}
}

var globalCore = &TailcatCore{}

var stopWaitTimeout = 3 * time.Second

// recordHealth updates the heartbeat timestamp only while bridge is still the
// active session's current bridge, so a late DiscoPing from a detached or
// stopped bridge cannot re-stamp healthUnix after Stop/Detach zeroed it.
func (c *TailcatCore) recordHealth(sess *session, bridge *TunBridge) {
	if sess == nil || bridge == nil {
		return
	}
	c.mu.Lock()
	if c.sess == sess && sess.bridge == bridge &&
		(c.state == StateRunning || c.state == StateAttaching) {
		c.healthUnix.Store(time.Now().Unix())
	}
	c.mu.Unlock()
}

// markFailed fails the session only when bridge is still the session's
// current bridge, checked under the same lock that publishes bridges. A pump
// callback from a superseded bridge (the warm bridge during the routed
// re-attach) must not fail the newer attach (TLA+ finding F1).
func (c *TailcatCore) markFailed(sess *session, bridge *TunBridge, err error) {
	if sess == nil || bridge == nil {
		return
	}
	c.mu.Lock()
	if c.sess != sess || sess.bridge != bridge ||
		(c.state != StateRunning && c.state != StateAttaching) {
		c.mu.Unlock()
		return
	}
	c.state = StateFailed
	if err != nil {
		c.lastErr = err.Error()
	}
	c.healthUnix.Store(0)
	c.mu.Unlock()

	go func() {
		closeSession(sess)
		c.mu.Lock()
		if c.sess == sess {
			c.sess = nil
		}
		c.mu.Unlock()
	}()
}

// closeSession stops the bridge and closes the client, returning after at
// most stopWaitTimeout. Teardown that takes longer (upstream Client.Close has
// no deadline) finishes in the background.
func closeSession(sess *session) {
	if sess == nil {
		return
	}
	sess.cancel()
	sess.closeOnce.Do(func() {
		deadline := time.Now().Add(stopWaitTimeout)
		if sess.prepareDone != nil {
			select {
			case <-sess.prepareDone:
			default:
				if rem := time.Until(deadline); rem > 0 {
					timer := time.NewTimer(rem)
					select {
					case <-sess.prepareDone:
						timer.Stop()
					case <-timer.C:
						log.Printf("Tailcat session close waiting for Prepare exceeded %s", stopWaitTimeout)
					}
				}
			}
		}
		// sess.bridge/sess.client are published under globalCore.mu by
		// Prepare/AttachTun/DetachTun. Snapshot them under the same mutex:
		// markFailed runs closeSession on a new goroutine while AttachTun
		// may still be publishing or clearing the bridge (H3 dead-reader
		// path). Stop() runs outside the mutex as before.
		globalCore.mu.Lock()
		bridge := sess.bridge
		client := sess.client
		globalCore.mu.Unlock()

		done := make(chan struct{})
		go func() {
			defer close(done)
			defer func() {
				if r := recover(); r != nil {
					log.Printf("Tailcat session close panic (contained): %v @ %s", r, panicSite())
				}
			}()
			if bridge != nil {
				if err := bridge.Stop(); err != nil {
					log.Printf("Tailcat session close: %v", err)
				}
			}
			if client != nil {
				_ = client.Close()
			}
		}()
		select {
		case <-done:
			return
		default:
		}
		rem := time.Until(deadline)
		if rem <= 0 {
			log.Printf("Tailcat session close exceeded %s; finishing in background", stopWaitTimeout)
			return
		}
		timer := time.NewTimer(rem)
		defer timer.Stop()
		select {
		case <-done:
		case <-timer.C:
			log.Printf("Tailcat session close exceeded %s; finishing in background", stopWaitTimeout)
		}
	})
}

func Prepare(tokenStr string) (err error) {
	var sess *session
	var prepareDone chan struct{}
	defer func() {
		if r := recover(); r != nil {
			err = exportedPanicError("Prepare", r)
			// Leave STOPPED rather than a PREPARING state nothing will finish.
			abandonPrepare(sess)
		}
		if prepareDone != nil {
			close(prepareDone)
		}
	}()
	pt, err := ParseToken(tokenStr)
	if err != nil {
		return fmt.Errorf("token rejected: %w", err)
	}
	if !pt.IsConnectable() {
		return fmt.Errorf("token classification %s cannot be used for connection: %s", pt.Classification, pt.ErrorMessage)
	}

	globalCore.mu.Lock()
	for globalCore.stopping {
		ch := globalCore.stopWait
		globalCore.mu.Unlock()
		if ch != nil {
			<-ch
		}
		globalCore.mu.Lock()
	}
	if exitNodeClaim.Load() {
		// The phone is serving as an exit node. A client tunnel would capture
		// the node's own outbound dials; see exitnode_bridge.go.
		globalCore.mu.Unlock()
		return errors.New("exit node is active; stop sharing before connecting")
	}
	prev := globalCore.sess
	globalCore.sess = nil
	netStateMu.Lock()
	activeMonitor = nil
	netStateMu.Unlock()
	ctx, cancel := context.WithCancel(context.Background())
	prepareDone = make(chan struct{})
	sess = &session{ctx: ctx, cancel: cancel, prepareDone: prepareDone, token: pt}
	globalCore.state = StatePreparing
	globalCore.sess = sess
	globalCore.lastErr = ""
	globalCore.mu.Unlock()

	closeSession(prev)

	client := newTailcatClient(tailcat.Addr(pt.RawToken))

	pingCtx, pingCancel := context.WithTimeout(sess.ctx, 10*time.Second)
	res, err := client.Ping(pingCtx)
	pingCancel()
	if err != nil {
		_ = client.Close()
		abandonPrepare(sess)
		return fmt.Errorf("gateway handshake failed: %w", err)
	}
	if res.Latency <= 0 {
		_ = client.Close()
		abandonPrepare(sess)
		return errors.New("invalid reachability latency from gateway")
	}
	transport := "DERP_RELAY"
	rttMs := latencyMs(res.Latency.Seconds())
	discoCtx, discoCancel := context.WithTimeout(sess.ctx, 4*time.Second)
	if disco, discoErr := client.DiscoPing(discoCtx); discoErr == nil {
		if disco.Endpoint != "" {
			transport = "DIRECT_P2P"
		}
		if disco.LatencySeconds > 0 {
			rttMs = latencyMs(disco.LatencySeconds)
		}
	}
	discoCancel()

	tcpOnly := false
	if prober, ok := client.(udpCapability); ok {
		udpCtx, udpCancel := context.WithTimeout(sess.ctx, udpProbeTimeout)
		tcpOnly = !prober.SupportsUDP(udpCtx)
		udpCancel()
	}

	// End-to-end IPv6 WAN probe. DialTCP alone is insufficient: it returns when
	// the tunnel TCP to the gateway is up, before the gateway's remote dial.
	// Without this latch, dual-stack apps Happy-Eyeball onto a blackholed IPv6
	// path while IPv4 (and TCP-only sites) still work.
	ipv6Egress := probeIPv6Egress(sess.ctx, client)

	if sess.ctx.Err() != nil {
		_ = client.Close()
		abandonPrepare(sess)
		return sess.ctx.Err()
	}

	var mon linkChangeNotifier
	if src, ok := client.(netMonitorSource); ok {
		mon = src.netMonitor()
		if mon == nil {
			_ = client.Close()
			abandonPrepare(sess)
			return errors.New("tailcat network monitor is unavailable")
		}
	}

	globalCore.mu.Lock()
	if globalCore.sess != sess || sess.ctx.Err() != nil {
		globalCore.mu.Unlock()
		_ = client.Close()
		return context.Canceled
	}
	globalCore.sessionID++
	sess.id = globalCore.sessionID
	sess.client = client
	sess.transport = transport
	sess.rttMs = rttMs
	sess.tcpOnly = tcpOnly
	sess.ipv6Egress = ipv6Egress
	globalCore.state = StatePrepared
	// Published under globalCore.mu so a concurrent Stop cannot clear the
	// monitor and then have this stale one stored after it.
	netStateMu.Lock()
	activeMonitor = mon
	netStateMu.Unlock()
	globalCore.mu.Unlock()

	return nil
}

func abandonPrepare(sess *session) {
	globalCore.mu.Lock()
	if globalCore.sess == sess && globalCore.state == StatePreparing {
		globalCore.sess = nil
		globalCore.state = StateStopped
		// Clear any DNS that was staged for this failed prepare. Without this,
		// a subsequent prepare with a different profile could still see the
		// previous FORCED_RESOLVER (e.g. a 200.x public resolver) via
		// pendingDNS.Load() in AttachTun, effectively forcing the user onto
		// the previous profile's resolver after a handshake failure.
		globalCore.pendingDNS.Store(nil)
		globalCore.pendingMTU.Store(0)
	}
	globalCore.mu.Unlock()
	if sess != nil {
		sess.cancel()
	}
}

func AttachTun(tunFD int) (err error) {
	defer recoverExported("AttachTun", &err)
	globalCore.mu.Lock()
	if globalCore.sess == nil || globalCore.sess.client == nil || globalCore.sess.token == nil {
		globalCore.mu.Unlock()
		return errors.New("cannot attach TUN: engine not prepared")
	}
	if globalCore.state != StatePrepared && globalCore.state != StateRunning {
		globalCore.mu.Unlock()
		return errors.New("cannot attach TUN: engine not prepared")
	}
	sess := globalCore.sess
	oldBridge := sess.bridge
	if oldBridge != nil {
		oldBridge.setOnPumpDead(nil)
	}
	sess.bridge = nil
	globalCore.state = StateAttaching
	parentCtx := sess.ctx
	client := sess.client
	token := sess.token
	transport := sess.transport
	rttMs := sess.rttMs
	sessionID := sess.id
	tcpOnly := sess.tcpOnly
	ipv6Egress := sess.ipv6Egress
	dns := globalCore.pendingDNS.Load()
	countryBlock := globalCore.countryBlock.Load()
	tunnelMTU := int(globalCore.pendingMTU.Load())
	globalCore.mu.Unlock()

	if oldBridge != nil {
		_ = oldBridge.Stop()
	}

	if parentCtx.Err() != nil {
		abandonAttach(sess)
		return parentCtx.Err()
	}

	bridge, err := newTunBridge(tunFD, client, token, transport, rttMs, sessionID, parentCtx, tunnelMTU)
	if err != nil {
		abandonAttach(sess)
		return fmt.Errorf("create tun bridge: %w", err)
	}
	bridge.tcpOnly.Store(tcpOnly)
	bridge.ipv6Egress.Store(ipv6Egress)
	// Before Start, so no flow is ever judged without the user's list.
	bridge.countryBlock.Store(countryBlock)
	if dns != nil {
		bridge.SetDNSConfig(*dns)
	}
	bridge.onHealth = func() {
		globalCore.recordHealth(sess, bridge)
	}
	bridge.setOnPumpDead(func(pumpErr error) {
		globalCore.markFailed(sess, bridge, pumpErr)
	})

	// Publish ownership before Start so a pump that dies during readiness
	// is attributed to this attach (AUDIT H3). Start fails closed if any
	// required pump exits before returning.
	globalCore.mu.Lock()
	if globalCore.sess != sess || sess.ctx.Err() != nil {
		globalCore.mu.Unlock()
		_ = bridge.Stop()
		return context.Canceled
	}
	sess.bridge = bridge
	globalCore.state = StateAttaching
	globalCore.mu.Unlock()

	if err := bridge.Start(); err != nil {
		globalCore.mu.Lock()
		if globalCore.sess == sess && sess.bridge == bridge {
			sess.bridge = nil
			if globalCore.state == StateAttaching {
				globalCore.state = StatePrepared
			}
		}
		globalCore.mu.Unlock()
		_ = bridge.Stop()
		abandonAttach(sess)
		return fmt.Errorf("start tun bridge: %w", err)
	}

	globalCore.mu.Lock()
	if globalCore.sess != sess || sess.ctx.Err() != nil {
		globalCore.mu.Unlock()
		_ = bridge.Stop()
		return context.Canceled
	}
	if globalCore.state == StateFailed {
		globalCore.mu.Unlock()
		return errors.New("TUN pump failed during attach")
	}
	if sess.bridge != bridge {
		globalCore.mu.Unlock()
		_ = bridge.Stop()
		return errors.New("TUN attach superseded during start")
	}
	globalCore.state = StateRunning
	globalCore.healthUnix.Store(time.Now().Unix())
	globalCore.mu.Unlock()
	return nil
}

func DisarmPumps() {
	defer recoverExported("DisarmPumps", nil)
	globalCore.mu.Lock()
	defer globalCore.mu.Unlock()
	if globalCore.sess == nil || globalCore.sess.bridge == nil {
		return
	}
	globalCore.sess.bridge.setOnPumpDead(nil)
}

func DetachTun() (err error) {
	defer recoverExported("DetachTun", &err)
	globalCore.mu.Lock()
	if globalCore.sess == nil {
		// No session means Stop ran (or prepare never did). Report it so the
		// caller does not go on to install default routes for a stopped
		// engine (TLA+ finding F3).
		globalCore.mu.Unlock()
		return errors.New("cannot detach TUN: engine not prepared")
	}
	if globalCore.state != StateRunning && globalCore.state != StateAttaching && globalCore.state != StatePrepared {
		globalCore.mu.Unlock()
		return errors.New("cannot detach TUN: engine not attached")
	}
	sess := globalCore.sess
	bridge := sess.bridge
	if bridge != nil {
		bridge.setOnPumpDead(nil)
	}
	sess.bridge = nil
	globalCore.state = StatePrepared
	globalCore.healthUnix.Store(0)
	globalCore.mu.Unlock()

	if bridge != nil {
		_ = bridge.Stop()
	}
	return nil
}

func abandonAttach(sess *session) {
	globalCore.mu.Lock()
	if globalCore.sess == sess && (globalCore.state == StateAttaching || globalCore.state == StatePrepared) {
		globalCore.state = StatePrepared
	}
	globalCore.mu.Unlock()
}

func Stop() (err error) {
	defer recoverExported("Stop", &err)
	netStateMu.Lock()
	activeMonitor = nil
	netStateMu.Unlock()

	globalCore.mu.Lock()
	if globalCore.state == StateStopped && !globalCore.stopping {
		globalCore.pendingDNS.Store(nil)
		globalCore.pendingMTU.Store(0)
		globalCore.mu.Unlock()
		return nil
	}
	if globalCore.stopping {
		ch := globalCore.stopWait
		globalCore.mu.Unlock()
		if ch != nil {
			<-ch
		}
		return nil
	}
	globalCore.stopping = true
	done := make(chan struct{})
	globalCore.stopWait = done
	sess := globalCore.sess
	globalCore.sess = nil
	globalCore.state = StateStopping
	globalCore.healthUnix.Store(0)
	globalCore.pendingDNS.Store(nil)
	globalCore.pendingMTU.Store(0)
	globalCore.lastErr = ""
	globalCore.mu.Unlock()

	// Deferred so a panic during teardown can never leave stopping set,
	// which would block every later Prepare and Stop.
	defer func() {
		globalCore.mu.Lock()
		globalCore.state = StateStopped
		globalCore.stopping = false
		globalCore.stopWait = nil
		close(done)
		globalCore.mu.Unlock()
	}()

	netStateMu.Lock()
	activeMonitor = nil
	netStateMu.Unlock()

	closeSession(sess)
	return nil
}

func GetStatsJSON() (out string) {
	defer func() {
		if r := recover(); r != nil {
			log.Printf("Tailcat GetStatsJSON panic (contained): %v @ %s", r, panicSite())
			out = `{"version":2,"state":"ERROR","transport":"UNKNOWN"}`
		}
	}()
	globalCore.mu.Lock()
	state := globalCore.state
	sess := globalCore.sess
	sessionID := globalCore.sessionID
	lastErr := globalCore.lastErr
	var bridge *TunBridge
	if sess != nil {
		sessionID = sess.id
		bridge = sess.bridge
	}
	health := globalCore.healthUnix.Load()
	stopping := globalCore.stopping
	globalCore.mu.Unlock()

	if state == StateStopping || stopping {
		stats := EngineStats{
			Version:   2,
			SessionID: sessionID,
			State:     "STOPPING",
			Transport: "DISCONNECTED",
		}
		b, err := json.Marshal(stats)
		if err != nil {
			return `{"version":2,"state":"STOPPED","transport":"DISCONNECTED"}`
		}
		return string(b)
	}

	if state != StateRunning && state != StateFailed {
		stats := EngineStats{
			Version:   2,
			SessionID: sessionID,
			State:     state.String(),
			Transport: "DISCONNECTED",
		}
		if sess != nil && (state == StatePrepared || state == StateAttaching) {
			stats.TcpOnly = sess.tcpOnly
			stats.Ipv6Egress = sess.ipv6Egress
			stats.RTTMs = sess.rttMs
			if sess.transport != "" {
				stats.Transport = sess.transport
			}
		}
		b, err := json.Marshal(stats)
		if err != nil {
			return `{"version":2,"state":"STOPPED","transport":"DISCONNECTED"}`
		}
		return string(b)
	}

	var stats EngineStats
	if bridge != nil {
		stats = bridge.GetStats()
	} else {
		stats = EngineStats{
			Version:   2,
			SessionID: sessionID,
			Transport: "DISCONNECTED",
		}
	}
	stats.Version = 2
	stats.SessionID = sessionID
	stats.State = state.String()
	// Re-load after GetStats so a slow bridge snapshot cannot publish a health
	// timestamp that aged while we held no lock. rateCalcLoop still owns the
	// pumps-alive heartbeat; this only avoids reporting an artificially old
	// value from the earlier locked snapshot.
	if state == StateRunning {
		health = globalCore.healthUnix.Load()
	}
	stats.HealthUnixSec = health
	if state == StateFailed {
		stats.HealthUnixSec = 0
		if lastErr != "" {
			stats.EgressAuditError = lastErr
		}
	}
	bytes, err := json.Marshal(stats)
	if err != nil {
		return `{"version":2,"state":"ERROR","transport":"UNKNOWN"}`
	}
	return string(bytes)
}
