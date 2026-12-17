package goed2k

import (
	"testing"
	"time"
)

func TestKadRPCUsesTransactionTimeout(t *testing.T) {
	manager := newKadRPCManager()
	started := time.Now()
	manager.Invoke(&kadRPCTransaction{endpointKey: "127.0.0.1:1", timeout: 3 * time.Second})

	short, expired := manager.Tick(started.Add(2 * time.Second))
	if len(short) != 1 || len(expired) != 0 {
		t.Fatalf("expected short timeout only; got short=%d expired=%d", len(short), len(expired))
	}
	short, expired = manager.Tick(started.Add(3 * time.Second))
	if len(short) != 0 || len(expired) != 1 {
		t.Fatalf("expected custom timeout expiry; got short=%d expired=%d", len(short), len(expired))
	}
}

func TestKadRPCDefaultsTransactionTimeout(t *testing.T) {
	manager := newKadRPCManager()
	started := time.Now()
	manager.Invoke(&kadRPCTransaction{endpointKey: "127.0.0.1:1"})

	_, expired := manager.Tick(started.Add(manager.timeout - time.Nanosecond))
	if len(expired) != 0 {
		t.Fatal("default timeout expired too early")
	}
	_, expired = manager.Tick(started.Add(manager.timeout))
	if len(expired) != 1 {
		t.Fatal("expected default timeout expiry")
	}
}
