//lint:file-ignore SA1019 fixed test keys are built from raw bytes on purpose

package engine

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"net"
	"net/netip"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/fxamacker/cbor/v2"
	"github.com/tailscale/tailcat"
	"go4.org/mem"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/net/netmon"
	"tailscale.com/types/key"
)

func TestCapabilitiesMatchFixture(t *testing.T) {
	want, err := os.ReadFile("testdata/capabilities.json")
	if err != nil {
		t.Fatalf("read capabilities fixture: %v", err)
	}
	if got := GetCapabilitiesJSON(); got != strings.TrimSpace(string(want)) {
		t.Fatalf("capability contract changed:\n got: %s\nwant: %s\nUpdate testdata/capabilities.json and the Android capability test together.", got, strings.TrimSpace(string(want)))
	}
}

func TestDataPlaneSummarizesRouteCapabilities(t *testing.T) {
	var caps Capabilities
	if err := json.Unmarshal([]byte(GetCapabilitiesJSON()), &caps); err != nil {
		t.Fatalf("parse capabilities JSON: %v", err)
	}
	if caps.APIVersion != 2 {
		t.Errorf("apiVersion = %d, want 2", caps.APIVersion)
	}
	if caps.DataPlane != caps.routeReady() {
		t.Errorf("dataPlane = %v but routeReady() = %v", caps.DataPlane, caps.routeReady())
	}
	if !caps.routeReady() {
		t.Fatal("shipped build does not advertise a complete routed data plane")
	}

	check := func(name string, tweak func(*Capabilities)) {
		t.Helper()
		broken := routeCapabilities
		tweak(&broken)
		if broken.routeReady() {
			t.Errorf("routeReady() still true with %s disabled", name)
		}
	}
	check("ipv4", func(c *Capabilities) { c.IPv4 = false })
	check("ipv6", func(c *Capabilities) { c.IPv6 = false })
	check("tcp", func(c *Capabilities) { c.TCP = false })
	check("udp", func(c *Capabilities) { c.UDP = false })
	check("dns", func(c *Capabilities) { c.DNS = false })
	check("wireGuard", func(c *Capabilities) { c.WireGuard = false })
	check("magicsock", func(c *Capabilities) { c.Magicsock = false })
	check("twoPhaseStart", func(c *Capabilities) { c.TwoPhaseStart = false })
	check("liveStats", func(c *Capabilities) { c.LiveStats = false })
	check("cancelSafeLifecycle", func(c *Capabilities) { c.CancelSafeLifecycle = false })
}

func TestParseTokenOfficialVectors(t *testing.T) {
	// Sample older token with i but missing disco key k
	shortNoDiscoToken := "tcomFwWCCcjS5nKNqAod034nWoJZW0LZqDhhC8U_dKdnDRYQ8uNGFpGQEu"
	ptNoDisco, _ := ParseToken(shortNoDiscoToken)
	if ptNoDisco.Classification != ClassificationInvalid || ptNoDisco.ErrorCode != ErrMissingDiscoKey {
		t.Errorf("Expected token without disco key to be INVALID / ERR_MISSING_DISCO_KEY, got %v / %v",
			ptNoDisco.Classification, ptNoDisco.ErrorCode)
	}

	// Official token with deterministic p, k, i
	var nodeRaw, discoRaw [32]byte
	for i := 0; i < 32; i++ {
		nodeRaw[i] = byte(i + 1)
		discoRaw[i] = byte(i + 33)
	}
	nodePub := key.NodePrivateFromRaw32(mem.B(nodeRaw[:])).Public()
	discoPub := key.DiscoPrivateFromRaw32(mem.B(discoRaw[:])).Public()

	wireMap := map[string]any{
		"p": nodePub.AppendTo(nil),
		"k": discoPub.AppendTo(nil),
		"i": uint64(302),
	}
	cborBytes, _ := cbor.Marshal(wireMap)
	officialToken := "tc" + base64.RawURLEncoding.EncodeToString(cborBytes)

	pt, err := ParseToken(officialToken)
	if err != nil {
		t.Fatalf("ParseToken failed: %v", err)
	}
	if pt.Classification != ClassificationValidOfficialShort {
		t.Errorf("Expected VALID_OFFICIAL_SHORT, got %v", pt.Classification)
	}
	if pt.RegionID != 302 {
		t.Errorf("Expected region 302, got %v", pt.RegionID)
	}
	if pt.ServerPublic.String() != nodePub.String() {
		t.Errorf("Unexpected server public key: %v", pt.ServerPublic.String())
	}
}

