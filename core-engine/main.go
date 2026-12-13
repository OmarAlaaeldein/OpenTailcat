package engine

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"

	"github.com/tailscale/tailcat"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/net/netmon"
)

func init() {
	tailcat.DERPMapFilter = sanitizeFetchedDERPMap

	if _, ok := http.DefaultTransport.(*derpFilterTransport); !ok {
		base, ok := http.DefaultTransport.(*http.Transport)
		if !ok {
			panic("unexpected native transport HTTP implementation")
		}
		protected := base.Clone()
		protected.DialContext = (&net.Dialer{Control: transportSocketControl}).DialContext
		http.DefaultTransport = &derpFilterTransport{base: protected}
	}

	// On Android, /etc/resolv.conf does not exist, causing Go's pure Go resolver to query [::1]:53 or 127.0.0.1:53.
	// Resolve only through the DNS servers Android supplies in updateNetworkState, on protected sockets.
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
			d := net.Dialer{Control: transportSocketControl}
			netStateMu.RLock()
			dnsList := append([]string(nil), customDNSList...)
			netStateMu.RUnlock()

			// A UDP dial succeeds whether or not the server answers, so the
			// dial alone cannot tell a dead server from a live one. Start from
			// the server that last answered, and let a timed-out read move the
			// preference on (dnsServerConn), so Go's retry reaches the next
			// server instead of the dead one again.
			n := len(dnsList)
			if n == 0 {
				return nil, fmt.Errorf("no Android DNS servers available")
			}
			start := int(dnsPreferred.Load() % uint32(n))
			for i := 0; i < n; i++ {
				idx := (start + i) % n
				target := dnsList[idx]
				if _, _, err := net.SplitHostPort(target); err != nil {
					target = net.JoinHostPort(target, "53")
				}
				c, err := d.DialContext(ctx, network, target)
				if err != nil {
					continue
				}
				if uc, ok := c.(*net.UDPConn); ok {
					return &dnsServerConn{UDPConn: uc, idx: uint32(idx), n: uint32(n)}, nil
				}
				return c, nil
			}
			return nil, fmt.Errorf("no Android DNS servers available")
		},
	}

	// On Android (SDK 30+), standard netlink/net.Interfaces may fail under SEAndroid restrictions.
	// We query real system interfaces and allow the Android client to bridge dynamic LinkProperties
	// via UpdateNetworkState without fabricating fake static emulator interfaces.
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) {
		netStateMu.RLock()
		if len(customIfs) > 0 {
			res := make([]netmon.Interface, len(customIfs))
			copy(res, customIfs)
			netStateMu.RUnlock()
			return res, nil
		}
		netStateMu.RUnlock()

		ifs, err := net.Interfaces()
		if err != nil {
			return nil, err
		}
		ret := make([]netmon.Interface, len(ifs))
		for i := range ifs {
			ret[i].Interface = &ifs[i]
		}
		return ret, nil
	})
}

// Used only by native transport metadata HTTP and transport hostname DNS.
// Application TCP/UDP flows continue to use the gateway's userspace stack.
func transportSocketControl(_, _ string, c syscall.RawConn) error {
	var protectErr error
	if err := c.Control(func(fd uintptr) { protectErr = protectFD(int(fd)) }); err != nil {
		return err
	}
	return protectErr
}

// dnsPreferred is the index, in the current Android DNS list, of the server the
// resolver should try first: the last one that answered.
var dnsPreferred atomic.Uint32

// dnsServerConn is a UDP conn to one Android DNS server that reports how the
// exchange went. An answer makes this server the preferred one; a read that
// times out moves the preference to the next. It embeds *net.UDPConn so it
// stays a net.PacketConn, which is how Go's resolver recognises datagram DNS.
type dnsServerConn struct {
	*net.UDPConn
	idx, n uint32
}

func (c *dnsServerConn) Read(b []byte) (int, error) {
	n, err := c.UDPConn.Read(b)
	switch {
	case err == nil:
		dnsPreferred.Store(c.idx)
	case isTimeout(err):
		// Only the first timeout for this server moves the preference, so
		// parallel A and AAAA queries that stall together advance it once.
		// Compare modulo c.n so a shrunk server list cannot strand the CAS on
		// an out-of-range raw index.
		for {
			cur := dnsPreferred.Load()
			if cur%c.n != c.idx {
				break
			}
			if dnsPreferred.CompareAndSwap(cur, (c.idx+1)%c.n) {
				break
			}
		}
	}
	return n, err
}

