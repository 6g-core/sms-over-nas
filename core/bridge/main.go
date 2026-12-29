package main

import (
	"log"
	"net"
	"os"
	"regexp"
	"strconv"
)

func main() {
	if len(os.Args) != 2 || (os.Args[1] != "inspect" && os.Args[1] != "serve") {
		log.Fatal("usage: bridge inspect|serve")
	}
	valid := regexp.MustCompile("^imsi-00102[0-9]{10}$")
	if !valid.MatchString(ue) {
		log.Fatal("set SMS_UE_SUPI to the lab UE SUPI")
	}
	addresses := []string{"SMS_BRIDGE_ADDR", "NAS_SRF"}
	if os.Args[1] == "serve" {
		if !valid.MatchString(dongle) || dongle == ue {
			log.Fatal("set SMS_PEER_SUPI to a different lab SUPI")
		}
		addresses = append(addresses, "NAS_IDM", "NAS_ACF", "NAS_CSF")
	} else {
		addresses = append(addresses, "NAS_CODEC")
	}
	for _, name := range addresses {
		host, port, err := net.SplitHostPort(os.Getenv(name))
		ip := net.ParseIP(host)
		n, convErr := strconv.Atoi(port)
		if err != nil || ip == nil || ip.IsUnspecified() || convErr != nil || n < 1 || n > 65535 {
			log.Fatalf("set %s to a reachable IP:port", name)
		}
	}
	if os.Args[1] == "serve" {
		if err := serve(); err != nil {
			log.Fatal(err)
		}
		return
	}
	inspect()
}
