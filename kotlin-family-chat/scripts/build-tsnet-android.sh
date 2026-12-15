#!/usr/bin/env bash
set -euo pipefail

TAILSCALE_VERSION="${TAILSCALE_VERSION:-v1.78.1}"
OUTPUT_BIN="${1:-member-core/src/main/jniLibs/arm64-v8a/libhearthtsnet.so}"
OUTPUT_DIR="$(dirname "$OUTPUT_BIN")"
mkdir -p "$OUTPUT_DIR"
OUTPUT_ABS="$(cd "$OUTPUT_DIR" && pwd)/$(basename "$OUTPUT_BIN")"

if ! command -v go >/dev/null 2>&1; then
  echo "Error: Go toolchain not found in PATH" >&2
  exit 1
fi

if ! command -v python3 >/dev/null 2>&1; then
  echo "Error: python3 not found in PATH" >&2
  exit 1
fi

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT
export GOCACHE="$WORK_DIR/gocache"
mkdir -p "$GOCACHE"

ORIG_GOROOT="$(go env GOROOT)"
CUSTOM_GOROOT="$WORK_DIR/goroot-android"
echo "Cloning GOROOT (${ORIG_GOROOT}) to ${CUSTOM_GOROOT} for Android non-root DNS, CA & interface patches..."
cp -a "$ORIG_GOROOT" "$CUSTOM_GOROOT"

DNSCONFIG_FILE="$CUSTOM_GOROOT/src/net/dnsconfig_unix.go"
if [ ! -f "$DNSCONFIG_FILE" ]; then
  echo "Error: Expected Go stdlib file not found: $DNSCONFIG_FILE" >&2
  exit 1
fi

python3 - "$DNSCONFIG_FILE" <<'PYEOF'
import re
import sys

path = sys.argv[1]
with open(path, "r", encoding="utf-8") as f:
    src = f.read()

if not re.search(r'^\s*"os"\s*$', src, re.MULTILINE):
    new_src, count = re.subn(r'(import\s*\(\s*\n)', r'\1\t"os"\n', src, count=1)
    if count != 1:
        raise RuntimeError("Failed to inject os import into dnsconfig_unix.go")
    src = new_src

open_pattern = r'(\b\w+),\s*err\s*:=\s*open\(filename\)'
def replace_open(m):
    var = m.group(1)
    return f'''if os.Getenv("HEARTH_FORCE_DNS") == "1" && os.Getenv("HEARTH_DNS_SERVERS") != "" {{
\t\tconf.servers = hearthAndroidFallbackNS()
\t\treturn conf
\t}}
\ttargetFile := filename
\tif envResolv := os.Getenv("HEARTH_RESOLV_CONF"); envResolv != "" && filename == "/etc/resolv.conf" {{
\t\ttargetFile = envResolv
\t}}
\t{var}, err := open(targetFile)
\tif err != nil && targetFile != filename {{
\t\t{var}, err = open(filename)
\t}}'''
src, open_count = re.subn(open_pattern, replace_open, src, count=1)
if open_count != 1:
    raise RuntimeError("Failed to patch open(filename) in dnsconfig_unix.go")

src, ns_count = re.subn(r'conf\.servers\s*=\s*defaultNS', 'conf.servers = hearthAndroidFallbackNS()', src)
if ns_count < 1:
    raise RuntimeError("Failed to replace conf.servers = defaultNS in dnsconfig_unix.go")

src, err_count = re.subn(r'(if err != nil \{[^}]*?)conf\.err\s*=\s*err', r'\1conf.err = nil', src, count=1)
if err_count != 1:
    raise RuntimeError("Failed to clear conf.err on fallback in dnsconfig_unix.go")

helper = '''
func hearthAndroidFallbackNS() []string {
\tif raw := os.Getenv("HEARTH_DNS_SERVERS"); raw != "" {
\t\tvar out []string
\t\tstart := 0
\t\tfor i := 0; i <= len(raw); i++ {
\t\t\tif i == len(raw) || raw[i] == ',' || raw[i] == ';' || raw[i] == ' ' {
\t\t\t\tif i > start {
\t\t\t\t\ts := raw[start:i]
\t\t\t\t\thasBracket := false
\t\t\t\t\tcolonCount := 0
\t\t\t\t\tfor j := 0; j < len(s); j++ {
\t\t\t\t\t\tif s[j] == '[' {
\t\t\t\t\t\t\thasBracket = true
\t\t\t\t\t\t} else if s[j] == ':' {
\t\t\t\t\t\t\tcolonCount++
\t\t\t\t\t\t}
\t\t\t\t\t}
\t\t\t\t\tif colonCount == 0 {
\t\t\t\t\t\ts = s + ":53"
\t\t\t\t\t} else if colonCount > 1 && !hasBracket {
\t\t\t\t\t\ts = "[" + s + "]:53"
\t\t\t\t\t}
\t\t\t\t\tout = append(out, s)
\t\t\t\t}
\t\t\t\tstart = i + 1
\t\t\t}
\t\t}
\t\tif len(out) > 0 {
\t\t\treturn out
\t\t}
\t}
\treturn []string{"223.5.5.5:53", "119.29.29.29:53", "1.1.1.1:53", "8.8.8.8:53"}
}
'''
src = src + "\n" + helper
with open(path, "w", encoding="utf-8") as f:
    f.write(src)