func isTimeout(err error) bool {
	var ne net.Error
	return errors.As(err, &ne) && ne.Timeout()
}

var (
	netStateMu    sync.RWMutex
	customIfs     []netmon.Interface
	customDNSList []string
	activeMonitor linkChangeNotifier // the prepared client's netmon; nil otherwise
)

// NetworkInterfaceInfo describes an active network interface reported by Android LinkProperties.
type NetworkInterfaceInfo struct {
	Name      string   `json:"name"`
	Addresses []string `json:"addresses"`
	Flags     string   `json:"flags,omitempty"`
	MTU       int      `json:"mtu,omitempty"`
}

// NetworkStatePayload represents dynamic network connectivity state bridged from Android.
type NetworkStatePayload struct {
	IsOnline    bool                   `json:"isOnline"`
	NetworkType string                 `json:"networkType"`
	Interfaces  []NetworkInterfaceInfo `json:"interfaces"`
	// DefaultInterface names the underlying (non-VPN) network interface that
	// carries the default route, e.g. "wlan0"; empty when offline.
	DefaultInterface string   `json:"defaultInterface,omitempty"`
	Gateways         []string `json:"gateways,omitempty"`
	DNSServers       []string `json:"dnsServers,omitempty"`
	DNSPolicy        *string  `json:"dnsPolicy,omitempty"`
	ForcedDNS        *string  `json:"forcedDns,omitempty"`
	// TunnelMtu is the Android VpnService.Builder MTU for the active profile
	// (1280–1500). Omitted/invalid values leave the engine default (1280).
	TunnelMtu *int `json:"tunnelMtu,omitempty"`
	// VerboseLogs turns on the upstream Tailcat logs (addresses included);
	// omitted leaves the current setting.
	VerboseLogs *bool `json:"verboseLogs,omitempty"`
}

// UpdateNetworkState receives dynamic network changes from Android (LinkProperties, active network type,
// interface addresses, and routes) and injects them into Tailscale netmon to trigger path re-evaluation.
// This method is exported to Java via Go Mobile as: Engine.updateNetworkState(String).
func UpdateNetworkState(networkStateJSON string) (err error) {
	defer recoverExported("UpdateNetworkState", &err)
	if len(networkStateJSON) > MaxTokenStringLength {
		return fmt.Errorf("network state JSON exceeds maximum size")
	}
	if strings.TrimSpace(networkStateJSON) == "" {
		netStateMu.Lock()
		customIfs = nil
		customDNSList = nil
		dnsPreferred.Store(0)
		netStateMu.Unlock()
		return nil
	}

	var payload NetworkStatePayload
	if err := json.Unmarshal([]byte(networkStateJSON), &payload); err != nil {
		return fmt.Errorf("invalid network state JSON: %w", err)
	}

	var ifs []netmon.Interface
	for i, ifInfo := range payload.Interfaces {
		if ifInfo.Name == "" {
			continue
		}

		var addrs []net.Addr
		for _, addrStr := range ifInfo.Addresses {
			addrStr = stripIPZone(strings.TrimSpace(addrStr))
			if addrStr == "" {
				continue
			}
			// Handle CIDR notation if present (e.g. 192.168.1.50/24)
			if ip, ipNet, err := net.ParseCIDR(addrStr); err == nil {
				addrs = append(addrs, &net.IPNet{IP: ip, Mask: ipNet.Mask})
				continue
			}
			if ip := net.ParseIP(addrStr); ip != nil {
				mask := net.CIDRMask(32, 32)
				if ip.To4() == nil {
					mask = net.CIDRMask(128, 128)
				}
				addrs = append(addrs, &net.IPNet{IP: ip, Mask: mask})
			}
		}

		flags := net.FlagUp | net.FlagBroadcast | net.FlagRunning
		if strings.Contains(strings.ToUpper(ifInfo.Flags), "LOOPBACK") {
			flags |= net.FlagLoopback
		}
		if strings.Contains(strings.ToUpper(ifInfo.Flags), "POINTTOPOINT") {
			flags |= net.FlagPointToPoint
		}

		ifs = append(ifs, netmon.Interface{
			Interface: &net.Interface{
				Index: i + 1,
				Name:  ifInfo.Name,
				Flags: flags,
				MTU:   ifInfo.MTU,
			},
			AltAddrs: addrs,
		})
	}

	netStateMu.Lock()
	customIfs = ifs
	customDNSList = payload.DNSServers
	dnsPreferred.Store(0)
	mon := activeMonitor
	netStateMu.Unlock()
	setDefaultRouteInterface(strings.TrimSpace(payload.DefaultInterface))
	if payload.VerboseLogs != nil {
		verboseLogs.Store(*payload.VerboseLogs)
	}

	if payload.DNSPolicy != nil {
		applyDNSPolicy(*payload.DNSPolicy, payload.ForcedDNS)
	}
	if payload.TunnelMtu != nil {
		mtu := *payload.TunnelMtu
		if mtu < minTunnelMTU || mtu > maxTunnelMTU {
			mtu = 0
		}
		globalCore.pendingMTU.Store(int64(mtu))
	}

	// Make the client's netmon re-read the interfaces; a changed default
	// interface or address makes the engine rebind Magicsock and re-STUN.
	if mon != nil {
		mon.InjectEvent()
	}

	return nil
}