func TestParseTokenWithDiscoKeyAndRegion(t *testing.T) {
	var nodeRaw, discoRaw [32]byte
	for i := 0; i < 32; i++ {
		nodeRaw[i] = byte(i + 1)
		discoRaw[i] = byte(i + 33)
	}
	nodePub := key.NodePrivateFromRaw32(mem.B(nodeRaw[:])).Public()
	discoPub := key.DiscoPrivateFromRaw32(mem.B(discoRaw[:])).Public()

	wireMap := map[string]any{
		"p": nodePub.AppendTo(nil),
		"k": discoPub.AppendTo(nil),
		"i": int64(10),
	}

	cborBytes, err := cbor.Marshal(wireMap)
	if err != nil {
		t.Fatalf("CBOR marshal: %v", err)
	}

	token := "tc" + base64.RawURLEncoding.EncodeToString(cborBytes)
	pt, err := ParseToken(token)
	if err != nil {
		t.Fatalf("ParseToken failed: %v", err)
	}

	if pt.RegionID != 10 {
		t.Errorf("Expected region 10, got %v", pt.RegionID)
	}
	if pt.ServerPublic.String() != nodePub.String() {
		t.Errorf("Server public mismatch: got %v want %v", pt.ServerPublic, nodePub)
	}
	if pt.ServerDiscoPublic.String() != discoPub.String() {
		t.Errorf("Disco public mismatch: got %v want %v", pt.ServerDiscoPublic, discoPub)
	}
}

func TestParseTokenExpiredRejection(t *testing.T) {
	var nodeRaw, discoRaw [32]byte
	for i := 0; i < 32; i++ {
		nodeRaw[i] = byte(i + 1)
		discoRaw[i] = byte(i + 33)
	}
	nodePub := key.NodePrivateFromRaw32(mem.B(nodeRaw[:])).Public()
	discoPub := key.DiscoPrivateFromRaw32(mem.B(discoRaw[:])).Public()
	past := time.Now().Unix() - 3600

	wireMap := map[string]any{
		"p":   nodePub.AppendTo(nil),
		"k":   discoPub.AppendTo(nil),
		"i":   uint64(1),
		"exp": past,
	}

	cborBytes, err := cbor.Marshal(wireMap)
	if err != nil {
		t.Fatalf("CBOR marshal: %v", err)
	}

	token := "tc" + base64.RawURLEncoding.EncodeToString(cborBytes)
	_, err = ParseToken(token)
	if err == nil {
		t.Fatal("Expected expired token to be rejected, but it succeeded")
	}
	if !strings.Contains(err.Error(), "expired") {
		t.Errorf("Expected error to mention expiration, got: %v", err)
	}
}

func TestChecksumCalculations(t *testing.T) {
	srcAP := netip.MustParseAddrPort("100.64.0.2:12345")
	dstAP := netip.MustParseAddrPort("1.1.1.1:53")
	payload := []byte("test-dns-payload")

	v4Pkt := buildIPv4UDPPacket(srcAP, dstAP, payload)
	if len(v4Pkt) < 28 {
		t.Fatalf("IPv4 packet too short: %d", len(v4Pkt))
	}

	chk := checksum(v4Pkt[:20])
	if chk != 0 {
		t.Errorf("IPv4 header checksum validation failed: %x", chk)
	}

	srcV6AP := netip.MustParseAddrPort("[fd7a:115c:a1e0::2]:12345")
	dstV6AP := netip.MustParseAddrPort("[2606:4700:4700::1111]:53")
	v6Pkt := buildIPv6UDPPacket(srcV6AP, dstV6AP, payload)
	if len(v6Pkt) < 48 {
		t.Fatalf("IPv6 packet too short: %d", len(v6Pkt))
	}
}

func TestStopLifecycle(t *testing.T) {
	// Call Stop when already stopped
	err := Stop()
	if err != nil {
		t.Fatalf("Stop() should be idempotent, got error: %v", err)
	}

	statsJSON := GetStatsJSON()
	if !strings.Contains(statsJSON, "DISCONNECTED") {
		t.Errorf("Expected DISCONNECTED stats after Stop, got: %s", statsJSON)
	}
}

func TestPrepareInvalidToken(t *testing.T) {
	err := Prepare("tcInvalidPayload")
	if err == nil {
		t.Fatal("Expected Prepare with invalid token to fail")
	}
}

