package obfuscation

import (
	"crypto/md5"
	"crypto/rand"
	"crypto/rc4"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"sync"
	"time"
)

const (
	sharedSecretSize = 96
	maxPaddingSize   = 15
	streamDropBytes  = 1024
	magicSync        = 0x835E6FC4
	magicRequester   = 34
	magicServer      = 203
	encryptionObfs   = 0
)

var dhPrime = mustBig("f2bf52c55f587add5371a936e886eb3c6217a33ec34cb40dc73a41a643affce721fc286366535bdbce259f2286da4a91b207cbaa5255d4f61cceaed45ad5e0747df7781828105f340f762387f88b289142fb42688f05150f548b5f436af70df3")

// ClientHandshake performs eMule's TCP obfuscation negotiation over conn.
// It returns a stream that encrypts all subsequent protocol bytes.
func ClientHandshake(conn net.Conn, timeout time.Duration) (net.Conn, error) {
	if conn == nil {
		return nil, errors.New("nil eD2K connection")
	}
	if timeout <= 0 {
		timeout = 8 * time.Second
	}
	if err := conn.SetDeadline(time.Now().Add(timeout)); err != nil {
		return nil, err
	}
	complete := false
	defer func() {
		if !complete {
			_ = conn.Close()
		}
	}()

	private, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 128))
	if err != nil {
		return nil, fmt.Errorf("create eD2K obfuscation key: %w", err)
	}
	if private.Sign() == 0 {
		private.SetInt64(1)
	}
	public := new(big.Int).Exp(big.NewInt(2), private, dhPrime)
	publicBytes := make([]byte, sharedSecretSize)
	public.FillBytes(publicBytes)

	marker, err := randomByte()
	if err != nil {
		return nil, err
	}
	for marker == 0xE3 || marker == 0xC5 || marker == 0xD4 || marker == 0xE4 {
		marker, err = randomByte()
		if err != nil {
			return nil, err
		}
	}
	paddingLength, err := randomPaddingLength()
	if err != nil {
		return nil, err
	}
	request := make([]byte, 1+sharedSecretSize+1+paddingLength)
	request[0] = marker
	copy(request[1:], publicBytes)
	request[1+sharedSecretSize] = byte(paddingLength)
	if _, err := rand.Read(request[2+sharedSecretSize:]); err != nil {
		return nil, fmt.Errorf("create eD2K obfuscation padding: %w", err)
	}
	if err := writeFull(conn, request); err != nil {
		return nil, fmt.Errorf("send eD2K obfuscation request: %w", err)
	}

	serverPublicBytes := make([]byte, sharedSecretSize)
	if _, err := io.ReadFull(conn, serverPublicBytes); err != nil {
		return nil, fmt.Errorf("read eD2K obfuscation public key: %w", err)
	}
	serverPublic := new(big.Int).SetBytes(serverPublicBytes)
	if serverPublic.Sign() <= 0 || serverPublic.Cmp(dhPrime) >= 0 {
		return nil, errors.New("invalid eD2K obfuscation public key")
	}
	shared := new(big.Int).Exp(serverPublic, private, dhPrime)
	keyData := make([]byte, sharedSecretSize+1)
	shared.FillBytes(keyData[:sharedSecretSize])
	keyData[sharedSecretSize] = magicRequester
	sendKey := md5.Sum(keyData)
	keyData[sharedSecretSize] = magicServer
	receiveKey := md5.Sum(keyData)
	sendCipher, _ := rc4.NewCipher(sendKey[:])
	receiveCipher, _ := rc4.NewCipher(receiveKey[:])
	discardCipherBytes(receiveCipher)
	discardCipherBytes(sendCipher)

	var encryptedMagic [4]byte
	if _, err := io.ReadFull(conn, encryptedMagic[:]); err != nil {
		return nil, fmt.Errorf("read eD2K obfuscation confirmation: %w", err)
	}
	var decodedMagic [4]byte
	receiveCipher.XORKeyStream(decodedMagic[:], encryptedMagic[:])
	if binary.LittleEndian.Uint32(decodedMagic[:]) != magicSync {
		return nil, errors.New("eD2K server rejected obfuscation handshake")
	}

	var encryptedMethods [3]byte
	if _, err := io.ReadFull(conn, encryptedMethods[:]); err != nil {
		return nil, fmt.Errorf("read eD2K obfuscation methods: %w", err)
	}
	var methods [3]byte
	receiveCipher.XORKeyStream(methods[:], encryptedMethods[:])
	if methods[0] != encryptionObfs {
		return nil, errors.New("eD2K server does not support stream obfuscation")
	}
	if methods[2] > 0 {
		padding := make([]byte, int(methods[2]))
		if _, err := io.ReadFull(conn, padding); err != nil {
			return nil, fmt.Errorf("read eD2K obfuscation padding: %w", err)
		}
		receiveCipher.XORKeyStream(padding, padding)
	}

	responsePaddingLength, err := randomPaddingLength()
	if err != nil {
		return nil, err
	}
	response := make([]byte, 6+responsePaddingLength)
	binary.LittleEndian.PutUint32(response, magicSync)
	response[4] = encryptionObfs
	response[5] = byte(responsePaddingLength)
	if _, err := rand.Read(response[6:]); err != nil {
		return nil, fmt.Errorf("create eD2K response padding: %w", err)
	}
	sendCipher.XORKeyStream(response, response)
	if err := writeFull(conn, response); err != nil {
		return nil, fmt.Errorf("send eD2K obfuscation confirmation: %w", err)
	}
	if err := conn.SetDeadline(time.Time{}); err != nil {
		return nil, err
	}
	complete = true
	return &encryptedConn{Conn: conn, sendCipher: sendCipher, receiveCipher: receiveCipher}, nil
}

