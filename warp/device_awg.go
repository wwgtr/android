//go:build awg

package inuwarp

import (
	"net/netip"
	"os"

	awgconn "github.com/amnezia-vpn/amneziawg-go/conn"
	awgdevice "github.com/amnezia-vpn/amneziawg-go/device"
	awgtun "github.com/amnezia-vpn/amneziawg-go/tun"
	wgtun "golang.zx2c4.com/wireguard/tun"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

const obfuscationSupported = true

// entiny: amneziawg's own netstack pins a 2023 gvisor that clashes with the one quic and wireguard need, so its device runs on wireguard's netstack through this adapter
type awgTun struct {
	inner  wgtun.Device
	events chan awgtun.Event
}

func newAwgTun(inner wgtun.Device) *awgTun {
	t := &awgTun{inner: inner, events: make(chan awgtun.Event, 4)}
	go func() {
		for e := range inner.Events() {
			t.events <- awgtun.Event(e)
		}
		close(t.events)
	}()
	return t
}

func (t *awgTun) File() *os.File                               { return t.inner.File() }
func (t *awgTun) Read(b [][]byte, s []int, o int) (int, error) { return t.inner.Read(b, s, o) }
func (t *awgTun) Write(b [][]byte, o int) (int, error)         { return t.inner.Write(b, o) }
func (t *awgTun) MTU() (int, error)                            { return t.inner.MTU() }
func (t *awgTun) Name() (string, error)                        { return t.inner.Name() }
func (t *awgTun) Events() <-chan awgtun.Event                  { return t.events }
func (t *awgTun) Close() error                                 { return t.inner.Close() }
func (t *awgTun) BatchSize() int                               { return t.inner.BatchSize() }

func startDevice(addrs []netip.Addr, mtu int, uapi string) (dialFunc, func(), func() (string, error), func(), error) {
	tunDev, tnet, err := netstack.CreateNetTUN(addrs, []netip.Addr{netip.MustParseAddr("1.1.1.1"), netip.MustParseAddr("1.0.0.1")}, mtu)
	if err != nil {
		return nil, nil, nil, nil, err
	}
	dev := awgdevice.NewDevice(newAwgTun(tunDev), awgconn.NewDefaultBind(), awgdevice.NewLogger(awgdevice.LogLevelError, "warp: "))
	if err := dev.IpcSet(uapi); err != nil {
		dev.Close()
		return nil, nil, nil, nil, err
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return nil, nil, nil, nil, err
	}
	return tnet.DialContext, dev.Close, dev.IpcGet, func() { _ = dev.BindUpdate() }, nil
}
