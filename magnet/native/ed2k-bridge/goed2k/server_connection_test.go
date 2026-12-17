package goed2k

import "testing"

func TestSessionDoesNotPumpServerBeforeConnectionHandshakeCompletes(t *testing.T) {
	session := NewSession(NewSettings())
	connection := NewServerConnection("server", nil, session)
	session.serverConnection = connection
	session.serverConnections[connection.GetIdentifier()] = connection

	if got := session.activeServerConnections(); len(got) != 0 {
		t.Fatalf("expected unready server connection to stay out of session I/O, got %d", len(got))
	}

	connection.ready.Store(true)
	if got := session.activeServerConnections(); len(got) != 1 || got[0] != connection {
		t.Fatalf("expected ready server connection to enter session I/O, got %#v", got)
	}

	connection.Close(NoError)
	if got := session.activeServerConnections(); len(got) != 1 || got[0] != connection {
		t.Fatalf("expected closing server connection to remain pumpable for cleanup, got %#v", got)
	}
}
