//go:build android

package tsnetbridge

/*
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>
#include <string.h>
#include <stdlib.h>

static struct ifaddrs *next_ifa(struct ifaddrs *p) { return p ? p->ifa_next : NULL; }
static const char *ifa_name_of(struct ifaddrs *p) { return p ? p->ifa_name : NULL; }
static unsigned ifa_flags_of(struct ifaddrs *p) { return p ? p->ifa_flags : 0; }
static int ifa_family_of(struct ifaddrs *p) {
	return (p && p->ifa_addr) ? p->ifa_addr->sa_family : 0;
}
static int copy_sockaddr_ip(struct sockaddr *sa, unsigned char *out) {
	if (!sa) return 0;
	if (sa->sa_family == AF_INET) {
		memcpy(out, &((struct sockaddr_in *)sa)->sin_addr, 4);
		return 4;
	}
	if (sa->sa_family == AF_INET6) {
		memcpy(out, &((struct sockaddr_in6 *)sa)->sin6_addr, 16);
		return 16;
	}
	return 0;
}
static int ifa_addr_bytes(struct ifaddrs *p, unsigned char *out) {
	return p ? copy_sockaddr_ip(p->ifa_addr, out) : 0;
}
static int ifa_mask_bytes(struct ifaddrs *p, unsigned char *out) {
	return p ? copy_sockaddr_ip(p->ifa_netmask, out) : 0;
}
static unsigned if_index_of(const char *name) { return if_nametoindex(name); }
*/
import "C"

import (
	"fmt"
	"net"
	"sort"
	"unsafe"

	"tailscale.com/net/netmon"
)

// Android 10+ denies untrusted apps NETLINK_ROUTE bind (b/155595000), so
// Go's net.Interfaces() fails inside tsnet's netmon and Server.Start dies
// before joining the tailnet. bionic getifaddrs() uses the ioctl path,
// which untrusted apps may use (same source Java NetworkInterface uses),
// so register it as netmon's interface getter before any tsnet start.
// See https://github.com/tailscale/tailscale/issues/17311
func init() {
	netmon.RegisterInterfaceGetter(androidInterfaces)
}

func androidInterfaces() ([]netmon.Interface, error) {
	ifaces, err := getifaddrsInterfaces()
	if err == nil && len(ifaces) > 0 {
		return ifaces, nil
	}
	// Last resort: synthetic loopback + default-route interface discovered
	// by UDP dial route selection (sends no packets).
	if synth := syntheticInterfaces(); len(synth) > 0 {
		return synth, nil
	}
	if err != nil {
		return nil, err
	}
	return nil, fmt.Errorf("getifaddrs returned no interfaces")
}

func getifaddrsInterfaces() ([]netmon.Interface, error) {
	var head *C.struct_ifaddrs
	if rc := C.getifaddrs(&head); rc != 0 {
		return nil, fmt.Errorf("getifaddrs failed: %d", int(rc))
	}
	defer C.freeifaddrs(head)

	byName := map[string]*netmon.Interface{}
	var order []string
	for p := head; p != nil; p = C.next_ifa(p) {
		name := C.GoString(C.ifa_name_of(p))
		if name == "" {
			continue
		}
		iface, ok := byName[name]
		if !ok {
			cname := C.CString(name)
			idx := int(C.if_index_of(cname))
			C.free(unsafe.Pointer(cname))
			ni := &net.Interface{
				Index: idx,
				MTU:   1500,
				Name:  name,
				Flags: mapFlags(uint(C.ifa_flags_of(p))),
			}
			if ni.Flags&net.FlagLoopback != 0 {
				ni.MTU = 65536
			}
			iface = &netmon.Interface{Interface: ni}
			byName[name] = iface
			order = append(order, name)
		}
		family := int(C.ifa_family_of(p))
		if family != C.AF_INET && family != C.AF_INET6 {
			continue
		}
		var ipBuf [16]byte
		var maskBuf [16]byte
		n := int(C.ifa_addr_bytes(p, (*C.uchar)(unsafe.Pointer(&ipBuf[0]))))
		if n == 0 {
			continue
		}
		ip := make(net.IP, n)
		copy(ip, ipBuf[:n])
		m := int(C.ifa_mask_bytes(p, (*C.uchar)(unsafe.Pointer(&maskBuf[0]))))
		var mask net.IPMask
		if m == n {
			mask = make(net.IPMask, m)
			copy(mask, maskBuf[:m])
		} else if n == 4 {
			mask = net.CIDRMask(24, 32)
		} else {
			mask = net.CIDRMask(64, 128)
		}
		iface.AltAddrs = append(iface.AltAddrs, &net.IPNet{IP: ip, Mask: mask})
	}
	sort.Strings(order)
	out := make([]netmon.Interface, 0, len(order))
	for _, name := range order {
		out = append(out, *byName[name])
	}
	return out, nil
}

func mapFlags(f uint) net.Flags {
	var out net.Flags
	if f&C.IFF_UP != 0 {
		out |= net.FlagUp
	}
	if f&C.IFF_BROADCAST != 0 {
		out |= net.FlagBroadcast
	}
	if f&C.IFF_LOOPBACK != 0 {
		out |= net.FlagLoopback
	}
	if f&C.IFF_POINTOPOINT != 0 {
		out |= net.FlagPointToPoint
	}
	if f&C.IFF_MULTICAST != 0 {
		out |= net.FlagMulticast
	}
	return out
}

func syntheticInterfaces() []netmon.Interface {
	out := []netmon.Interface{{
		Interface: &net.Interface{Index: 1, MTU: 65536, Name: "lo", Flags: net.FlagUp | net.FlagLoopback},
		AltAddrs:  []net.Addr{&net.IPNet{IP: net.IPv4(127, 0, 0, 1), Mask: net.CIDRMask(8, 32)}},
	}}
	conn, err := net.Dial("udp", "8.8.8.8:80")
	if err != nil {
		return out
	}
	defer conn.Close()
	udp, ok := conn.LocalAddr().(*net.UDPAddr)
	if !ok || udp.IP == nil {
		return out
	}
	ip := udp.IP
	mask := net.CIDRMask(64, 128)
	if ip4 := ip.To4(); ip4 != nil {
		ip = ip4
		mask = net.CIDRMask(24, 32)
	}
	out = append(out, netmon.Interface{
		Interface: &net.Interface{Index: 2, MTU: 1500, Name: "wlan0", Flags: net.FlagUp | net.FlagBroadcast | net.FlagMulticast},
		AltAddrs:  []net.Addr{&net.IPNet{IP: ip, Mask: mask}},
	})
	return out
}
