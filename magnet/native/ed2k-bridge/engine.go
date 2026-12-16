package ed2kbridge

import (
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/monkeyWie/goed2k"
	"github.com/monkeyWie/goed2k/protocol"
)

const (
	serverMetURL       = "https://upd.emule-security.org/server.met"
	serverMetBackupURL = "https://www.gruk.org/server.met"
	nodesDatURL        = "http://www.alldivx.de/nodes/nodes.dat"
	nodesDatBackupURL  = "https://upd.emule-security.org/nodes.dat"
	peeratesMetURL     = "http://edk.peerates.net/servers.met"
)

// Engine adapts the eDonkey client to gomobile's Java-compatible API.
type Engine struct {
	mu             sync.Mutex
	client         *goed2k.Client
	closed         bool
	bootstrapState string
}

func NewEngine(stateDirectory string) (*Engine, error) {
	if stateDirectory == "" {
		return nil, errors.New("state directory is empty")
	}
	if err := os.MkdirAll(stateDirectory, 0o755); err != nil {
		return nil, err
	}
	settings := goed2k.NewSettings()
	settings.EnableDHT = true
	settings.EnableUPnP = true
	settings.ReconnectToServer = true
	settings.SessionConnectionsLimit = 40
	settings.ListenPort = 0
	settings.UDPPort = 0

	client := goed2k.NewClient(settings)
	client.SetStatePath(filepath.Join(stateDirectory, "client-state.json"))
	if err := client.LoadState(""); err != nil {
		return nil, err
	}
	if err := client.Start(); err != nil {
		return nil, err
	}
	engine := &Engine{client: client}
	go engine.bootstrap()
	go engine.persistState()
	return engine, nil
}

func (e *Engine) bootstrap() {
	client := e.getClient()
	if client == nil {
		return
	}
	serverErr := connectAnyServer(client, serverMetURL)
	if serverErr != nil {
		// Independent server.met sources help when a carrier filters one host
		// or the published list contains stale servers.
		peeratesErr := connectAnyServer(client, peeratesMetURL)
		if peeratesErr != nil {
			serverErr = connectAnyServer(client, serverMetBackupURL)
		}
	}
	nodesErr := client.LoadDHTNodesDat(nodesDatURL)
	if nodesErr != nil {
		nodesErr = client.LoadDHTNodesDat(nodesDatBackupURL)
	}
	e.mu.Lock()
	serverState := fmt.Sprintf("failed=%v", serverErr)
	if serverErr == nil {
		connected := make([]string, 0)
		for _, server := range client.ServerStatuses() {
			if server.Connected && server.HandshakeCompleted {
				connected = append(connected, server.Address)
			}
		}
		serverState = "connected=" + strings.Join(connected, ",")
	}
	e.bootstrapState = fmt.Sprintf("serverMet=%s; nodesDat=%v", serverState, nodesErr)
	e.mu.Unlock()
}

func connectAnyServer(client *goed2k.Client, source string) error {
	servers, err := client.LoadServerMet(source)
	if err != nil {
		return err
	}
	addresses := make([]string, 0, len(servers))
	for _, server := range servers {
		if address := server.Address(); address != "" {
			addresses = append(addresses, address)
		}
	}
	reachable := make([]string, 0)
	for start := 0; start < len(addresses); start += 24 {
		if len(reachable) >= 32 {
			break
		}
		end := min(start+24, len(addresses))
		results := make(chan string, end-start)
		for _, address := range addresses[start:end] {
			go func(address string) {
				connection, err := net.DialTimeout("tcp", address, 2*time.Second)
				if err == nil {
					_ = connection.Close()
					results <- address
					return
				}
				results <- ""
			}(address)
		}
		for range end - start {
			address := <-results
			if address != "" {
				reachable = append(reachable, address)
			}
		}
	}
	connected := make(map[string]struct{}, len(reachable))
	var lastErr error
	for _, address := range reachable {
		if err := client.Connect(address); err != nil {
			lastErr = err
			continue
		}
		connected[address] = struct{}{}
	}
	if waitForAnyServerHandshake(client, connected, 8*time.Second) {
		return nil
	}
	if len(connected) > 0 {
		lastErr = fmt.Errorf("none of %d reachable eD2k servers completed handshake", len(connected))
	}
	if lastErr != nil {
		return lastErr
	}
	return fmt.Errorf("no reachable eD2k server in %s (%d candidates)", source, len(addresses))
}

