# eD2k Android bridge

The Android binding wraps [`monkeyWie/goed2k`](https://github.com/monkeyWie/goed2k), an MIT-licensed eDonkey protocol client. It is kept inside the magnet feature and does not depend on BitTorrent internals.

Regenerate `magnet/libs/ed2k-engine.aar` from this directory with Go 1.26+, Android SDK/NDK, and `gomobile`:

```powershell
go install golang.org/x/mobile/cmd/gomobile@latest
go get -tool golang.org/x/mobile/cmd/gobind@latest
gomobile init
gomobile bind -target=android -androidapi 24 -javapkg com.omniplayer.magnet.ed2kbridge -o ..\..\libs\ed2k-engine.aar .
```

The bridge exposes only primitive task operations and verified-part readiness. Keep the protocol client and generated AAR version in sync with `go.mod`.