print(f"Patched {path} cleanly (open={open_count}, fallback={ns_count}, err={err_count})")
PYEOF

IFACE_LINUX_FILE="$CUSTOM_GOROOT/src/net/interface_linux.go"
IFACE_COMMON_FILE="$CUSTOM_GOROOT/src/net/interface.go"
if [ ! -f "$IFACE_LINUX_FILE" ]; then
  echo "Error: Expected Go stdlib file not found: $IFACE_LINUX_FILE" >&2
  exit 1
fi

python3 - "$IFACE_LINUX_FILE" "$IFACE_COMMON_FILE" <<'PYEOF'
import re
import sys

linux_path = sys.argv[1]
common_path = sys.argv[2]

with open(linux_path, "r", encoding="utf-8") as f:
    src = f.read()

has_flag_running = False
try:
    with open(common_path, "r", encoding="utf-8") as cf:
        has_flag_running = "FlagRunning" in cf.read()
except OSError:
    has_flag_running = True

if not re.search(r'^\s*"os"\s*$', src, re.MULTILINE):
    src, imp_count = re.subn(r'(import\s*\(\s*\n)', r'\1\t"os"\n', src, count=1)
    if imp_count != 1:
        raise RuntimeError("Failed to inject os import into interface_linux.go")

src, tbl_count = re.subn(
    r'\bfunc\s+interfaceTable\s*\(\s*ifindex\s+int\s*\)\s*\(\s*\[\]Interface\s*,\s*error\s*\)',
    'func origInterfaceTable(ifindex int) ([]Interface, error)',
    src,
    count=1
)
if tbl_count != 1:
    raise RuntimeError("Failed to wrap interfaceTable in interface_linux.go")

src, addr_count = re.subn(
    r'\bfunc\s+interfaceAddrTable\s*\(\s*ifi\s+\*Interface\s*\)\s*\(\s*\[\]Addr\s*,\s*error\s*\)',
    'func origInterfaceAddrTable(ifi *Interface) ([]Addr, error)',
    src,
    count=1
)
if addr_count != 1:
    raise RuntimeError("Failed to wrap interfaceAddrTable in interface_linux.go")

src, mcast_count = re.subn(
    r'\bfunc\s+interfaceMulticastAddrTable\s*\(\s*ifi\s+\*Interface\s*\)\s*\(\s*\[\]Addr\s*,\s*error\s*\)',
    'func origInterfaceMulticastAddrTable(ifi *Interface) ([]Addr, error)',
    src,
    count=1
)
if mcast_count != 1:
    raise RuntimeError("Failed to wrap interfaceMulticastAddrTable in interface_linux.go")

running_case = "case 'R':\n\t\t\t\tflags |= FlagRunning\n" if has_flag_running else ""
running_flag = " | FlagRunning" if has_flag_running else ""

