#!/usr/bin/env bash
set -euo pipefail

CLOUDFLARED_VERSION="${CLOUDFLARED_VERSION:-2025.2.1}"
OUTPUT_BIN="${1:-member-core/src/main/jniLibs/arm64-v8a/libcloudflared.so}"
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

if [ -n "${CLOUDFLARED_SRC_DIR:-}" ] && [ -f "${CLOUDFLARED_SRC_DIR}/go.mod" ]; then
  SRC_DIR="$WORK_DIR/cloudflared-src"
  cp -a "$CLOUDFLARED_SRC_DIR" "$SRC_DIR"
else
  SRC_DIR="$WORK_DIR/cloudflared-src"
  echo "Cloning cloudflare/cloudflared (${CLOUDFLARED_VERSION})..."
  git clone --depth 1 --branch "$CLOUDFLARED_VERSION" https://github.com/cloudflare/cloudflared.git "$SRC_DIR"
fi

ORIG_GOROOT="$(go env GOROOT)"
CUSTOM_GOROOT="$WORK_DIR/goroot-android"
echo "Cloning GOROOT (${ORIG_GOROOT}) to ${CUSTOM_GOROOT} for Android non-root DNS patch..."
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

# 1. Ensure "os" is imported in net/dnsconfig_unix.go
if not re.search(r'^\s*"os"\s*$', src, re.MULTILINE):
    new_src, count = re.subn(r'(import\s*\(\s*\n)', r'\1\t"os"\n', src, count=1)
    if count != 1:
        raise RuntimeError("Failed to inject os import into dnsconfig_unix.go")
    src = new_src

# 2. Allow HEARTH_FORCE_DNS=1 to return hearthAndroidFallbackNS() with explicit host:port entries,
#    and redirect /etc/resolv.conf reads to HEARTH_RESOLV_CONF when set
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

# 3. Replace defaultNS (127.0.0.1:53 / [::1]:53) fallback with hearthAndroidFallbackNS()
fallback_pattern = r'conf\.servers\s*=\s*defaultNS'
src, ns_count = re.subn(fallback_pattern, 'conf.servers = hearthAndroidFallbackNS()', src)
if ns_count < 1:
    raise RuntimeError("Failed to replace conf.servers = defaultNS in dnsconfig_unix.go")

# 4. Do not surface resolv.conf open error when Android fallback nameservers are populated
err_pattern = r'(if err != nil \{[^}]*?)conf\.err\s*=\s*err'
src, err_count = re.subn(err_pattern, r'\1conf.err = nil', src, count=1)
if err_count != 1:
    raise RuntimeError("Failed to clear conf.err on fallback in dnsconfig_unix.go")

# 5. Append pure-Go Android DNS fallback resolver helper (zero extra imports)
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
\treturn []string{"1.1.1.1:53", "223.5.5.5:53", "119.29.29.29:53", "8.8.8.8:53"}
}
'''
src = src + "\n" + helper
with open(path, "w", encoding="utf-8") as f:
    f.write(src)
print(f"Patched {path} cleanly (open={open_count}, fallback={ns_count}, err={err_count})")
PYEOF

IFACE_LINUX_FILE="$CUSTOM_GOROOT/src/net/interface_linux.go"
if [ -f "$IFACE_LINUX_FILE" ]; then
  python3 - "$IFACE_LINUX_FILE" <<'PYEOF'
import re
import sys

path = sys.argv[1]
with open(path, "r", encoding="utf-8") as f:
    src = f.read()

src, tbl_count = re.subn(
    r'\bfunc\s+interfaceTable\s*\(\s*ifindex\s+int\s*\)\s*\(\s*\[\]Interface\s*,\s*error\s*\)',
    'func origInterfaceTable(ifindex int) ([]Interface, error)',
    src,
    count=1
)
src, addr_count = re.subn(
    r'\bfunc\s+interfaceAddrTable\s*\(\s*ifi\s+\*Interface\s*\)\s*\(\s*\[\]Addr\s*,\s*error\s*\)',
    'func origInterfaceAddrTable(ifi *Interface) ([]Addr, error)',
    src,
    count=1
)
src, mcast_count = re.subn(
    r'\bfunc\s+interfaceMulticastAddrTable\s*\(\s*ifi\s+\*Interface\s*\)\s*\(\s*\[\]Addr\s*,\s*error\s*\)',
    'func origInterfaceMulticastAddrTable(ifi *Interface) ([]Addr, error)',
    src,
    count=1
)
if tbl_count != 1 or addr_count != 1 or mcast_count != 1:
    raise RuntimeError(f"Failed to wrap interface functions in {path}")

patch = '''
func interfaceTable(ifindex int) ([]Interface, error) {
\tifaces, err := origInterfaceTable(ifindex)
\tif err == nil {
\t\treturn ifaces, nil
\t}
\tif ifindex == 0 || ifindex == 1 {
\t\treturn []Interface{{
\t\t\tIndex: 1,
\t\t\tMTU:   65536,
\t\t\tName:  "lo",
\t\t\tFlags: FlagUp | FlagLoopback,
\t\t}}, nil
\t}
\treturn nil, nil
}

