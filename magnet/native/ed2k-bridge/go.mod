module com.omniplayer.magnet.ed2k

go 1.26.0

require github.com/monkeyWie/goed2k v0.0.0-20260602122456-f2a71d599dee

require (
	golang.org/x/mobile v0.0.0-20261210021432-8278c22f72ca // indirect
	golang.org/x/mod v0.44.0 // indirect
	golang.org/x/sync v0.25.0 // indirect
	golang.org/x/tools v0.54.0 // indirect
)

tool golang.org/x/mobile/cmd/gobind

replace github.com/monkeyWie/goed2k => ./goed2k