func stripIPZone(addrStr string) string {
	if slash := strings.IndexByte(addrStr, '/'); slash >= 0 {
		ipPart, prefixPart := addrStr[:slash], addrStr[slash:]
		if pct := strings.IndexByte(ipPart, '%'); pct >= 0 {
			return ipPart[:pct] + prefixPart
		}
		return addrStr
	}
	if pct := strings.IndexByte(addrStr, '%'); pct >= 0 {
		return addrStr[:pct]
	}
	return addrStr
}

func applyDNSPolicy(policyName string, forced *string) {
	policy := "PROFILE_RESOLVER"
	switch strings.ToUpper(strings.TrimSpace(policyName)) {
	case "PROFILE_RESOLVER", "GATEWAY_RESOLVER", "":
		policy = "PROFILE_RESOLVER"
	case "FORCED_RESOLVER":
		policy = "FORCED_RESOLVER"
	default:
		return
	}
	var forcedAP netip.AddrPort
	if policy == "FORCED_RESOLVER" && forced != nil && *forced != "" {
		if ap, err := netip.ParseAddrPort(*forced); err == nil {
			forcedAP = netip.AddrPortFrom(ap.Addr().Unmap(), ap.Port())
		} else if ip, err := netip.ParseAddr(*forced); err == nil {
			forcedAP = netip.AddrPortFrom(ip.Unmap(), 53)
		}
		if !forcedAP.IsValid() || !isSafeDNSAddr(forcedAP.Addr()) {
			forcedAP = netip.AddrPort{}
		}
	}
	cfg := DNSConfig{Policy: policy, ForcedDNS: forcedAP}
	globalCore.pendingDNS.Store(&cfg)

	globalCore.mu.Lock()
	bridge := (*TunBridge)(nil)
	if globalCore.sess != nil {
		bridge = globalCore.sess.bridge
	}
	globalCore.mu.Unlock()
	if bridge != nil {
		bridge.SetDNSConfig(cfg)
	}
}

var (
	dnsDiscardPrefix  = netip.MustParsePrefix("100::/64")
	dnsDocIPv6Prefix  = netip.MustParsePrefix("2001:db8::/32")
	dnsV4CompatPrefix = netip.MustParsePrefix("::/96")
	dnsWellKnownNAT64 = netip.MustParsePrefix("64:ff9b::/96")
	dnsLocalUseNAT64  = netip.MustParsePrefix("64:ff9b:1::/48")
)

