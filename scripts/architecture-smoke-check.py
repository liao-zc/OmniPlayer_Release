from pathlib import Path

root = Path(__file__).resolve().parents[1]
components = {
    "core": ["UpdateTransferService", "PackageReplacedReceiver"],
    "magnet": ["DownloadService", "SearchEngineSettingsActivity", "PlayerActivity"],
    "live": ["IptvActivity", "IptvSettingsActivity", "IptvPlayerActivity"],
    "network": ["NetworkHomeActivity", "NetworkSettingsActivity", "NetworkPlayerActivity"],
}
for module, classes in components.items():
    manifest = (root / module / "src/main/AndroidManifest.xml").read_text(encoding="utf-8")
    sources = list((root / module / "src/main/java").rglob("*.kt"))
    for simple_name in classes:
        if not any(simple_name in path.read_text(encoding="utf-8") for path in sources):
            raise SystemExit(f"{module} component source missing: {simple_name}")
        full_name = f"com.omniplayer.{module}.{simple_name}"
        if module == "core" and simple_name == "UpdateTransferService":
            full_name = f"com.omniplayer.core.{simple_name}"
        if module == "core" and simple_name == "PackageReplacedReceiver":
            full_name = f"com.omniplayer.core.{simple_name}"
        if f'android:name="{full_name}"' not in manifest:
            raise SystemExit(f"{module} manifest is missing {full_name}")
print("Checked feature-owned manifests and Android component sources")

settings = (root / "settings.gradle.kts").read_text(encoding="utf-8")
app_gradle = (root / "app/build.gradle.kts").read_text(encoding="utf-8")
for module in ("core", "magnet", "live", "network"):
    if f'":{module}"' not in settings:
        raise SystemExit(f"Gradle settings do not include :{module}")
    if f'implementation(project(":{module}"))' not in app_gradle:
        raise SystemExit(f"app shell does not depend on :{module}")

legacy = root / "app/src/main/java/com/omniplayer"
for package in ("core", "magnet", "live", "network"):
    path = legacy / package
    if path.exists() and any(path.rglob("*.kt")):
        raise SystemExit(f"Legacy {package} sources remain in the app shell")

feature_roots = {name: root / name / "src/main/java" / "com/omniplayer" / name for name in ("core", "magnet", "live", "network")}
imports = {name: "\n".join(p.read_text(encoding="utf-8") for p in path.rglob("*.kt")) for name, path in feature_roots.items()}
for module, forbidden in (("core", ("com.omniplayer.magnet", "com.omniplayer.live", "com.omniplayer.network")), ("magnet", ("com.omniplayer.live", "com.omniplayer.network")), ("live", ("com.omniplayer.magnet", "com.omniplayer.network")), ("network", ("com.omniplayer.magnet", "com.omniplayer.live"))):
    for dependency in forbidden:
        if dependency in imports[module]:
            raise SystemExit(f"Forbidden feature dependency: :{module} imports {dependency}")

for module, sections in {"core": ("preferences", "media", "update", "navigation"), "magnet": ("search", "engine", "player", "library", "settings"), "live": ("source", "channels", "player", "settings")}.items():
    for section in sections:
        if not (root / module / "src/main/java/com/omniplayer" / module / section).is_dir():
            raise SystemExit(f"Missing {module}/{section} responsibility folder")
print("Checked app composition, Gradle library modules, source relocation, responsibility folders, and acyclic feature boundaries")

# Shared UI and transport behavior must have real consumers in feature screens.
shared_ui = root / "core/src/main/java/com/omniplayer/core/ui"
shared_names = ("SharedSortMenu.kt", "SharedSortPolicy.kt", "ManagementSelectionActions.kt", "OmniCard.kt", "DeviceDirectoryBrowserDialog.kt", "OmniActions.kt")
media_shared = root / "core/src/main/java/com/omniplayer/core/media"
for name in ("PlaybackCommands.kt", "FullscreenPlaybackPolicy.kt", "PlaybackControlsPolicy.kt"):
    if not (media_shared / name).is_file():
        raise SystemExit(f"Missing shared playback policy: {name}")
for name in shared_names:
    if not (shared_ui / name).is_file():
        raise SystemExit(f"Missing shared UI building block: {name}")
for consumer in (root / "magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchUi.kt", root / "magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt"):
    if "SharedSortMenu" not in consumer.read_text(encoding="utf-8"):
        raise SystemExit(f"Sorting screen bypasses the shared sort menu: {consumer.relative_to(root)}")
for consumer in (root / "magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt", root / "network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt"):
    if "ManagementSelectionActions" not in consumer.read_text(encoding="utf-8"):
        raise SystemExit(f"Content management screen bypasses shared bulk actions: {consumer.relative_to(root)}")
for consumer in (root / "network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt", root / "app/src/main/java/com/omniplayer/settings/SettingsActivity.kt"):
    if "DeviceDirectoryBrowserDialog" not in consumer.read_text(encoding="utf-8"):
        raise SystemExit(f"Directory selection screen bypasses shared browser: {consumer.relative_to(root)}")
for consumer in (root / "app/src/main/java/com/omniplayer/MainActivity.kt", root / "network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt"):
    if "OmniBottomNavigation" not in consumer.read_text(encoding="utf-8"):
        raise SystemExit(f"Feature navigation bypasses the shared bottom bar: {consumer.relative_to(root)}")
for consumer in (root / "app/src/main/java/com/omniplayer/settings/SettingsActivity.kt", root / "live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt", root / "magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt", root / "network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt"):
    if "OmniActionButton" not in consumer.read_text(encoding="utf-8"):
        raise SystemExit(f"Settings actions bypass the shared button style: {consumer.relative_to(root)}")
for consumer in (root / "magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt", root / "network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt"):
    if "PlaybackCommands" not in consumer.read_text(encoding="utf-8"):
        raise SystemExit(f"Player bypasses shared transport commands: {consumer.relative_to(root)}")
for consumer in (root / "magnet/src/main/java/com/omniplayer/magnet/player/FullscreenControlsPolicy.kt", root / "network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt"):
    if "PlaybackControlsPolicy" not in consumer.read_text(encoding="utf-8"):
        raise SystemExit(f"Player visibility logic bypasses shared policy: {consumer.relative_to(root)}")
for consumer in (root / "network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt", root / "magnet/src/main/java/com/omniplayer/magnet/player/FullscreenPlaybackGesture.kt"):
    if "FullscreenPlaybackPolicy" not in consumer.read_text(encoding="utf-8"):
        raise SystemExit(f"Player gesture logic bypasses the shared policy: {consumer.relative_to(root)}")
print("Checked shared sorting, file selection, content management, visual card, and playback command consumers")

bridge_in_app = root / "app/src/main/java/com/masterwok/simpletorrentandroid"
bridge_in_magnet = root / "magnet/src/main/java/com/masterwok/simpletorrentandroid"
if bridge_in_app.exists() and any(bridge_in_app.rglob("*.kt")):
    raise SystemExit("BitTorrent session bridge remains in the app shell")
if not (bridge_in_magnet / "TorrentSession.kt").is_file():
    raise SystemExit("BitTorrent session bridge is missing from :magnet")
for module in ("core", "magnet", "live", "network"):
    gradle_file = (root / module / "build.gradle.kts").read_text(encoding="utf-8")
    if 'id("com.android.library")' not in gradle_file:
        raise SystemExit(f":{module} is not configured as an Android library")
inspector_gradle = (root / "ui-inspector/build.gradle.kts").read_text(encoding="utf-8")
if 'implementation(project(":app"))' in inspector_gradle:
    raise SystemExit(":ui-inspector must remain an independent regression app")