patch = f'''
func interfaceTable(ifindex int) ([]Interface, error) {{
\tif ifaces, ok := hearthReadInterfaces(ifindex); ok {{
\t\treturn ifaces, nil
\t}}
\tifaces, err := origInterfaceTable(ifindex)
\tif err == nil {{
\t\treturn ifaces, nil
\t}}
\tif ifindex == 0 || ifindex == 1 {{
\t\treturn []Interface{{{{
\t\t\tIndex: 1,
\t\t\tMTU:   65536,
\t\t\tName:  "lo",
\t\t\tFlags: FlagUp | FlagLoopback{running_flag},
\t\t}}}}, nil
\t}}
\treturn nil, nil
}}

func interfaceAddrTable(ifi *Interface) ([]Addr, error) {{
\tif addrs, ok := hearthReadAddrs(ifi); ok {{
\t\treturn addrs, nil
\t}}
\taddrs, err := origInterfaceAddrTable(ifi)
\tif err == nil {{
\t\treturn addrs, nil
\t}}
\tif ifi == nil || ifi.Index == 1 || ifi.Name == "lo" {{
\t\treturn []Addr{{&IPNet{{IP: IPv4(127, 0, 0, 1), Mask: CIDRMask(8, 32)}}}}, nil
\t}}
\treturn nil, nil
}}

func interfaceMulticastAddrTable(ifi *Interface) ([]Addr, error) {{
\taddrs, err := origInterfaceMulticastAddrTable(ifi)
\tif err == nil {{
\t\treturn addrs, nil
\t}}
\treturn nil, nil
}}

func hearthReadInterfaces(ifindex int) ([]Interface, bool) {{
\tpath := os.Getenv("HEARTH_IFACES_FILE")
\tif path == "" {{
\t\treturn nil, false
\t}}
\tdata, err := os.ReadFile(path)
\tif err != nil {{
\t\treturn nil, false
\t}}
\tvar out []Interface
\tfor _, line := range hearthSplitLines(string(data)) {{
\t\tif line == "" {{
\t\t\tcontinue
\t\t}}
\t\tfields := hearthSplitSep(line, '|')
\t\tif len(fields) < 4 {{
\t\t\tcontinue
\t\t}}
\t\tidx, ok1 := hearthParseInt(fields[0])
\t\tmtu, ok2 := hearthParseInt(fields[2])
\t\tif !ok1 || idx <= 0 {{
\t\t\tcontinue
\t\t}}
\t\tif !ok2 || mtu <= 0 {{
\t\t\tmtu = 1500
\t\t}}
\t\tif ifindex != 0 && idx != ifindex {{
\t\t\tcontinue
\t\t}}
\t\tvar flags Flags
\t\tfor i := 0; i < len(fields[3]); i++ {{
\t\t\tswitch fields[3][i] {{
\t\t\tcase 'U':
\t\t\t\tflags |= FlagUp
\t\t\tcase 'B':
\t\t\t\tflags |= FlagBroadcast
\t\t\tcase 'L':
\t\t\t\tflags |= FlagLoopback
\t\t\tcase 'P':
\t\t\t\tflags |= FlagPointToPoint
\t\t\tcase 'M':
\t\t\t\tflags |= FlagMulticast
\t\t\t{running_case}
\t\t\t}}
\t\t}}
\t\tout = append(out, Interface{{
\t\t\tIndex: idx,
\t\t\tMTU:   mtu,
\t\t\tName:  fields[1],
\t\t\tFlags: flags,
\t\t}})
\t}}
\tif len(out) == 0 {{
\t\treturn nil, false
\t}}
\treturn out, true
}}

func hearthReadAddrs(ifi *Interface) ([]Addr, bool) {{
\tpath := os.Getenv("HEARTH_IFACES_FILE")
\tif path == "" {{
\t\treturn nil, false
\t}}
\tdata, err := os.ReadFile(path)
\tif err != nil {{
\t\treturn nil, false
\t}}
\tvar out []Addr
\tmatchedAnyLine := false
\tfor _, line := range hearthSplitLines(string(data)) {{
\t\tif line == "" {{
\t\t\tcontinue
\t\t}}
\t\tfields := hearthSplitSep(line, '|')
\t\tif len(fields) < 5 {{
\t\t\tcontinue
\t\t}}
\t\tidx, ok := hearthParseInt(fields[0])
\t\tif !ok || idx <= 0 {{
\t\t\tcontinue
\t\t}}
\t\tif ifi != nil && ifi.Index != idx && (ifi.Name == "" || ifi.Name != fields[1]) {{
\t\t\tcontinue
\t\t}}
\t\tmatchedAnyLine = true
\t\tif fields[4] == "" {{
\t\t\tcontinue
\t\t}}
\t\tfor _, cidr := range hearthSplitSep(fields[4], ',') {{
\t\t\tif cidr == "" {{
\t\t\t\tcontinue
\t\t\t}}
\t\t\tip, ipNet, err := ParseCIDR(cidr)
\t\t\tif err != nil || ipNet == nil {{
\t\t\t\tcontinue
\t\t\t}}
\t\t\tout = append(out, &IPNet{{
\t\t\t\tIP:   ip,
\t\t\t\tMask: ipNet.Mask,
\t\t\t}})
\t\t}}
\t}}
\tif !matchedAnyLine && len(out) == 0 {{
\t\treturn nil, false
\t}}
\treturn out, true
}}

func hearthSplitLines(s string) []string {{
\tvar out []string
\tstart := 0
\tfor i := 0; i <= len(s); i++ {{
\t\tif i == len(s) || s[i] == '\\n' {{
\t\t\tline := s[start:i]
\t\t\tif len(line) > 0 && line[len(line)-1] == '\\r' {{
\t\t\t\tline = line[:len(line)-1]
\t\t\t}}
\t\t\tout = append(out, line)
\t\t\tstart = i + 1
\t\t}}
\t}}
\treturn out
}}

func hearthSplitSep(s string, sep byte) []string {{
\tvar out []string
\tstart := 0
\tfor i := 0; i <= len(s); i++ {{
\t\tif i == len(s) || s[i] == sep {{
\t\t\tout = append(out, s[start:i])
\t\t\tstart = i + 1
\t\t}}
\t}}
\treturn out
}}

func hearthParseInt(s string) (int, bool) {{
\tif s == "" {{
\t\treturn 0, false
\t}}
\tv := 0
\tfor i := 0; i < len(s); i++ {{
\t\tc := s[i]
\t\tif c < '0' || c > '9' {{
\t\t\treturn 0, false
\t\t}}
\t\tv = v*10 + int(c-'0')
\t}}
\treturn v, true
}}
'''

