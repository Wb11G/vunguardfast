package main

import (
	"errors"
	"fmt"
	"net"
	"os"
	"strconv"
	"strings"
	"time"
)

type config struct {
	listen, secret, issuer, audience string
	admin, password                  string
	sessionTTL                       time.Duration
	onlineSeconds, actionSeconds     int
}

func env(name, fallback string) string {
	if value := os.Getenv(name); value != "" {
		return value
	}
	return fallback
}

func boundedInt(name string, fallback, min, max int) (int, error) {
	value, err := strconv.Atoi(env(name, strconv.Itoa(fallback)))
	if err != nil || value < min || value > max {
		return 0, fmt.Errorf("%s harus %d–%d", name, min, max)
	}
	return value, nil
}

func loadConfig() (config, error) {
	c := config{
		secret: os.Getenv("JWT_SECRET"), issuer: env("JWT_ISSUER", "vendguard-api"),
		audience: env("JWT_AUDIENCE", "vendguard-admin"), admin: strings.TrimSpace(os.Getenv("BOOTSTRAP_ADMIN_USERNAME")),
		password: os.Getenv("BOOTSTRAP_ADMIN_PASSWORD"),
	}
	if len(c.secret) < 32 || strings.HasPrefix(c.secret, "ganti-") {
		return c, errors.New("isi JWT_SECRET dengan minimal 32 byte acak")
	}
	port, err := boundedInt("PORT", 8080, 1, 65535)
	if err != nil {
		return c, err
	}
	c.listen = net.JoinHostPort(env("LISTEN_HOST", "0.0.0.0"), strconv.Itoa(port))
	minutes, err := boundedInt("JWT_TTL_MINUTES", 480, 1, 1440)
	if err != nil {
		return c, err
	}
	c.sessionTTL = time.Duration(minutes) * time.Minute
	c.onlineSeconds, err = boundedInt("DEVICE_ONLINE_WINDOW_SECONDS", 90, 35, 3600)
	if err != nil {
		return c, err
	}
	c.actionSeconds, err = boundedInt("ACTION_TTL_SECONDS", 120, 35, 3600)
	return c, err
}
