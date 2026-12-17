package obfuscation

import (
	"bytes"
	"crypto/rand"
	"encoding/binary"
	"io"
	"math/big"
	"net"
	"testing"
	"time"
)

func TestClientHandshakeNegotiatesEncryptedStream(t *testing.T) {
	clientSocket, serverSocket := net.Pipe()
	defer clientSocket.Close()
	defer serverSocket.Close()
	_ = serverSocket.SetDeadline(time.Now().Add(3 * time.Second))

	serverErr := make(chan error, 1)
	go func() {
		serverErr <- emulateObfuscatedServer(serverSocket)
	}()

	clientStream, err := ClientHandshake(clientSocket, 3*time.Second)
	if err != nil {
		t.Fatalf("complete obfuscation handshake: %v", err)
	}
	if _, err := io.WriteString(clientStream, "client stream"); err != nil {
		t.Fatalf("write encrypted client payload: %v", err)
	}
	response := make([]byte, len("server stream"))
	if _, err := io.ReadFull(clientStream, response); err != nil {
		t.Fatalf("read encrypted server payload: %v", err)
	}
	if string(response) != "server stream" {
		t.Fatalf("unexpected decrypted server payload: %q", response)
	}
	if err := <-serverErr; err != nil {
		t.Fatalf("emulate server stream: %v", err)
	}
}

func emulateObfuscatedServer(conn net.Conn) error {
	requestHeader := make([]byte, 1+sharedSecretSize+1)
	if _, err := io.ReadFull(conn, requestHeader); err != nil {
		return err
	}
	padding := make([]byte, int(requestHeader[len(requestHeader)-1]))
	if _, err := io.ReadFull(conn, padding); err != nil {
		return err
	}
	clientPublic := new(big.Int).SetBytes(requestHeader[1 : 1+sharedSecretSize])
	serverPrivate, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 128))
	if err != nil {
		return err
	}
	if serverPrivate.Sign() == 0 {
		serverPrivate.SetInt64(1)
	}
	serverPublic := new(big.Int).Exp(big.NewInt(2), serverPrivate, dhPrime)
	serverPublicBytes := make([]byte, sharedSecretSize)
	serverPublic.FillBytes(serverPublicBytes)
	if err := writeFull(conn, serverPublicBytes); err != nil {
		return err
	}
	shared := new(big.Int).Exp(clientPublic, serverPrivate, dhPrime)
	sharedBytes := make([]byte, sharedSecretSize)
	shared.FillBytes(sharedBytes)
	clientToServer, serverToClient := deriveCiphers(sharedBytes)
	discardCipherBytes(clientToServer)
	discardCipherBytes(serverToClient)

	serverResponse := make([]byte, 7)
	binary.LittleEndian.PutUint32(serverResponse, magicSync)
	serverResponse[4] = encryptionObfs
	serverResponse[5] = encryptionObfs
	serverResponse[6] = 0
	serverToClient.XORKeyStream(serverResponse, serverResponse)
	if err := writeFull(conn, serverResponse); err != nil {
		return err
	}

	clientResponse := make([]byte, 6)
	if _, err := io.ReadFull(conn, clientResponse); err != nil {
		return err
	}
	clientToServer.XORKeyStream(clientResponse, clientResponse)
	if binary.LittleEndian.Uint32(clientResponse[:4]) != magicSync || clientResponse[4] != encryptionObfs {
		return io.ErrUnexpectedEOF
	}
	clientPadding := make([]byte, int(clientResponse[5]))
	if _, err := io.ReadFull(conn, clientPadding); err != nil {
		return err
	}
	clientToServer.XORKeyStream(clientPadding, clientPadding)
	clientPayload := make([]byte, len("client stream"))
	if _, err := io.ReadFull(conn, clientPayload); err != nil {
		return err
	}
	clientToServer.XORKeyStream(clientPayload, clientPayload)
	if string(clientPayload) != "client stream" {
		return io.ErrUnexpectedEOF
	}
	serverPayload := []byte("server stream")
	encryptedPayload := bytes.Clone(serverPayload)
	serverToClient.XORKeyStream(encryptedPayload, encryptedPayload)
	if err := writeFull(conn, encryptedPayload); err != nil {
		return err
	}
	return nil
}