func isSafeDNSAddr(addr netip.Addr) bool {
	if !addr.IsValid() {
		return false
	}
	addr = addr.Unmap()
	if addr.IsUnspecified() || addr.IsLoopback() || addr.IsMulticast() ||
		addr.IsLinkLocalUnicast() || addr.IsLinkLocalMulticast() ||
		addr.IsInterfaceLocalMulticast() {
		return false
	}
	// RFC 1918 private IPv4 and RFC 4193 IPv6 unique-local addresses are
	// rejected: the live gateway's allowProxyDest refuses private
	// destinations, so a forced private resolver would black out DNS while
	// CONNECTED. NOTE: the PROFILE path forwards the TUN destination
	// verbatim; this gate applies only to the configured forcedDNS value.
	if addr.IsPrivate() {
		return false
	}
	if addr.Is4() {
		a := addr.As4()
		switch {
		case a[0] == 0: // 0.0.0.0/8 ("this network")
			return false
		case a[0] == 100 && a[1]&0xC0 == 0x40: // 100.64.0.0/10 (CGNAT, RFC 6598)
			return false
		case a[0] == 169 && a[1] == 254: // 169.254.0.0/16 (link-local)
			return false
		case a[0] == 192 && a[1] == 0 && a[2] == 0: // 192.0.0.0/24 (IETF protocol assignments)
			return false
		case a[0] == 192 && a[1] == 0 && a[2] == 2: // 192.0.2.0/24 (TEST-NET-1)
			return false
		case a[0] == 198 && (a[1]&0xFE) == 18: // 198.18.0.0/15 (benchmarking)
			return false
		case a[0] == 198 && a[1] == 51 && a[2] == 100: // 198.51.100.0/24 (TEST-NET-2)
			return false
		case a[0] == 203 && a[1] == 0 && a[2] == 113: // 203.0.113.0/24 (TEST-NET-3)
			return false
		case a[0] >= 240: // 240.0.0.0/4 (reserved / broadcast)
			return false
		}
	} else if addr.Is6() {
		b := addr.As16()
		// IPv6 unique-local fc00::/7 (defense in depth alongside IsPrivate).
		if b[0]&0xFE == 0xFC {
			return false
		}
		// Deprecated IPv6 site-local fec0::/10.
		if b[0] == 0xFE && b[1]&0xC0 == 0xC0 {
			return false
		}
		if dnsDiscardPrefix.Contains(addr) || dnsDocIPv6Prefix.Contains(addr) ||
			dnsV4CompatPrefix.Contains(addr) || dnsLocalUseNAT64.Contains(addr) {
			return false
		}
		if dnsWellKnownNAT64.Contains(addr) {
			v4 := netip.AddrFrom4([4]byte{b[12], b[13], b[14], b[15]})
			return isSafeDNSAddr(v4)
		}
	}
	return addr.IsGlobalUnicast()
}

// DropCounters records packet drops and flow rejections by category.
type DropCounters struct {
	MalformedIP      int64 `json:"malformedIp"`
	MTUExceeded      int64 `json:"mtuExceeded"`
	QueueExhaustion  int64 `json:"queueExhaustion"`
	PolicyRejections int64 `json:"policyRejections"`
	// UDPEvictions counts idle UDP flows closed early because the flow
	// table was full. Not a packet drop; additive in schema v2.
	UDPEvictions int64 `json:"udpEvictions"`
	// LinkQueueDrops counts packets from the local stack dropped because the
	// queue to the TUN writer was full; UDPBufferDrops counts datagrams the
	// local stack dropped on a full socket receive buffer. Additive in v2.
	LinkQueueDrops int64 `json:"linkQueueDrops"`
	UDPBufferDrops int64 `json:"udpBufferDrops"`
}

// EngineStats encapsulates authoritative measured telemetry reported to Android.
type EngineStats struct {
	Version       int    `json:"version"`
	SessionID     int64  `json:"sessionId"`
	State         string `json:"state"`
	HealthUnixSec int64  `json:"healthUnixSec,omitempty"`
	Transport     string `json:"transport"`
	TcpOnly       bool   `json:"tcpOnly"`
	// Ipv6Egress is true when prepare measured working gateway IPv6 WAN.
	// When false, public IPv6 flows are fail-closed (RST/drop) so Happy
	// Eyeballs can use tunneled IPv4; ::/0 remains installed for no-bypass.
	Ipv6Egress bool `json:"ipv6Egress"`
	// DiscoStale reports whether the last live DiscoPing is stale while the
	// pumps remain alive. Additive in schema v2; Kotlin health-freshness
	// gating is unchanged.
	DiscoStale bool `json:"discoStale"`
	// LastDiscoOkSec is the unix second of the last gateway reply (bridge
	// start or successful DiscoPing). Kotlin treats a long gap as gateway
	// loss and reconnects. Additive in schema v2.
	LastDiscoOkSec          int64        `json:"lastDiscoOkUnixSec,omitempty"`
	DerpRegionID            int          `json:"derpRegionId"`
	DerpRegionCode          string       `json:"derpRegionCode,omitempty"`
	DerpRegionName          string       `json:"derpRegionName"`
	TunnelEgressIP          string       `json:"tunnelEgressIp,omitempty"`
	RTTMs                   int64        `json:"rttMs"`
	JitterMs                *int64       `json:"jitterMs"`
	TunTxBytes              int64        `json:"tunTxBytes"`
	TunRxBytes              int64        `json:"tunRxBytes"`
	TxBytes                 int64        `json:"txBytes"`
	RxBytes                 int64        `json:"rxBytes"`
	TxRateKbps              int64        `json:"txRateKbps"`
	RxRateKbps              int64        `json:"rxRateKbps"`
	TCPPackets              int64        `json:"tcpPackets"`
	UDPPackets              int64        `json:"udpPackets"`
	DNSQueries              int64        `json:"dnsQueries"`
	DropCounters            DropCounters `json:"dropCounters"`
	EgressAuditTimestampSec int64        `json:"egressAuditTimestampSec,omitempty"`
	EgressAuditError        string       `json:"egressAuditError,omitempty"`
}

