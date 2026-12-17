package goed2k

import "net"

type ServerConnectionCandidate struct {
	Identifier string
	Address    *net.TCPAddr
	Obfuscated bool
}

type ServerConnectionPolicy struct {
	reconnectSecondsTimeout int64
	maxReconnects           int
	iteration               int
	identifier              string
	address                 *net.TCPAddr
	obfuscated              bool
	nextConnectTime         int64
}

func NewServerConnectionPolicy(reconnectSecondsTimeout int64, maxReconnects int) ServerConnectionPolicy {
	p := ServerConnectionPolicy{
		reconnectSecondsTimeout: reconnectSecondsTimeout,
		maxReconnects:           maxReconnects,
	}
	p.RemoveConnectCandidates()
	return p
}

func (p *ServerConnectionPolicy) SetConnectCandidate(identifier string, address *net.TCPAddr, currentSessionTime int64) {
	p.setConnectCandidate(identifier, address, false, currentSessionTime)
}

func (p *ServerConnectionPolicy) SetObfuscatedConnectCandidate(identifier string, address *net.TCPAddr, currentSessionTime int64) {
	p.setConnectCandidate(identifier, address, true, currentSessionTime)
}

func (p *ServerConnectionPolicy) setConnectCandidate(identifier string, address *net.TCPAddr, obfuscated bool, currentSessionTime int64) {
	p.iteration = 0
	p.identifier = identifier
	p.address = address
	p.obfuscated = obfuscated
	p.nextConnectTime = currentSessionTime
}

func (p *ServerConnectionPolicy) SetServerConnectionFailed(identifier string, address *net.TCPAddr, currentSessionTime int64) {
	if p.identifier == "" || p.identifier != identifier {
		p.iteration = 0
		p.identifier = identifier
		p.address = address
		p.obfuscated = false
	} else {
		p.iteration++
	}
	if p.HasCandidate() && p.HasIterations() {
		p.nextConnectTime = currentSessionTime + int64(p.iteration)*p.reconnectSecondsTimeout*1000
	} else {
		p.nextConnectTime = -1
	}
}

func (p ServerConnectionPolicy) HasCandidate() bool {
	return p.identifier != "" && p.address != nil
}

func (p ServerConnectionPolicy) HasIterations() bool {
	return p.iteration < p.maxReconnects
}

func (p *ServerConnectionPolicy) RemoveConnectCandidates() {
	p.iteration = p.maxReconnects
	p.identifier = ""
	p.address = nil
	p.nextConnectTime = -1
}

func (p ServerConnectionPolicy) GetConnectCandidate(currentSessionTime int64) *ServerConnectionCandidate {
	if p.nextConnectTime != -1 && p.nextConnectTime <= currentSessionTime {
		return &ServerConnectionCandidate{
			Identifier: p.identifier,
			Address:    p.address,
			Obfuscated: p.obfuscated,
		}
	}
	return nil
}
