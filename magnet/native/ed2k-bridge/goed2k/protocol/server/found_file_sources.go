package server

import (
	"bytes"

	"github.com/monkeyWie/goed2k/protocol"
)

type FoundFileSources struct {
	Hash            protocol.Hash
	Sources         []protocol.Endpoint
	SourceDetails   []FoundFileSource
	WithObfuscation bool
}

type FoundFileSource struct {
	Endpoint     protocol.Endpoint
	CryptOptions byte
	UserHash     protocol.Hash
	HasUserHash  bool
}

func (f *FoundFileSources) Get(src *bytes.Reader) error {
	hash, err := protocol.ReadHash(src)
	if err != nil {
		return err
	}
	f.Hash = hash
	countByte, err := src.ReadByte()
	if err != nil {
		return err
	}
	count := int(countByte)
	f.Sources = make([]protocol.Endpoint, count)
	f.SourceDetails = make([]FoundFileSource, count)
	for i := 0; i < count; i++ {
		ep, err := protocol.ReadEndpoint(src)
		if err != nil {
			return err
		}
		f.Sources[i] = ep
		detail := FoundFileSource{Endpoint: ep}
		if f.WithObfuscation {
			detail.CryptOptions, err = src.ReadByte()
			if err != nil {
				return err
			}
			// eMule's OP_FOUNDSOURCES_OBFU sets bit 7 when a UserHash follows.
			if detail.CryptOptions&0x80 != 0 {
				detail.UserHash, err = protocol.ReadHash(src)
				if err != nil {
					return err
				}
				detail.HasUserHash = true
			}
		}
		f.SourceDetails[i] = detail
	}
	return nil
}

func (f FoundFileSources) Put(dst *bytes.Buffer) error {
	if err := protocol.WriteHash(dst, f.Hash); err != nil {
		return err
	}
	if err := dst.WriteByte(byte(len(f.Sources))); err != nil {
		return err
	}
	for _, ep := range f.Sources {
		if err := protocol.WriteEndpoint(dst, ep); err != nil {
			return err
		}
	}
	if f.WithObfuscation {
		for _, detail := range f.SourceDetails {
			if err := dst.WriteByte(detail.CryptOptions); err != nil {
				return err
			}
			if detail.HasUserHash {
				if err := protocol.WriteHash(dst, detail.UserHash); err != nil {
					return err
				}
			}
		}
	}
	return nil
}

func (f FoundFileSources) BytesCount() int {
	size := 16 + 1 + len(f.Sources)*6
	if f.WithObfuscation {
		for _, detail := range f.SourceDetails {
			size++
			if detail.HasUserHash {
				size += 16
			}
		}
	}
	return size
}
