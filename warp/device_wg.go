//go:build !awg

package inuwarp

import (
	"net/netip"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

const obfuscationSupported = false

func startDevice(addrs []netip.Addr, mtu int, uapi string) (dialFunc, func(), func() (string, error), func(), error) {
	tunDev, tnet, err := netstack.CreateNetTUN(addrs, []netip.Addr{netip.MustParseAddr("1.1.1.1"), netip.MustParseAddr("1.0.0.1")}, mtu)
	if err != nil {
		return nil, nil, nil, nil, err
	}
	dev := device.NewDevice(tunDev, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "warp: "))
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
