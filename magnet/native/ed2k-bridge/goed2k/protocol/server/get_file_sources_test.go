package server

import (
	"bytes"
	"testing"

	"github.com/monkeyWie/goed2k/protocol"
)

func TestGetFileSourcesLargeFileUsesExtendedSize(t *testing.T) {
	size := int64(7_382_047_387)
	packet := GetFileSources{
		Hash:    protocol.MustHashFromString("EA8B9871C5F402B028DE6F6D3B7B5648"),
		LowPart: int32(size),
		HiPart:  int32(uint64(size) >> 32),
	}
	var encoded bytes.Buffer
	if err := packet.Put(&encoded); err != nil {
		t.Fatal(err)
	}
	if got, want := encoded.Len(), packet.BytesCount(); got != want {
		t.Fatalf("encoded length = %d, BytesCount = %d", got, want)
	}
	if got, want := encoded.Len(), 28; got != want {
		t.Fatalf("large-file request length = %d, want %d", got, want)
	}

	decoded := GetFileSources{}
	if err := decoded.Get(bytes.NewReader(encoded.Bytes())); err != nil {
		t.Fatal(err)
	}
	if !decoded.Hash.Equal(packet.Hash) || decoded.LowPart != packet.LowPart || decoded.HiPart != packet.HiPart {
		t.Fatalf("decoded request = %+v, want %+v", decoded, packet)
	}
}
