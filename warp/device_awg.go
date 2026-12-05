//go:build awg

package inuwarp

import (
	"net/netip"

	"github.com/amnezia-vpn/amneziawg-go/conn"
	"github.com/amnezia-vpn/amneziawg-go/device"
	"github.com/amnezia-vpn/amneziawg-go/tun/netstack"
)

const obfuscationSupported = true

func startDevice(addrs []netip.Addr, mtu int, uapi string) (dialFunc, func(), func() (string, error), error) {
	tunDev, tnet, err := netstack.CreateNetTUN(addrs, []netip.Addr{netip.MustParseAddr("1.1.1.1"), netip.MustParseAddr("1.0.0.1")}, mtu)
	if err != nil {
		return nil, nil, nil, err
	}
	dev := device.NewDevice(tunDev, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "warp: "))
	if err := dev.IpcSet(uapi); err != nil {
		dev.Close()
		return nil, nil, nil, err
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return nil, nil, nil, err
	}
	return tnet.DialContext, dev.Close, dev.IpcGet, nil
}