func interfaceAddrTable(ifi *Interface) ([]Addr, error) {
\taddrs, err := origInterfaceAddrTable(ifi)
\tif err == nil {
\t\treturn addrs, nil
\t}
\tif ifi == nil || ifi.Index == 1 || ifi.Name == "lo" {
\t\treturn []Addr{&IPNet{IP: IPv4(127, 0, 0, 1), Mask: CIDRMask(8, 32)}}, nil
\t}
\treturn nil, nil
}

func interfaceMulticastAddrTable(ifi *Interface) ([]Addr, error) {
\taddrs, err := origInterfaceMulticastAddrTable(ifi)
\tif err == nil {
\t\treturn addrs, nil
\t}
\treturn nil, nil
}
'''
with open(path, "w", encoding="utf-8") as f:
    f.write(src + "\n" + patch)
print(f"Patched {path} cleanly for non-root Android interfaces")
PYEOF
fi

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

# Verify patched Go stdlib net package in CI before building cloudflared
cat <<'GOEOF' > "$CUSTOM_GOROOT/src/net/hearth_dns_test.go"
package net

import (
	"os"
	"path/filepath"
	"testing"
)

func TestHearthAndroidDNSFallback(t *testing.T) {
	t.Setenv("HEARTH_DNS_SERVERS", "223.5.5.5,119.29.29.29")
	conf := dnsReadConfig(filepath.Join(t.TempDir(), "missing-resolv.conf"))
	if conf.err != nil {
		t.Fatalf("expected nil conf.err on fallback, got %v", conf.err)
	}
	if len(conf.servers) < 2 || conf.servers[0] != "223.5.5.5:53" || conf.servers[1] != "119.29.29.29:53" {
		t.Fatalf("unexpected fallback servers: %v", conf.servers)
	}

	customResolv := filepath.Join(t.TempDir(), "resolv.conf")
	if err := os.WriteFile(customResolv, []byte("nameserver 9.9.9.9\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	t.Setenv("HEARTH_RESOLV_CONF", customResolv)
	envConf := dnsReadConfig("/etc/resolv.conf")
	if envConf.err != nil {
		t.Fatalf("expected nil envConf.err, got %v", envConf.err)
	}
	if len(envConf.servers) != 1 || envConf.servers[0] != "9.9.9.9:53" {
		t.Fatalf("unexpected env resolv servers: %v", envConf.servers)
	}

	t.Setenv("HEARTH_FORCE_DNS", "1")
	t.Setenv("HEARTH_DNS_SERVERS", "127.0.0.1:45353,1.1.1.1:53")
	forcedConf := dnsReadConfig("/etc/resolv.conf")
	if forcedConf.err != nil {
		t.Fatalf("expected nil forcedConf.err, got %v", forcedConf.err)
	}
	if len(forcedConf.servers) < 2 || forcedConf.servers[0] != "127.0.0.1:45353" || forcedConf.servers[1] != "1.1.1.1:53" {
		t.Fatalf("unexpected forced dns servers: %v", forcedConf.servers)
	}
}
GOEOF

export GOROOT="$CUSTOM_GOROOT"
export PATH="$GOROOT/bin:$PATH"
export GOTOOLCHAIN=local

echo "Verifying patched net package..."
(cd "$CUSTOM_GOROOT/src/net" && CGO_ENABLED=0 go test -v -run TestHearthAndroidDNSFallback .)
rm -f "$CUSTOM_GOROOT/src/net/hearth_dns_test.go"

# Add DefaultResolver local DoH-backed proxy + public failover Dial hook inside cloudflared cmd package
cat <<'GOEOF' > "$SRC_DIR/cmd/cloudflared/android_dns_init.go"
package main

import (
	"context"
	"net"
	"os"
	"strings"
	"sync/atomic"
	"time"
)

func init() {
	servers := hearthParseDNSServers()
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
		if hearthIsLoopbackDNS(address) && len(servers) > 0 {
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

func hearthParseDNSServers() []string {
	raw := strings.TrimSpace(os.Getenv("HEARTH_DNS_SERVERS"))
	if raw == "" {
		return []string{"1.1.1.1:53", "223.5.5.5:53", "119.29.29.29:53", "8.8.8.8:53"}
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
		return []string{"1.1.1.1:53", "223.5.5.5:53", "119.29.29.29:53", "8.8.8.8:53"}
	}
	return out
}

func hearthIsLoopbackDNS(addr string) bool {
	return strings.HasPrefix(addr, "127.0.0.1:") ||
		strings.HasPrefix(addr, "[::1]:") ||
		strings.HasPrefix(addr, "::1:")
}
GOEOF

BUILD_TIME="$(date -u +%Y-%m-%d-%H:%M:%S)"
echo "Cross-compiling static linux/arm64 cloudflared (${CLOUDFLARED_VERSION}) with Android DNS patch..."
(
  cd "$SRC_DIR"
  CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build \
    -a \
    -trimpath \
    -ldflags="-s -w -X \"main.Version=${CLOUDFLARED_VERSION}-hearth-android\" -X \"main.BuildTime=${BUILD_TIME}\"" \
    -o "$OUTPUT_ABS" \
    ./cmd/cloudflared
)

chmod +x "$OUTPUT_ABS"
if ! head -c 4 "$OUTPUT_ABS" | grep -q $'\x7fELF'; then
  echo "Error: Built libcloudflared.so is not a valid ELF binary" >&2
  exit 1
fi
ls -lh "$OUTPUT_ABS"
if command -v file >/dev/null 2>&1; then
  file "$OUTPUT_ABS"
fi