type encryptedConn struct {
	net.Conn
	sendMu        sync.Mutex
	receiveMu     sync.Mutex
	sendCipher    *rc4.Cipher
	receiveCipher *rc4.Cipher
}

func (c *encryptedConn) Write(src []byte) (int, error) {
	c.sendMu.Lock()
	defer c.sendMu.Unlock()
	encrypted := make([]byte, len(src))
	c.sendCipher.XORKeyStream(encrypted, src)
	written, err := writeFullCount(c.Conn, encrypted)
	return written, err
}

func (c *encryptedConn) Read(dst []byte) (int, error) {
	c.receiveMu.Lock()
	defer c.receiveMu.Unlock()
	n, err := c.Conn.Read(dst)
	if n > 0 {
		c.receiveCipher.XORKeyStream(dst[:n], dst[:n])
	}
	return n, err
}

func deriveCiphers(shared []byte) (*rc4.Cipher, *rc4.Cipher) {
	requester := append(append([]byte(nil), shared...), magicRequester)
	server := append(append([]byte(nil), shared...), magicServer)
	sendKey := md5.Sum(requester)
	receiveKey := md5.Sum(server)
	send, _ := rc4.NewCipher(sendKey[:])
	receive, _ := rc4.NewCipher(receiveKey[:])
	return send, receive
}

func randomByte() (byte, error) {
	var value [1]byte
	if _, err := rand.Read(value[:]); err != nil {
		return 0, fmt.Errorf("create eD2K obfuscation marker: %w", err)
	}
	return value[0], nil
}

func randomPaddingLength() (int, error) {
	value, err := rand.Int(rand.Reader, big.NewInt(maxPaddingSize+1))
	if err != nil {
		return 0, fmt.Errorf("create eD2K obfuscation padding length: %w", err)
	}
	return int(value.Int64()), nil
}

func writeFull(w io.Writer, data []byte) error {
	_, err := writeFullCount(w, data)
	return err
}

func writeFullCount(w io.Writer, data []byte) (int, error) {
	total := 0
	for len(data) > 0 {
		written, err := w.Write(data)
		if err != nil {
			return total, err
		}
		if written == 0 {
			return total, io.ErrShortWrite
		}
		total += written
		data = data[written:]
	}
	return total, nil
}

func discardCipherBytes(cipher *rc4.Cipher) {
	zeros := make([]byte, streamDropBytes)
	discarded := make([]byte, streamDropBytes)
	cipher.XORKeyStream(discarded, zeros)
}

func mustBig(value string) *big.Int {
	parsed, ok := new(big.Int).SetString(value, 16)
	if !ok {
		panic("invalid eD2K Diffie-Hellman prime")
	}
	return parsed
}
