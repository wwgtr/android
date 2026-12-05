#!/usr/bin/env bash
# entiny: builds the in-app warp tunnel (warp/) into an aar for the app module; a failure only drops the feature, the apk still builds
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

GO_VERSION=1.24.7
if ! command -v go >/dev/null 2>&1 || ! go version | grep -q "go1.2[3-9]"; then
  curl -sSL "https://go.dev/dl/go${GO_VERSION}.linux-amd64.tar.gz" -o /tmp/go.tgz || exit 0
  rm -rf "$HOME/sdk-go" && mkdir -p "$HOME/sdk-go" && tar -C "$HOME/sdk-go" -xzf /tmp/go.tgz || exit 0
  export PATH="$HOME/sdk-go/go/bin:$PATH"
fi
export PATH="$(go env GOPATH)/bin:$PATH"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.2.12479018}"

cd "$ROOT/warp" || exit 0
go install golang.org/x/mobile/cmd/gomobile@latest || exit 0
go install golang.org/x/mobile/cmd/gobind@latest || exit 0
go get golang.org/x/mobile/bind@latest golang.org/x/crypto@latest golang.zx2c4.com/wireguard@latest || exit 0
gomobile init || exit 0

OUT="$ROOT/$WORKTREE/TMessagesProj_App/libs"
mkdir -p "$OUT"
built=0
# entiny: tidy drops x/mobile because no source imports it, so it is recorded as a tool after every tidy
keep_mobile() { go get -tool golang.org/x/mobile/cmd/gobind@latest; }
# entiny: gvisor's master commits carry test files with another package name and do not build; its go branch is the buildable one
pin_gvisor() { go get gvisor.dev/gvisor@go; }
# entiny: amneziawg needs the older gvisor it pins; that master commit only fails on stray test files, so they are removed from the module cache
strip_gvisor_tests() {
  local dir
  dir="$(go list -m -f '{{.Dir}}' gvisor.dev/gvisor 2>/dev/null)" || return 0
  [ -n "$dir" ] || return 0
  chmod -R u+w "$dir" && find "$dir" -name '*_test.go' -delete
}
cp go.mod /tmp/warp-go.mod.base
if go get github.com/amnezia-vpn/amneziawg-go@latest && go mod tidy && keep_mobile && go mod download && strip_gvisor_tests; then
  if gomobile bind -tags awg -target="$TARGET" -androidapi 21 -ldflags "-s -w" -o "$OUT/inuwarp.aar" .; then
    built=1
    echo "warp: built with amneziawg"
  fi
fi
if [ "$built" = 0 ]; then
  rm -f device_awg.go
  cp /tmp/warp-go.mod.base go.mod
  rm -f go.sum
  go get golang.org/x/mobile/bind@latest golang.org/x/crypto@latest golang.zx2c4.com/wireguard@latest || exit 0
  pin_gvisor && go mod tidy && keep_mobile || exit 0
  if gomobile bind -target="$TARGET" -androidapi 21 -ldflags "-s -w" -o "$OUT/inuwarp.aar" .; then
    built=1
    echo "warp: built with plain wireguard"
  fi
fi
[ "$built" = 1 ] && ls -la "$OUT" || echo "::warning::warp library was not built, the in-app warp option will report itself unavailable"
exit 0
