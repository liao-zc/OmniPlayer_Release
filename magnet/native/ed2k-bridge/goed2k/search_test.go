package goed2k

import (
	"bytes"
	"net"
	"testing"

	"github.com/monkeyWie/goed2k/protocol"
	serverproto "github.com/monkeyWie/goed2k/protocol/server"
)

func TestServerSearchRequestEncodesQueryAndFilters(t *testing.T) {
	packet := serverproto.SearchRequest{
		Query:      "shake it off",
		MinSize:    1024,
		FileType:   "Audio",
		Extension:  "mp3",
		MinSources: 5,
	}
	var buf bytes.Buffer
	if err := packet.Put(&buf); err != nil {
		t.Fatalf("put search request: %v", err)
	}
	if buf.Len() == 0 {
		t.Fatal("expected non-empty encoded search request")
	}
}

func TestPickKadKeywordsKeepsUniqueQueryTerms(t *testing.T) {
	got := pickKadKeywords("Big Buck Bunny, BIG")
	want := []string{"big", "buck", "bunny"}
	if len(got) != len(want) {
		t.Fatalf("expected %v, got %v", want, got)
	}
	for index := range want {
		if got[index] != want[index] {
			t.Fatalf("expected %v, got %v", want, got)
		}
	}
}

func TestDHTSearchResultsRequireEveryKeyword(t *testing.T) {
	first := SearchResult{Hash: protocol.MustHashFromString("0123456789ABCDEF0123456789ABCDEF"), FileName: "Big Bunny.mp4"}
	second := SearchResult{Hash: protocol.MustHashFromString("1123456789ABCDEF0123456789ABCDEF"), FileName: "Buck Bunny.mp4"}
	results := intersectDHTSearchResults(
		[]string{"big", "buck", "bunny"},
		map[string]map[string]SearchResult{
			"big":   {first.Hash.String(): first},
			"buck":  {second.Hash.String(): second},
			"bunny": {first.Hash.String(): first, second.Hash.String(): second},
		},
	)
	if len(results) != 0 {
		t.Fatalf("expected disjoint keyword results not to match, got %v", results)
	}

	results = intersectDHTSearchResults(
		[]string{"big", "buck", "bunny"},
		map[string]map[string]SearchResult{
			"big":   {first.Hash.String(): first, second.Hash.String(): second},
			"buck":  {first.Hash.String(): first, second.Hash.String(): second},
			"bunny": {first.Hash.String(): first, second.Hash.String(): second},
		},
	)
	if len(results) != 2 {
		t.Fatalf("expected shared results to match, got %v", results)
	}
}

func TestSessionOnServerSearchResultAggregatesResults(t *testing.T) {
	session := NewSession(NewSettings())
	addr := &net.TCPAddr{IP: net.IPv4(45, 82, 80, 155), Port: 5687}
	server := NewServerConnection("a", addr, session)
	server.handshakeCompleted = true
	server.ready.Store(true)
	session.serverConnection = server
	session.serverConnections["a"] = server

	handle, err := session.StartSearch(SearchParams{Query: "shake it off", Scope: SearchScopeServer})
	if err != nil {
		t.Fatalf("start search: %v", err)
	}

	entry := serverproto.SharedFileEntry{
		Hash: protocol.MustHashFromString("CFB72F36AE2B939C787EA9F64A9506B1"),
		Tags: protocol.TagList{
			protocol.NewStringTag(protocol.FTFilename, "Taylor Swift - Shake It Off.mp3"),
			protocol.NewUInt32Tag(protocol.FTFileSize, 8787318),
			protocol.NewUInt32Tag(protocol.FTSources, 12),
		},
	}

	session.OnServerSearchResult(server, &serverproto.SearchResult{Results: []serverproto.SharedFileEntry{entry}})
	snapshot := handle.Snapshot()
	if len(snapshot.Results) != 1 {
		t.Fatalf("expected 1 search result, got %d", len(snapshot.Results))
	}
	if snapshot.Results[0].FileName != "Taylor Swift - Shake It Off.mp3" {
		t.Fatalf("unexpected filename %q", snapshot.Results[0].FileName)
	}
	if snapshot.Results[0].Sources != 12 {
		t.Fatalf("unexpected sources %d", snapshot.Results[0].Sources)
	}
}