func TestLegacyNumericRTokenHandling(t *testing.T) {
	var nodeRaw [32]byte
	for i := 0; i < 32; i++ {
		nodeRaw[i] = byte(i + 1)
	}
	nodePub := key.NodePrivateFromRaw32(mem.B(nodeRaw[:])).Public()

	wireMap := map[string]any{
		"p": nodePub.AppendTo(nil),
		"r": uint64(302),
	}

	cborBytes, err := cbor.Marshal(wireMap)
	if err != nil {
		t.Fatalf("CBOR marshal: %v", err)
	}

	token := "tc" + base64.RawURLEncoding.EncodeToString(cborBytes)
	pt, _ := ParseToken(token)

	if pt.Classification != ClassificationLegacyReissueRequired {
		t.Fatalf("Expected classification LEGACY_REISSUE_REQUIRED, got %v", pt.Classification)
	}

	if pt.IsConnectable() {
		t.Fatal("Legacy numeric-r token must NOT be connectable")
	}

	if err := Prepare(token); err == nil {
		t.Fatal("Prepare must reject legacy numeric-r token without disco key")
	}
}

func TestUpdateNetworkStateJSON(t *testing.T) {
	// Test invalid JSON rejection
	if err := UpdateNetworkState("{invalid_json"); err == nil {
		t.Fatal("Expected error on invalid JSON payload")
	}

	// Test valid JSON payload with IPv4 and IPv6 CIDR and plain addresses
	payload := `{
		"isOnline": true,
		"networkType": "WIFI",
		"interfaces": [
			{
				"name": "wlan0",
				"addresses": ["192.168.1.50/24", "2607:f8b0:4005:805::200e/64"],
				"flags": "UP|RUNNING|BROADCAST",
				"mtu": 1500
			},
			{
				"name": "rmnet0",
				"addresses": ["10.15.20.30"],
				"flags": "UP|RUNNING|POINTTOPOINT",
				"mtu": 1420
			}
		],
		"gateways": ["192.168.1.1", "2607:f8b0:4005:805::1"],
		"dnsServers": ["1.1.1.1", "8.8.8.8"]
	}`

	if err := UpdateNetworkState(payload); err != nil {
		t.Fatalf("UpdateNetworkState failed: %v", err)
	}

	netStateMu.RLock()
	if len(customIfs) != 2 {
		netStateMu.RUnlock()
		t.Fatalf("Expected 2 interfaces, got %d", len(customIfs))
	}

	wlan := customIfs[0]
	if wlan.Interface.Name != "wlan0" {
		t.Errorf("Expected wlan0, got %s", wlan.Interface.Name)
	}
	if wlan.Interface.MTU != 1500 {
		t.Errorf("Expected MTU 1500, got %d", wlan.Interface.MTU)
	}
	if len(wlan.AltAddrs) != 2 {
		t.Errorf("Expected 2 addresses for wlan0, got %d", len(wlan.AltAddrs))
	}
	if wlan.AltAddrs[0].String() != "192.168.1.50/24" {
		t.Errorf("Expected 192.168.1.50/24, got %s", wlan.AltAddrs[0].String())
	}
	if wlan.AltAddrs[1].String() != "2607:f8b0:4005:805::200e/64" {
		t.Errorf("Expected 2607:f8b0:4005:805::200e/64, got %s", wlan.AltAddrs[1].String())
	}

	rmnet := customIfs[1]
	if rmnet.Interface.Name != "rmnet0" {
		t.Errorf("Expected rmnet0, got %s", rmnet.Interface.Name)
	}
	if rmnet.Interface.MTU != 1420 {
		t.Errorf("Expected MTU 1420, got %d", rmnet.Interface.MTU)
	}
	if (rmnet.Interface.Flags & net.FlagPointToPoint) == 0 {
		t.Error("Expected PointToPoint flag on rmnet0")
	}
	netStateMu.RUnlock()

	// Test reset with empty string
	if err := UpdateNetworkState(""); err != nil {
		t.Fatalf("UpdateNetworkState reset failed: %v", err)
	}
	netStateMu.RLock()
	if len(customIfs) != 0 {
		t.Errorf("Expected empty customIfs after reset, got %d", len(customIfs))
	}
	netStateMu.RUnlock()
}

func TestUpdateNetworkStateRejectsOversizedJSON(t *testing.T) {
	payload := strings.Repeat("a", MaxTokenStringLength+1)
	if err := UpdateNetworkState(payload); err == nil {
		t.Fatal("expected oversized network state JSON to be rejected")
	}
}