func waitForAnyServerHandshake(client *goed2k.Client, addresses map[string]struct{}, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		for _, server := range client.ServerStatuses() {
			_, expected := addresses[server.Address]
			if expected && server.Connected && server.HandshakeCompleted {
				return true
			}
		}
		time.Sleep(250 * time.Millisecond)
	}
	return false
}

func (e *Engine) BootstrapStatus() string {
	e.mu.Lock()
	defer e.mu.Unlock()
	return e.bootstrapState
}

func (e *Engine) NetworkStatus() string {
	client := e.getClient()
	if client == nil {
		return "{}"
	}
	status, err := json.Marshal(map[string]interface{}{
		"dht":     client.DHTStatus(),
		"servers": client.ServerStatuses(),
	})
	if err != nil {
		return "{}"
	}
	return string(status)
}

func (e *Engine) persistState() {
	ticker := time.NewTicker(30 * time.Second)
	defer ticker.Stop()
	for range ticker.C {
		client := e.getClient()
		if client == nil {
			return
		}
		_ = client.SaveState("")
	}
}

func (e *Engine) getClient() *goed2k.Client {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed {
		return nil
	}
	return e.client
}

func (e *Engine) Add(link, outputDirectory string) (string, error) {
	client := e.getClient()
	if client == nil {
		return "", errors.New("eDonkey engine is closed")
	}
	parsed, err := goed2k.ParseEMuleLink(link)
	if err != nil || parsed.Type != goed2k.LinkFile {
		if err != nil {
			return "", err
		}
		return "", errors.New("unsupported eDonkey link type")
	}
	if existing := client.FindTransfer(parsed.Hash); existing.IsValid() {
		expectedPath := filepath.Join(outputDirectory, parsed.StringValue)
		if !samePath(existing.GetFilePath(), expectedPath) {
			return "", errors.New("eDonkey task already uses a different download location")
		}
		return strings.ToLower(existing.GetHash().String()), nil
	}
	handle, _, err := client.AddLink(link, outputDirectory)
	if err != nil {
		return "", err
	}
	return strings.ToLower(handle.GetHash().String()), nil
}

func (e *Engine) Pause(hash string) error {
	client := e.getClient()
	if client == nil {
		return errors.New("eDonkey engine is closed")
	}
	link, err := protocol.HashFromString(hash)
	if err != nil {
		return err
	}
	return client.PauseTransfer(link)
}

func (e *Engine) Resume(hash string) error {
	client := e.getClient()
	if client == nil {
		return errors.New("eDonkey engine is closed")
	}
	link, err := protocol.HashFromString(hash)
	if err != nil {
		return err
	}
	return client.ResumeTransfer(link)
}

func (e *Engine) Remove(hash string, deleteFiles bool) error {
	client := e.getClient()
	if client == nil {
		return errors.New("eDonkey engine is closed")
	}
	link, err := protocol.HashFromString(hash)
	if err != nil {
		return err
	}
	if !client.FindTransfer(link).IsValid() {
		return nil
	}
	return client.RemoveTransfer(link, deleteFiles)
}

// StartSearch queries the connected eD2k servers and Kad network. Search is
// deliberately owned by this protocol engine; callers only receive eD2k links.
func (e *Engine) StartSearch(query string) error {
	client := e.getClient()
	if client == nil {
		return errors.New("eDonkey engine is closed")
	}
	query = strings.TrimSpace(query)
	if query == "" {
		return errors.New("search query is empty")
	}
	_, err := client.StartSearch(goed2k.SearchParams{
		Query: query,
		Scope: goed2k.SearchScopeAll,
	})
	return err
}