with open(linux_path, "w", encoding="utf-8") as f:
    f.write(src + "\n" + patch)
print(f"Patched {linux_path} cleanly for Android non-root net.Interfaces/InterfaceAddrs/MulticastAddrs")
PYEOF

ROOT_LINUX_FILE="$CUSTOM_GOROOT/src/crypto/x509/root_linux.go"
if [ -f "$ROOT_LINUX_FILE" ]; then
  python3 - "$ROOT_LINUX_FILE" <<'PYEOF'
import re
import sys

path = sys.argv[1]
with open(path, "r", encoding="utf-8") as f:
    src = f.read()

m = re.search(r'(var\s+certDirectories\s*=\s*\[\]string\s*\{)([^}]*)(\})', src, re.DOTALL)
if not m:
    raise RuntimeError("Failed to find certDirectories in crypto/x509/root_linux.go")

body = m.group(2)
additions = []
for d in ("/apex/com.android.conscrypt/cacerts", "/system/etc/security/cacerts"):
    if d not in body:
        additions.append(f'\t"{d}",')

if additions:
    new_body = body.rstrip() + "\n" + "\n".join(additions) + "\n"
    src = src[:m.start(2)] + new_body + src[m.end(2):]
    with open(path, "w", encoding="utf-8") as f:
        f.write(src)
print(f"Patched {path} with Android CA directories")
PYEOF
fi

cat <<'GOEOF' > "$CUSTOM_GOROOT/src/net/hearth_android_net_test.go"
package net

import (
	"os"
	"path/filepath"
	"testing"
)

func TestHearthAndroidNetAndDNS(t *testing.T) {
	ifacesFile := filepath.Join(t.TempDir(), "ifaces.txt")
	content := "1|lo|65536|ULR|127.0.0.1/8\n2|wlan0|1500|UBMR|192.168.1.20/24\n"
	if err := os.WriteFile(ifacesFile, []byte(content), 0o600); err != nil {
		t.Fatal(err)
	}
	t.Setenv("HEARTH_IFACES_FILE", ifacesFile)

	ifaces, err := Interfaces()
	if err != nil {
		t.Fatalf("Interfaces failed: %v", err)
	}
	if len(ifaces) != 2 || ifaces[1].Name != "wlan0" {
		t.Fatalf("unexpected interfaces: %+v", ifaces)
	}
	addrs, err := InterfaceAddrs()
	if err != nil {
		t.Fatalf("InterfaceAddrs failed: %v", err)
	}
	if len(addrs) < 2 {
		t.Fatalf("expected >= 2 interface addrs, got %d", len(addrs))
	}
	if _, err := ifaces[1].MulticastAddrs(); err != nil {
		t.Fatalf("MulticastAddrs failed: %v", err)
	}

	t.Setenv("HEARTH_FORCE_DNS", "1")
	t.Setenv("HEARTH_DNS_SERVERS", "223.5.5.5,119.29.29.29")
	conf := dnsReadConfig("/etc/resolv.conf")
	if conf.err != nil || len(conf.servers) < 2 {
		t.Fatalf("dnsReadConfig fallback failed: err=%v servers=%v", conf.err, conf.servers)
	}
}
GOEOF

export GOROOT="$CUSTOM_GOROOT"
export PATH="$GOROOT/bin:$PATH"
export GOTOOLCHAIN=local

echo "Verifying patched Go stdlib net package..."
(cd "$CUSTOM_GOROOT/src/net" && CGO_ENABLED=0 go test -v -run TestHearthAndroidNetAndDNS .)
(cd "$CUSTOM_GOROOT/src/net" && CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build -a .)
rm -f "$CUSTOM_GOROOT/src/net/hearth_android_net_test.go"

