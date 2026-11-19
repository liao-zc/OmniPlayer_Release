# libtorrent4j Android binaries

These JARs use libtorrent4j version 2.1.0-39 with the matching native API patch and
four Android ABI libraries. Keep the Java JAR and every ABI JAR at the same
source revision.

TorrentHandle.isBlockReadSafe() means the complete 16 KiB block has finished
writing. A partial v2 block also needs a locally computed SHA-256 that matches
its authenticated Merkle proof. A partial v1 block can be read after writing;
its SHA-1 check still runs only when the full piece arrives.

Playback deadlines request v2 block proofs from connected peers. Hashing runs
after the disk write completes. Failed v2 hashes clear that block's readable
state and return it to download scheduling.

The app does not use libtorrent's optional WebRTC/WebTorrent transport. The
native build disables that extension so Windows can build Android ABIs without
its Linux container-only dependencies.

The pinned source changes are in libtorrent4j-v2.1.0-39.patch. Local release
build uses the bundled JARs and the existing signed self-hosted release workflow.

Third-party license texts for libtorrent4j, libtorrent, Boost, and OpenSSL are in licenses/.
