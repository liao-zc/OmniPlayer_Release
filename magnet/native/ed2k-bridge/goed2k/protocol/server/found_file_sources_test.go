package server

import (
	"bytes"
	"testing"

	"github.com/monkeyWie/goed2k/protocol"
)

func TestFoundFileSourcesObfuscatedParsesCryptOptionsAndUserHash(t *testing.T) {
	fileHash := protocol.MustHashFromString("0102030405060708090A0B0C0D0E0F10")
	userHash := protocol.MustHashFromString("1112131415161718191A1B1C1D1E1F20")
	endpoint := protocol.NewEndpoint(0x01020304, 4662)
	packet := FoundFileSources{
		Hash:            fileHash,
		Sources:         []protocol.Endpoint{endpoint},
		SourceDetails:   []FoundFileSource{{Endpoint: endpoint, CryptOptions: 0x83, UserHash: userHash, HasUserHash: true}},
		WithObfuscation: true,
	}
	var encoded bytes.Buffer
	if err := packet.Put(&encoded); err != nil {
		t.Fatal(err)
	}
	if got, want := encoded.Len(), packet.BytesCount(); got != want {
		t.Fatalf("encoded length = %d, BytesCount = %d", got, want)
	}

	decoded := FoundFileSources{WithObfuscation: true}
	if err := decoded.Get(bytes.NewReader(encoded.Bytes())); err != nil {
		t.Fatal(err)
	}
	if !decoded.Hash.Equal(fileHash) || len(decoded.SourceDetails) != 1 {
		t.Fatalf("decoded file hash/details = %v/%d", decoded.Hash, len(decoded.SourceDetails))
	}
	detail := decoded.SourceDetails[0]
	if !detail.Endpoint.Equal(endpoint) || detail.CryptOptions != 0x83 || !detail.HasUserHash || !detail.UserHash.Equal(userHash) {
		t.Fatalf("decoded source detail = %+v", detail)
	}
}

func TestFoundFileSourcesObfuscatedWithoutUserHash(t *testing.T) {
	packet := FoundFileSources{
		Sources:         []protocol.Endpoint{protocol.NewEndpoint(0x01020304, 4662)},
		SourceDetails:   []FoundFileSource{{CryptOptions: 0x03}},
		WithObfuscation: true,
	}
	var encoded bytes.Buffer
	if err := packet.Put(&encoded); err != nil {
		t.Fatal(err)
	}
	decoded := FoundFileSources{WithObfuscation: true}
	if err := decoded.Get(bytes.NewReader(encoded.Bytes())); err != nil {
		t.Fatal(err)
	}
	if decoded.SourceDetails[0].HasUserHash {
		t.Fatal("source without UserHash flag was decoded with a UserHash")
	}
}