SRC_DIR="$WORK_DIR/hearthtsnet-src"
mkdir -p "$SRC_DIR"

cat <<EOF > "$SRC_DIR/go.mod"
module hearthtsnet

go 1.23

require tailscale.com ${TAILSCALE_VERSION}
EOF

cat <<'GOEOF' > "$SRC_DIR/main.go"
package main

import (
	"context"
	"encoding/json"
	"flag"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tsnet"
)

type PeerSummary struct {
	ID       string   `json:"id"`
	HostName string   `json:"hostName"`
	DNSName  string   `json:"dnsName"`
	IP       string   `json:"ip"`
	Online   bool     `json:"online"`
	Tags     []string `json:"tags"`
}

type NodeStatus struct {
	Online       bool          `json:"online"`
	BackendState string        `json:"backendState"`
	Hostname     string        `json:"hostname"`
	IP           string        `json:"ip"`
	DNSName      string        `json:"dnsName"`
	Error        string        `json:"error"`
	Peers        []PeerSummary `json:"peers"`
}

func initAndroidDNS() {
	servers := parseDNSServers()
	localProxy := strings.TrimSpace(os.Getenv("HEARTH_LOCAL_DNS_ADDR"))
	var rr atomic.Uint64
	baseDialer := &net.Dialer{Timeout: 3 * time.Second}
	localDialer := &net.Dialer{Timeout: 1500 * time.Millisecond}
	net.DefaultResolver.PreferGo = true
	net.DefaultResolver.Dial = func(ctx context.Context, network, address string) (net.Conn, error) {
		if localProxy != "" {
			localNet := network
			if strings.HasPrefix(network, "udp") {
				localNet = "udp4"
			} else if strings.HasPrefix(network, "tcp") {
				localNet = "tcp4"
			}
			if conn, err := localDialer.DialContext(ctx, localNet, localProxy); err == nil {
				return conn, nil
			}
		}
		target := address
		if isLoopbackDNS(address) && len(servers) > 0 {
			idx := rr.Add(1) - 1
			target = servers[int(idx)%len(servers)]
		}
		conn, err := baseDialer.DialContext(ctx, network, target)
		if err == nil {
			return conn, nil
		}
		for _, alt := range servers {
			if alt == target {
				continue
			}
			if altConn, altErr := baseDialer.DialContext(ctx, network, alt); altErr == nil {
				return altConn, nil
			}
		}
		return nil, err
	}
}

func parseDNSServers() []string {
	raw := strings.TrimSpace(os.Getenv("HEARTH_DNS_SERVERS"))
	if raw == "" {
		return []string{"223.5.5.5:53", "119.29.29.29:53", "1.1.1.1:53", "8.8.8.8:53"}
	}
	parts := strings.FieldsFunc(raw, func(r rune) bool {
		return r == ',' || r == ';' || r == ' '
	})
	var out []string
	for _, p := range parts {
		s := strings.TrimSpace(p)
		if s == "" {
			continue
		}
		if !strings.Contains(s, ":") {
			s += ":53"
		} else if strings.Count(s, ":") > 1 && !strings.HasPrefix(s, "[") {
			s = "[" + s + "]:53"
		}
		out = append(out, s)
	}
	if len(out) == 0 {
		return []string{"223.5.5.5:53", "119.29.29.29:53", "1.1.1.1:53", "8.8.8.8:53"}
	}
	return out
}

func isLoopbackDNS(addr string) bool {
	return strings.HasPrefix(addr, "127.0.0.1:") ||
		strings.HasPrefix(addr, "[::1]:") ||
		strings.HasPrefix(addr, "::1:")
}

func proxyConn(a, b net.Conn) {
	defer a.Close()
	defer b.Close()
	type closeWriter interface {
		CloseWrite() error
	}
	done := make(chan struct{}, 2)
	go func() {
		_, _ = io.Copy(a, b)
		if cw, ok := a.(closeWriter); ok {
			_ = cw.CloseWrite()
		}
		done <- struct{}{}
	}()
	go func() {
		_, _ = io.Copy(b, a)
		if cw, ok := b.(closeWriter); ok {
			_ = cw.CloseWrite()
		}
		done <- struct{}{}
	}()
	<-done
	<-done
}