func TestLiveMonitorLifecycle(t *testing.T) {
	// 1. Initially activeMonitor must be nil before prepare/start
	netStateMu.RLock()
	if activeMonitor != nil {
		netStateMu.RUnlock()
		t.Fatal("Expected activeMonitor to be nil initially")
	}
	netStateMu.RUnlock()

	// 2. Setting a live monitor triggers event injection on UpdateNetworkState
	liveMon := netmon.NewStatic()
	netStateMu.Lock()
	activeMonitor = liveMon
	netStateMu.Unlock()

	// UpdateNetworkState should invoke liveMon.InjectEvent() without panic
	payload := `{"isOnline":true,"networkType":"WIFI","interfaces":[{"name":"wlan0","addresses":["192.168.1.100/24"]}]}`
	if err := UpdateNetworkState(payload); err != nil {
		t.Fatalf("UpdateNetworkState with live monitor failed: %v", err)
	}

	// 3. Stop lifecycle resets activeMonitor to nil
	if err := Stop(); err != nil {
		t.Fatalf("Stop failed: %v", err)
	}

	netStateMu.RLock()
	if activeMonitor != nil {
		netStateMu.RUnlock()
		t.Fatal("Expected activeMonitor to be reset to nil after Stop")
	}
	netStateMu.RUnlock()

	// Clean up custom interfaces
	_ = UpdateNetworkState("")
}

type prepareTestClient struct {
	closed bool
}

func (c *prepareTestClient) Ping(context.Context) (tailcat.PingResult, error) {
	return tailcat.PingResult{Latency: time.Millisecond}, nil
}

func (c *prepareTestClient) DiscoPing(context.Context) (*ipnstate.PingResult, error) {
	return nil, errors.New("direct path unavailable in test")
}

func (c *prepareTestClient) Close() error {
	c.closed = true
	return nil
}
func (c *prepareTestClient) DialTCP(context.Context, netip.AddrPort) (net.Conn, error) {
	return nil, errors.New("unexpected DialTCP")
}
func (c *prepareTestClient) DialUDP(context.Context, netip.AddrPort) (net.Conn, error) {
	return nil, errors.New("unexpected DialUDP")
}

func TestPrepareUsesUpstreamUDPDial(t *testing.T) {
	if err := Stop(); err != nil {
		t.Fatalf("reset engine: %v", err)
	}

	var nodeRaw, discoRaw [32]byte
	for i := 0; i < 32; i++ {
		nodeRaw[i] = byte(i + 1)
		discoRaw[i] = byte(i + 33)
	}
	nodePub := key.NodePrivateFromRaw32(mem.B(nodeRaw[:])).Public()
	discoPub := key.DiscoPrivateFromRaw32(mem.B(discoRaw[:])).Public()

	wireMap := map[string]any{
		"p": nodePub.AppendTo(nil),
		"k": discoPub.AppendTo(nil),
		"i": uint64(1),
	}
	cborBytes, _ := cbor.Marshal(wireMap)
	tokenStr := "tc" + base64.RawURLEncoding.EncodeToString(cborBytes)

	fake := &prepareTestClient{}
	originalFactory := newTailcatClient
	newTailcatClient = func(tailcat.Addr) preparedClient { return fake }
	defer func() {
		newTailcatClient = originalFactory
		_ = Stop()
	}()

	if err := Prepare(tokenStr); err != nil {
		t.Fatalf("Prepare: %v", err)
	}
	if globalCore.state != StatePrepared {
		t.Errorf("expected PREPARED, got %s", globalCore.state)
	}
	if globalCore.sess == nil || globalCore.sess.tcpOnly {
		t.Fatal("expected UDP DialUDP path (tcpOnly=false) after upstream application UDP")
	}
}

func TestIsSafeDNSAddrRejectsReservedAndNAT64(t *testing.T) {
	rejected := []string{
		"0.0.0.1", "10.0.0.1", "100.64.0.1", "127.0.0.1", "169.254.169.254",
		"192.0.0.1", "192.0.2.1", "198.18.0.1", "198.51.100.1", "203.0.113.1",
		"224.0.0.1", "240.0.0.1", "100::1", "2001:db8::53", "::1.1.1.1",
		"64:ff9b::127.0.0.1", "64:ff9b:1::1", "::ffff:10.0.0.1", "fe80::1", "fd00::1",
	}
	for _, s := range rejected {
		addr := netip.MustParseAddr(s)
		if isSafeDNSAddr(addr) {
			t.Errorf("isSafeDNSAddr(%q) = true, want false", s)
		}
	}
	allowed := []string{"1.1.1.1", "8.8.8.8", "2606:4700:4700::1111", "64:ff9b::1.1.1.1"}
	for _, s := range allowed {
		addr := netip.MustParseAddr(s)
		if !isSafeDNSAddr(addr) {
			t.Errorf("isSafeDNSAddr(%q) = false, want true", s)
		}
	}
}