// SearchResults returns a JSON snapshot so gomobile does not expose Go structs.
func (e *Engine) SearchResults() (string, error) {
	client := e.getClient()
	if client == nil {
		return "", errors.New("eDonkey engine is closed")
	}
	snapshot := client.SearchSnapshot()
	results := make([]map[string]interface{}, 0, len(snapshot.Results))
	for _, result := range snapshot.Results {
		link := result.ED2KLink()
		if link == "" {
			continue
		}
		results = append(results, map[string]interface{}{
			"name":            result.FileName,
			"size":            result.FileSize,
			"hash":            result.Hash.String(),
			"sources":         result.Sources,
			"completeSources": result.CompleteSources,
			"link":            link,
		})
	}
	value := map[string]interface{}{
		"state":   string(snapshot.State),
		"error":   snapshot.Error,
		"results": results,
	}
	encoded, err := json.Marshal(value)
	return string(encoded), err
}

func (e *Engine) StopSearch() error {
	client := e.getClient()
	if client == nil {
		return errors.New("eDonkey engine is closed")
	}
	return client.StopSearch()
}

func samePath(left, right string) bool {
	leftPath, leftErr := filepath.Abs(left)
	rightPath, rightErr := filepath.Abs(right)
	return leftErr == nil && rightErr == nil && filepath.Clean(leftPath) == filepath.Clean(rightPath)
}

func (e *Engine) IsRangeReady(hash string, start, end int64) bool {
	handle, ok := e.find(hash)
	if !ok || start < 0 || end < start || end >= handle.GetSize() {
		return false
	}
	first := int(start / int64(goed2k.PieceSize))
	last := int(end / int64(goed2k.PieceSize))
	snapshots := handle.PieceSnapshots()
	if last >= len(snapshots) {
		return false
	}
	for index := first; index <= last; index++ {
		if snapshots[index].State != goed2k.PieceSnapshotFinished {
			return false
		}
	}
	return true
}

func (e *Engine) PartSize() int64 { return int64(goed2k.PieceSize) }

func (e *Engine) DownloadedBytes(hash string) int64 {
	handle, ok := e.find(hash)
	if !ok {
		return 0
	}
	return handle.GetStatus().TotalDone
}

func (e *Engine) DownloadRate(hash string) int {
	handle, ok := e.find(hash)
	if !ok {
		return 0
	}
	return handle.GetStatus().DownloadRate
}

func (e *Engine) PeerCount(hash string) int {
	handle, ok := e.find(hash)
	if !ok {
		return 0
	}
	return handle.GetStatus().NumPeers
}

func (e *Engine) IsComplete(hash string) bool {
	handle, ok := e.find(hash)
	return ok && handle.IsFinished()
}

func (e *Engine) IsPaused(hash string) bool {
	handle, ok := e.find(hash)
	return ok && handle.IsPaused()
}

func (e *Engine) FilePath(hash string) string {
	handle, ok := e.find(hash)
	if !ok {
		return ""
	}
	return handle.GetFilePath()
}

func (e *Engine) find(hash string) (goed2k.TransferHandle, bool) {
	client := e.getClient()
	if client == nil {
		return goed2k.TransferHandle{}, false
	}
	parsed, err := protocol.HashFromString(hash)
	if err != nil {
		return goed2k.TransferHandle{}, false
	}
	handle := client.FindTransfer(parsed)
	return handle, handle.IsValid()
}

func (e *Engine) Close() {
	e.mu.Lock()
	if e.closed {
		e.mu.Unlock()
		return
	}
	e.closed = true
	client := e.client
	e.client = nil
	e.mu.Unlock()
	if client != nil {
		_ = client.SaveState("")
		client.Close()
	}
}