func main() {
	initAndroidDNS()
	if ifaces, err := net.Interfaces(); err != nil {
		log.Printf("[tsnet] net.Interfaces precheck warning: %v", err)
	} else {
		log.Printf("[tsnet] net.Interfaces precheck ok: %d interfaces", len(ifaces))
	}

	hostname := flag.String("hostname", "hearth-member", "Tailscale node hostname")
	authKey := flag.String("authkey", os.Getenv("TS_AUTHKEY"), "Tailscale AuthKey")
	controlURL := flag.String("controlurl", os.Getenv("TS_CONTROL_URL"), "Optional custom control URL")
	stateDir := flag.String("statedir", "./tsnet-state", "State storage directory")
	localBackend := flag.String("local-backend", "127.0.0.1:3000", "Local Ktor backend address")
	listenPort := flag.String("listen-port", "3000", "Tailnet port to expose")
	controlAddr := flag.String("control-addr", "127.0.0.1:3491", "Local HTTP control server address")
	flag.Parse()

	_ = os.MkdirAll(*stateDir, 0o700)

	var statusMu sync.RWMutex
	currentStatus := NodeStatus{
		BackendState: "Starting",
		Hostname:     *hostname,
		Peers:        []PeerSummary{},
	}
	setStatus := func(fn func(*NodeStatus)) {
		statusMu.Lock()
		defer statusMu.Unlock()
		fn(&currentStatus)
	}

	srv := &tsnet.Server{
		Hostname:   *hostname,
		AuthKey:    strings.TrimSpace(*authKey),
		ControlURL: strings.TrimSpace(*controlURL),
		Dir:        *stateDir,
		Logf: func(format string, args ...any) {
			log.Printf("[tsnet] "+format, args...)
		},
	}
	defer srv.Close()

	var bridgesMu sync.Mutex
	bridges := map[string]string{}

	ctlMux := http.NewServeMux()
	ctlMux.HandleFunc("/status", func(w http.ResponseWriter, r *http.Request) {
		statusMu.RLock()
		snap := currentStatus
		statusMu.RUnlock()
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(snap)
	})
	ctlMux.HandleFunc("/bridge", func(w http.ResponseWriter, r *http.Request) {
		target := strings.TrimSpace(r.URL.Query().Get("target"))
		if target == "" {
			http.Error(w, `{"error":"missing target"}`, http.StatusBadRequest)
			return
		}
		if !strings.Contains(target, ":") {
			target = target + ":3000"
		}
		bridgesMu.Lock()
		if existing, ok := bridges[target]; ok {
			bridgesMu.Unlock()
			w.Header().Set("Content-Type", "application/json")
			_ = json.NewEncoder(w).Encode(map[string]string{"listenAddr": existing, "target": target})
			return
		}
		ln, err := net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			bridgesMu.Unlock()
			http.Error(w, `{"error":"listen failed"}`, http.StatusInternalServerError)
			return
		}
		listenAddr := ln.Addr().String()
		bridges[target] = listenAddr
		bridgesMu.Unlock()

		go func(dst string, l net.Listener) {
			for {
				c, acceptErr := l.Accept()
				if acceptErr != nil {
					return
				}
				go func(localConn net.Conn) {
					dialCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
					remoteConn, dialErr := srv.Dial(dialCtx, "tcp", dst)
					cancel()
					if dialErr != nil {
						_ = localConn.Close()
						return
					}
					proxyConn(localConn, remoteConn)
				}(c)
			}
		}(target, ln)

		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]string{"listenAddr": listenAddr, "target": target})
	})

	ctlServer := &http.Server{
		Addr:    *controlAddr,
		Handler: ctlMux,
	}
	go func() {
		log.Printf("Control HTTP listening on %s", *controlAddr)
		if err := ctlServer.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Printf("Control HTTP error: %v", err)
		}
	}()

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	go func() {
		var st *ipnstate.Status
		backoff := 5 * time.Second
		for {
			if ctx.Err() != nil {
				return
			}
			upCtx, cancel := context.WithTimeout(ctx, 60*time.Second)
			var err error
			st, err = srv.Up(upCtx)
			cancel()
			if err == nil {
				break
			}
			log.Printf("tsnet Up error (retrying in %v): %v", backoff, err)
			setStatus(func(s *NodeStatus) {
				s.Online = false
				s.BackendState = "Retrying"
				s.Error = err.Error()
			})
			timer := time.NewTimer(backoff)
			select {
			case <-ctx.Done():
				timer.Stop()
				return
			case <-timer.C:
			}
			if backoff < 30*time.Second {
				backoff += 5 * time.Second
				if backoff > 30*time.Second {
					backoff = 30 * time.Second
				}
			}
		}

		applyStatus := func() {
			lc, lcErr := srv.LocalClient()
			if lcErr != nil {
				return
			}
			cctx, ccancel := context.WithTimeout(ctx, 5*time.Second)
			cur, stErr := lc.Status(cctx)
			ccancel()
			if stErr != nil || cur == nil {
				return
			}
			selfIP := ""
			selfDNS := ""
			if cur.Self != nil {
				selfDNS = strings.TrimSuffix(cur.Self.DNSName, ".")
				for _, ip := range cur.Self.TailscaleIPs {
					if ip.Is4() {
						selfIP = ip.String()
						break
					}
				}
				if selfIP == "" && len(cur.Self.TailscaleIPs) > 0 {
					selfIP = cur.Self.TailscaleIPs[0].String()
				}
			}
			peers := make([]PeerSummary, 0, len(cur.Peer))
			for _, p := range cur.Peer {
				pip := ""
				for _, ip := range p.TailscaleIPs {
					if ip.Is4() {
						pip = ip.String()
						break
					}
				}
				var tags []string
				if p.Tags != nil {
					for i := 0; i < p.Tags.Len(); i++ {
						tags = append(tags, p.Tags.At(i))
					}
				}
				peers = append(peers, PeerSummary{
					ID:       string(p.ID),
					HostName: p.HostName,
					DNSName:  strings.TrimSuffix(p.DNSName, "."),
					IP:       pip,
					Online:   p.Online,
					Tags:     tags,
				})
			}
			setStatus(func(s *NodeStatus) {
				s.BackendState = cur.BackendState
				s.Online = cur.BackendState == "Running" && selfIP != ""
				s.IP = selfIP
				s.DNSName = selfDNS
				s.Error = ""
				s.Peers = peers
			})
		}

		if st != nil && st.Self != nil {
			applyStatus()
		}

		ln, lnErr := srv.Listen("tcp", ":"+*listenPort)
		if lnErr != nil {
			setStatus(func(s *NodeStatus) {
				s.Error = "tsnet listen error: " + lnErr.Error()
			})
			log.Printf("tsnet Listen error: %v", lnErr)
		} else {
			go func() {
				defer ln.Close()
				for {
					c, aErr := ln.Accept()
					if aErr != nil {
						return
					}
					go func(remote net.Conn) {
						backendConn, dErr := net.DialTimeout("tcp", *localBackend, 5*time.Second)
						if dErr != nil {
							_ = remote.Close()
							return
						}
						proxyConn(remote, backendConn)
					}(c)
				}
			}()
		}

		ticker := time.NewTicker(8 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				applyStatus()
			}
		}
	}()

	<-ctx.Done()
	_ = ctlServer.Shutdown(context.Background())
}
GOEOF

