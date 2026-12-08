#!/usr/bin/env bash
# entiny: builds the in-app warp tunnel (warp/) into an aar for the app module; a failure only drops the feature, the apk still builds (WARP_STRICT=1 fails instead)
set -u
ABI="${1:-arm64-v8a}"
WORKTREE="${2:-worktree-pluginless}"
ROOT="$(pwd)"
case "$ABI" in
  arm64-v8a) TARGET=android/arm64 ;;
  armeabi-v7a) TARGET=android/arm ;;
  x86_64) TARGET=android/amd64 ;;
  *) TARGET=android/arm64,android/arm ;;
esac

# entiny: every module is pinned; floating @latest broke the tunnel twice when gvisor master moved
GO_MIN=1.26.3
TOOLCHAIN=go1.26.11
MOBILE=v0.0.0-20261202152028-1141fba19917
WIREGUARD=v0.0.0-20260522210424-ecfc5a8d5446
GVISOR=v0.0.0-20260616165937-8e4bc62602eb
QUIC=v0.60.0
CRYPTO=v0.53.0
AMNEZIA=v0.2.19

fail() {
  echo "::warning::warp library was not built, the in-app warp option will report itself unavailable"
  [ "${WARP_STRICT:-0}" = 1 ] && exit 1
  exit 0
}

if ! command -v go >/dev/null 2>&1; then
  curl -sSL "https://go.dev/dl/${TOOLCHAIN}.linux-amd64.tar.gz" -o /tmp/go.tgz || fail
  rm -rf "$HOME/sdk-go" && mkdir -p "$HOME/sdk-go" && tar -C "$HOME/sdk-go" -xzf /tmp/go.tgz || fail
  export PATH="$HOME/sdk-go/go/bin:$PATH"
fi
export GOTOOLCHAIN="${TOOLCHAIN}+auto"
export PATH="$(go env GOPATH)/bin:$PATH"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.2.12479018}"
go version

cd "$ROOT/warp" || fail
go install "golang.org/x/mobile/cmd/gomobile@${MOBILE}" || fail
go install "golang.org/x/mobile/cmd/gobind@${MOBILE}" || fail

OUT="$ROOT/$WORKTREE/TMessagesProj_App/libs"
mkdir -p "$OUT"

# entiny: some gvisor commits ship test files under another package name; deleting them from the cache keeps the build going
strip_gvisor_tests() {
  local cache
  cache="$(go env GOMODCACHE)/gvisor.dev"
  [ -d "$cache" ] || return 0
  chmod -R u+w "$cache" && find "$cache" -name '*_test.go' -delete
}

# entiny: tidy drops x/mobile because no source imports it, so bind is recorded as a tool after every tidy
prepare() {
  rm -f go.sum
  printf 'module inuwarp\n\ngo %s\n' "$GO_MIN" > go.mod
  go mod edit \
    -require="golang.org/x/mobile@${MOBILE}" \
    -require="golang.zx2c4.com/wireguard@${WIREGUARD}" \
    -require="gvisor.dev/gvisor@${GVISOR}" \
    -require="github.com/quic-go/quic-go@${QUIC}" \
    -require="golang.org/x/crypto@${CRYPTO}" || return 1
  if [ "$1" = awg ]; then
    go mod edit -require="github.com/amnezia-vpn/amneziawg-go@${AMNEZIA}" || return 1
  fi
  go mod download all || true
  strip_gvisor_tests
  GOFLAGS="-tags=$1" go mod tidy -e || return 1
  go get -tool "golang.org/x/mobile/cmd/gobind@${MOBILE}" || return 1
  go mod download || return 1
  strip_gvisor_tests
  go list -m golang.zx2c4.com/wireguard gvisor.dev/gvisor github.com/quic-go/quic-go github.com/amnezia-vpn/amneziawg-go 2>/dev/null
}

gomobile init || fail
built=0
if prepare awg && GOFLAGS=-tags=awg go vet . && gomobile bind -tags awg -target="$TARGET" -androidapi 21 -ldflags "-s -w" -o "$OUT/inuwarp.aar" .; then
  built=1
  echo "warp: built with amneziawg"
fi
if [ "$built" = 0 ]; then
  echo "::warning::amneziawg build failed, trying plain wireguard (no obfuscation)"
  if prepare plain && go vet . && gomobile bind -target="$TARGET" -androidapi 21 -ldflags "-s -w" -o "$OUT/inuwarp.aar" .; then
    built=1
    echo "warp: built with plain wireguard"
  fi
fi
[ "$built" = 1 ] || fail
ls -la "$OUT"
exit 0