type preparedClient interface {
	TunnelClient
	Ping(context.Context) (tailcat.PingResult, error)
	DiscoPing(context.Context) (*ipnstate.PingResult, error)
}

type engineClient struct {
	*tailcat.Client
}

func (c *engineClient) DialUDP(ctx context.Context, ap netip.AddrPort) (net.Conn, error) {
	return c.Client.DialUDP(ctx, ap)
}

type udpCapability interface {
	SupportsUDP(ctx context.Context) bool
}

// SupportsUDP reports whether the gateway forwards generic (non-DNS) UDP; see
// probeGatewayUDP.
func (c *engineClient) SupportsUDP(ctx context.Context) bool {
	return probeGatewayUDP(ctx, c.DialUDP)
}

var newTailcatClient = func(blob tailcat.Addr) preparedClient {
	c := tailcat.NewClient(blob)
	c.Logf = tailcatLogf
	return &engineClient{Client: c}
}

// Capabilities represents the native data-plane capability contract (API v2).
type Capabilities struct {
	APIVersion          int  `json:"apiVersion"`
	DataPlane           bool `json:"dataPlane"`
	WireGuard           bool `json:"wireGuard"`
	Magicsock           bool `json:"magicsock"`
	TwoPhaseStart       bool `json:"twoPhaseStart"`
	IPv4                bool `json:"ipv4"`
	IPv6                bool `json:"ipv6"`
	TCP                 bool `json:"tcp"`
	UDP                 bool `json:"udp"`
	DNS                 bool `json:"dns"`
	LiveStats           bool `json:"liveStats"`
	CancelSafeLifecycle bool `json:"cancelSafeLifecycle"`
	// TestRouting marks a test-routing build rather than an accepted release.
	// Kotlin surfaces it in Settings; it does not gate Connect.
	TestRouting bool `json:"testRouting"`
}

// routeCapabilities is the single declaration of what the shipped routing mode
// needs. DataPlane is computed from this set rather than stored, so the summary
// flag cannot disagree with the flags it summarizes.
var routeCapabilities = Capabilities{
	APIVersion:          2,
	WireGuard:           true,
	Magicsock:           true,
	TwoPhaseStart:       true,
	IPv4:                true,
	IPv6:                true,
	TCP:                 true,
	UDP:                 true,
	DNS:                 true,
	LiveStats:           true,
	CancelSafeLifecycle: true,
	TestRouting:         true,
}

// routeReady reports whether every capability the routed session depends on is
// advertised. Keep this list in sync with EngineCapabilities.satisfiesRouteRequirements.
func (c Capabilities) routeReady() bool {
	return c.IPv4 && c.IPv6 && c.TCP && c.UDP && c.DNS &&
		c.WireGuard && c.Magicsock && c.TwoPhaseStart &&
		c.LiveStats && c.CancelSafeLifecycle
}

// GetCapabilitiesJSON returns the capability contract. The output is pinned by
// testdata/capabilities.json, which the Android tests also parse, so a change
// here fails on both sides until the fixture is updated.
func GetCapabilitiesJSON() string {
	caps := routeCapabilities
	caps.DataPlane = caps.routeReady()
	bytes, err := json.Marshal(caps)
	if err != nil {
		return `{"apiVersion":2,"dataPlane":false}`
	}
	return string(bytes)
}
