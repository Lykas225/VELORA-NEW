// warpproxy runs a WireGuard (Cloudflare WARP) client entirely in user space and
// offers it as a SOCKS5 proxy on 127.0.0.1, so that only the app that starts it
// uses the tunnel and no Android VPN is needed.
//
// Configuration comes on stdin as key=value lines ending with an empty line.
// The process prints "PORT <n>" when ready and exits when stdin closes. While it
// runs, each "info" line on stdin is answered with one "INFO key=value;..." line.
package main

import (
	"bufio"
	"context"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"os"
	"strconv"
	"strings"
	"time"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

func fail(err error) {
	fmt.Println("ERROR", err)
	os.Exit(1)
}

func hexKey(value string) string {
	raw, err := base64.StdEncoding.DecodeString(value)
	if err != nil || len(raw) != 32 {
		fail(fmt.Errorf("bad key"))
	}
	return hex.EncodeToString(raw)
}

func addresses(value string) (list []netip.Addr) {
	for _, part := range strings.Split(value, ",") {
		part = strings.TrimSpace(strings.SplitN(strings.TrimSpace(part), "/", 2)[0])
		if a, err := netip.ParseAddr(part); err == nil {
			list = append(list, a)
		}
	}
	return
}

func main() {
	in := bufio.NewReader(os.Stdin)
	cfg := map[string]string{}
	for {
		line, err := in.ReadString('\n')
		line = strings.TrimSpace(line)
		if line == "" || err != nil {
			break
		}
		if k, v, ok := strings.Cut(line, "="); ok {
			cfg[k] = v
		}
	}
	mtu, err := strconv.Atoi(cfg["mtu"])
	if err != nil {
		mtu = 1280
	}
	tunDevice, tnet, err := netstack.CreateNetTUN(addresses(cfg["address"]), addresses(cfg["dns"]), mtu)
	if err != nil {
		fail(err)
	}
	dev := device.NewDevice(tunDevice, conn.NewDefaultBind(), device.NewLogger(device.LogLevelSilent, ""))
	uapi := "private_key=" + hexKey(cfg["private_key"]) + "\npublic_key=" + hexKey(cfg["public_key"]) + "\n"
	if cfg["preshared_key"] != "" {
		uapi += "preshared_key=" + hexKey(cfg["preshared_key"]) + "\n"
	}
	uapi += "endpoint=" + cfg["endpoint"] + "\nallowed_ip=0.0.0.0/0\nallowed_ip=::/0\npersistent_keepalive_interval=25\n"
	if err := dev.IpcSet(uapi); err != nil {
		fail(err)
	}
	if err := dev.Up(); err != nil {
		fail(err)
	}
	go func() {
		for {
			line, err := in.ReadString('\n')
			if err != nil {
				os.Exit(0)
			}
			if strings.TrimSpace(line) == "info" {
				go report(dev, tnet)
			}
		}
	}()

	// Only report ready once traffic really passes, so a blocked endpoint is noticed.
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	probe, err := tnet.DialContext(ctx, "tcp", "1.1.1.1:443")
	cancel()
	if err != nil {
		fail(fmt.Errorf("no answer through %s", cfg["endpoint"]))
	}
	probe.Close()

	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		fail(err)
	}
	fmt.Println("PORT", listener.Addr().(*net.TCPAddr).Port)
	for {
		c, err := listener.Accept()
		if err != nil {
			fail(err)
		}
		go serve(c, tnet, cfg["user"], cfg["password"])
	}
}

// report prints the tunnel's counters and what Cloudflare sees at the other end.
func report(dev *device.Device, tnet *netstack.Net) {
	var out []string
	if state, err := dev.IpcGet(); err == nil {
		for _, line := range strings.Split(state, "\n") {
			k, v, _ := strings.Cut(line, "=")
			switch k {
			case "last_handshake_time_sec", "rx_bytes", "tx_bytes", "endpoint":
				out = append(out, k+"="+v)
			}
		}
	}

	ctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
	defer cancel()
	start := time.Now()
	if c, err := tnet.DialContext(ctx, "tcp", "1.1.1.1:443"); err == nil {
		out = append(out, fmt.Sprintf("latency_ms=%d", time.Since(start).Milliseconds()))
		c.Close()
	}
	client := http.Client{Transport: &http.Transport{DialContext: tnet.DialContext, DisableKeepAlives: true}}
	request, _ := http.NewRequestWithContext(ctx, "GET", "http://www.cloudflare.com/cdn-cgi/trace", nil)
	if response, err := client.Do(request); err == nil {
		body, _ := io.ReadAll(io.LimitReader(response.Body, 4096))
		response.Body.Close()
		for _, line := range strings.Split(string(body), "\n") {
			k, v, _ := strings.Cut(line, "=")
			switch k {
			case "ip", "colo", "loc", "warp":
				out = append(out, k+"="+v)
			}
		}
	}
	fmt.Println("INFO " + strings.Join(out, ";"))
}

func read(c net.Conn, n int) ([]byte, error) {
	b := make([]byte, n)
	_, err := io.ReadFull(c, b)
	return b, err
}

func readString(c net.Conn) (string, error) {
	n, err := read(c, 1)
	if err != nil {
		return "", err
	}
	b, err := read(c, int(n[0]))
	return string(b), err
}

// serve handles one SOCKS5 connection: user/password authentication and CONNECT.
func serve(c net.Conn, tnet *netstack.Net, user, password string) {
	defer c.Close()
	c.SetDeadline(time.Now().Add(30 * time.Second))

	head, err := read(c, 2)
	if err != nil || head[0] != 5 {
		return
	}
	if _, err = read(c, int(head[1])); err != nil {
		return
	}
	c.Write([]byte{5, 2})
	if _, err = read(c, 1); err != nil {
		return
	}
	u, err := readString(c)
	if err != nil {
		return
	}
	p, err := readString(c)
	if err != nil || u != user || p != password {
		c.Write([]byte{1, 1})
		return
	}
	c.Write([]byte{1, 0})

	req, err := read(c, 4)
	if err != nil || req[1] != 1 {
		return
	}
	var host string
	switch req[3] {
	case 1, 4:
		size := 4
		if req[3] == 4 {
			size = 16
		}
		b, err := read(c, size)
		if err != nil {
			return
		}
		a, _ := netip.AddrFromSlice(b)
		host = a.String()
	case 3:
		if host, err = readString(c); err != nil {
			return
		}
	default:
		return
	}
	port, err := read(c, 2)
	if err != nil {
		return
	}

	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	remote, err := tnet.DialContext(ctx, "tcp", net.JoinHostPort(host, strconv.Itoa(int(binary.BigEndian.Uint16(port)))))
	cancel()
	if err != nil {
		c.Write([]byte{5, 4, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	defer remote.Close()
	c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0})
	c.SetDeadline(time.Time{})

	done := make(chan struct{}, 2)
	go func() { io.Copy(remote, c); done <- struct{}{} }()
	go func() { io.Copy(c, remote); done <- struct{}{} }()
	<-done
}