func TestUpdateNetworkStateStripsIPv6Zones(t *testing.T) {
	defer func() { _ = UpdateNetworkState("") }()
	payload := `{"isOnline":true,"networkType":"WIFI","interfaces":[{"name":"wlan0","addresses":["fe80::1%wlan0/64","192.168.1.50/24"]}]}`
	if err := UpdateNetworkState(payload); err != nil {
		t.Fatalf("UpdateNetworkState failed: %v", err)
	}
	netStateMu.RLock()
	defer netStateMu.RUnlock()
	if len(customIfs) != 1 || len(customIfs[0].AltAddrs) != 2 {
		t.Fatalf("unexpected customIfs: %+v", customIfs)
	}
}

func TestCBORNestedKeyLengthCapAndUnsafeDerpToken(t *testing.T) {
	var nodeRaw, discoRaw [32]byte
	for i := 0; i < 32; i++ {
		nodeRaw[i] = byte(i + 1)
		discoRaw[i] = byte(i + 33)
	}
	nodePub := key.NodePrivateFromRaw32(mem.B(nodeRaw[:])).Public()
	discoPub := key.DiscoPrivateFromRaw32(mem.B(discoRaw[:])).Public()

	makeToken := func(node map[string]any) string {
		wireMap := map[string]any{
			"p": nodePub.AppendTo(nil),
			"k": discoPub.AppendTo(nil),
			"r": []any{
				map[string]any{
					"i": uint64(900),
					"N": []any{node},
				},
			},
		}
		b, err := cbor.Marshal(wireMap)
		if err != nil {
			t.Fatalf("cbor.Marshal: %v", err)
		}
		return "tc" + base64.RawURLEncoding.EncodeToString(b)
	}

	// Control: a structurally valid embedded region passes.
	if pt, err := ParseToken(makeToken(map[string]any{"h": "derp.example", "4": "none"})); err != nil || pt.Classification != ClassificationValidOfficialResolved {
		t.Fatalf("expected valid control token, got cls=%s code=%s err=%v", pt.Classification, pt.ErrorCode, err)
	}

	// Oversized nested map key (> 128 bytes) must be rejected by strict CBOR validator.
	overKey := strings.Repeat("k", 129)
	if pt, err := ParseToken(makeToken(map[string]any{"h": "derp.example", overKey: "v"})); err == nil || pt.IsConnectable() || pt.ErrorCode != ErrCborMalformed {
		t.Fatalf("expected ERR_CBOR_MALFORMED for oversized nested key, got code=%s err=%v", pt.ErrorCode, err)
	}

	// Unsafe DERP hosts/endpoints must reach the structured-region rules, not fail earlier on shape.
	cases := []struct {
		name string
		node map[string]any
	}{
		{"trailing_dot_localhost", map[string]any{"h": "localhost.", "4": "none"}},
		{"colon_host", map[string]any{"h": "derp.example:443", "4": "none"}},
		{"none_host", map[string]any{"h": "none", "4": "none"}},
		{"nat64_loopback", map[string]any{"h": "derp.example", "6": "64:ff9b::127.0.0.1"}},
		{"local_use_nat64", map[string]any{"h": "derp.example", "6": "64:ff9b:1::1"}},
		{"ipv4_compat_ipv6", map[string]any{"h": "derp.example", "6": "::1.1.1.1"}},
		{"non_ascii_host", map[string]any{"h": "\u0130p6-localhost"}},
	}
	for _, tc := range cases {
		pt, err := ParseToken(makeToken(tc.node))
		if err == nil || pt.IsConnectable() {
			t.Fatalf("%s: expected rejection, got err=%v", tc.name, err)
		}
		if pt.ErrorCode != ErrInvalidStructuredRegion {
			t.Fatalf("%s: expected %s, got %s (%s)", tc.name, ErrInvalidStructuredRegion, pt.ErrorCode, pt.ErrorMessage)
		}
	}

	// Error messages must not echo attacker/token-supplied field names or characters.
	secretField := "super_secret_field_name"
	unknownMap := map[string]any{
		"p":         nodePub.AppendTo(nil),
		"k":         discoPub.AppendTo(nil),
		"i":         uint64(1),
		secretField: "val",
	}
	raw, _ := cbor.Marshal(unknownMap)
	pt, err := ParseToken("tc" + base64.RawURLEncoding.EncodeToString(raw))
	if err == nil || pt.ErrorCode != ErrUnknownField {
		t.Fatalf("expected ERR_UNKNOWN_FIELD, got code=%s err=%v", pt.ErrorCode, err)
	}
	if strings.Contains(pt.ErrorMessage, secretField) || strings.Contains(err.Error(), secretField) {
		t.Fatalf("error message echoed token field name: %q", pt.ErrorMessage)
	}
}