echo "Resolving and vendoring Go dependencies for hearthtsnet..."
(
  cd "$SRC_DIR"
  go mod tidy
  go mod vendor
)

python3 - "$SRC_DIR/vendor/tailscale.com" <<'PYEOF'
import os
import re
import sys

ts_root = sys.argv[1]

# 1. Patch netmon_linux.go so SELinux EACCES on NETLINK_ROUTE falls back to a polling monitor instead of failing tsnet.Up
netmon_dir = os.path.join(ts_root, "net", "netmon")
netmon_go = os.path.join(netmon_dir, "netmon.go")
netmon_linux = os.path.join(netmon_dir, "netmon_linux.go")

if os.path.isfile(netmon_go) and os.path.isfile(netmon_linux):
    with open(netmon_go, "r", encoding="utf-8") as f:
        nm_src = f.read()
    with open(netmon_linux, "r", encoding="utf-8") as f:
        nl_src = f.read()

    m_sig = re.search(r'\bfunc\s+newOSMonitor\s*\(([^)]*)\)\s*\(\s*osMonitor\s*,\s*error\s*\)', nl_src)
    m_iface = re.search(r'type\s+osMonitor\s+interface\s*\{([^}]*)\}', nm_src, re.DOTALL)
    if m_sig and m_iface:
        params = m_sig.group(1).strip()
        param_names = []
        for part in params.split(","):
            tokens = part.strip().split()
            if tokens:
                param_names.append(tokens[0])
        call_args = ", ".join(param_names)

        # Verify expected osMonitor methods and unspecifiedMessage in netmon.go
        iface_lines = [ln.strip() for ln in m_iface.group(1).splitlines() if ln.strip() and not ln.strip().startswith("//")]
        has_receive = any("Receive()" in ln for ln in iface_lines)
        has_close = any("Close()" in ln for ln in iface_lines)
        has_unspec = re.search(r'\btype\s+unspecifiedMessage\b', nm_src) is not None
        if len(iface_lines) == 2 and has_receive and has_close and has_unspec:
            nl_src = re.sub(
                r'\bfunc\s+newOSMonitor\s*\(([^)]*)\)\s*\(\s*osMonitor\s*,\s*error\s*\)',
                r'func origNewOSMonitor(\1) (osMonitor, error)',
                nl_src,
                count=1
            )
            if not re.search(r'^\s*"time"\s*$', nl_src, re.MULTILINE):
                nl_src = re.sub(r'(import\s*\(\s*\n)', r'\1\t"time"\n', nl_src, count=1)
            if not re.search(r'^\s*"sync"\s*$', nl_src, re.MULTILINE):
                nl_src = re.sub(r'(import\s*\(\s*\n)', r'\1\t"sync"\n', nl_src, count=1)
            if not re.search(r'^\s*"errors"\s*$', nl_src, re.MULTILINE):
                nl_src = re.sub(r'(import\s*\(\s*\n)', r'\1\t"errors"\n', nl_src, count=1)
            fallback_code = f'''
func newOSMonitor({params}) (osMonitor, error) {{
\tmon, err := origNewOSMonitor({call_args})
\tif err == nil {{
\t\treturn mon, nil
\t}}
\treturn &hearthPollingOSMonitor{{done: make(chan struct{{}})}}, nil
}}

type hearthPollingOSMonitor struct {{
\tonce sync.Once
\tdone chan struct{{}}
}}

func (m *hearthPollingOSMonitor) Close() error {{
\tm.once.Do(func() {{ close(m.done) }})
\treturn nil
}}

func (m *hearthPollingOSMonitor) Receive() (message, error) {{
\tt := time.NewTimer(15 * time.Second)
\tdefer t.Stop()
\tselect {{
\tcase <-m.done:
\t\treturn nil, errors.New("closed")
\tcase <-t.C:
\t\treturn unspecifiedMessage{{}}, nil
\t}}
}}
'''
            with open(netmon_linux, "w", encoding="utf-8") as f:
                f.write(nl_src + "\n" + fallback_code)
            print("Patched vendor/tailscale.com/net/netmon/netmon_linux.go with Android polling fallback")
        else:
            print(f"Skipped netmon_linux.go fallback (unexpected osMonitor methods: {iface_lines!r})")
    else:
        print("Skipped netmon_linux.go fallback (signature not matched)")

# 2. Patch interfaces_linux.go so /proc/net/route EACCES on Android falls back to HEARTH_DEFAULT_IFACE cleanly
iface_linux = os.path.join(ts_root, "net", "interfaces", "interfaces_linux.go")
if os.path.isfile(iface_linux):
    with open(iface_linux, "r", encoding="utf-8") as f:
        il_src = f.read()
    m_dr = re.search(r'\bfunc\s+defaultRouteFromProc\s*\(\s*\)\s*\(\s*DefaultRouteDetails\s*,\s*error\s*\)', il_src)
    if m_dr:
        if not re.search(r'^\s*"os"\s*$', il_src, re.MULTILINE):
            il_src = re.sub(r'(import\s*\(\s*\n)', r'\1\t"os"\n', il_src, count=1)
        il_src = re.sub(
            r'\bfunc\s+defaultRouteFromProc\s*\(\s*\)\s*\(\s*DefaultRouteDetails\s*,\s*error\s*\)',
            'func origDefaultRouteFromProc() (DefaultRouteDetails, error)',
            il_src,
            count=1
        )
        il_src += '''
func defaultRouteFromProc() (DefaultRouteDetails, error) {
\td, err := origDefaultRouteFromProc()
\tif err == nil && d.InterfaceName != "" {
\t\treturn d, nil
\t}
\tif iface := os.Getenv("HEARTH_DEFAULT_IFACE"); iface != "" {
\t\treturn DefaultRouteDetails{InterfaceName: iface}, nil
\t}
\treturn d, err
}
'''
        with open(iface_linux, "w", encoding="utf-8") as f:
            f.write(il_src)
        print("Patched vendor/tailscale.com/net/interfaces/interfaces_linux.go with HEARTH_DEFAULT_IFACE fallback")
    else:
        print("Note: defaultRouteFromProc not found in interfaces_linux.go; relying on net.Interfaces patch")
PYEOF

echo "Cross-compiling static linux/arm64 libhearthtsnet.so..."
(
  cd "$SRC_DIR"
  CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build \
    -a \
    -mod=vendor \
    -trimpath \
    -ldflags="-s -w" \
    -o "$OUTPUT_ABS" \
    .
)

chmod +x "$OUTPUT_ABS"
if ! head -c 4 "$OUTPUT_ABS" | grep -q $'\x7fELF'; then
  echo "Error: Built libhearthtsnet.so is not a valid ELF binary" >&2
  exit 1
fi
ls -lh "$OUTPUT_ABS"
