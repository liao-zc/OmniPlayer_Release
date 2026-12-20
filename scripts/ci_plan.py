#!/usr/bin/env python3
"""Select only CI suites affected by source changes and reuse valid passes.

The pass key is content based: changing any source owned by a suite, or any
test/check used by that suite, invalidates that suite's previous success.
"""
from __future__ import annotations

import argparse
from functools import lru_cache
import hashlib
import json
import os
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODULES = {
    "magnet": ("magnet/", "scripts/verify_search_adapters.py", "scripts/verify_torrent_speed_config.py",
               "scripts/verify_avi_stream_playback.py", "scripts/verify_streaming_tracks.py",
               "scripts/verify_torrent_tuning.py", "scripts/verify_user_magnet_workflow.py",
               "scripts/verify_video_decoder.py", "scripts/verify_local_player_ui.py", "scripts/verify_player_ui.py",
               "scripts/verify_task_replay_controls.py", "scripts/verify_feature_contracts.py"),
    "live": ("live/", "scripts/verify_current_iptv_settings.py"),
    "movie": ("movie/", "scripts/verify_requested_updates.py"),
    "network": ("network/", "scripts/verify_current_network_playback.py",
                "scripts/verify_network_userscript_runtime.py",
                "scripts/verify_network_site_pipeline.py", "scripts/verify_episode_public_media.py",
                "scripts/verify_network_search_parity.py", "scripts/verify_network_provider_architecture.py",
                "scripts/verify_network_feature.py"),
}
FULL_REGRESSION_PATHS = (
    "gradle/", "gradle/wrapper/", "ui-inspector/",
    "scripts/run_android_regressions.sh", "scripts/run_ui_regressions.sh",
    "scripts/run_local_full_ci.ps1",
    ".github/workflows/android.yml", ".github/workflows/local-release.yml",
    ".github/workflows/capture-screenshots.yml",
    "build.gradle", "settings.gradle", "gradle.properties", "gradlew",
)
SHARED_CHECKS = ("scripts/architecture-smoke-check.py", "scripts/verify_shared_action_ui.py",
                 "scripts/check_repository.py", "scripts/check_docs.py", "scripts/verify_release_notes.py",
                 "scripts/verify_requirements_workbook.py", "scripts/verify_release_pipeline.py",
                 "scripts/verify_network_ci_contract.py",
                 "scripts/verify_requested_updates.py", "scripts/verify_current_revision.py",
                 "scripts/verify_cache_replay_rotation.py", "scripts/verify_recent_requirements.py", "scripts/verify_update_flow.py",
                 "scripts/verify_update_fallback.py", "scripts/verify_update_manifest_writer.py",
                 "scripts/verify_user_data_retention.py")
ANDROID_CLASSES = {
    "magnet": ("SearchAdapterWebViewTest", "SearchEngineStoreTest",
               "CachePlaybackPolicyTest", "CompletedStoredDataTest", "HistoryStorePersistenceTest",
               "PlaybackSelectionTest", "TaskLanePersistenceTest",
               "FullscreenPlaybackControlsTest",
               "LifecycleAndTaskDeletionTest", "UserMagnetAcceptanceTest",
               "MagnetPlayerPlaybackIntegrationTest",
               "MagnetSettingsEncodingTest", "MagnetSearchEngineSettingsUiTest", "LegacyTaskAndDownloadPolicyTest", "CloudAviPlaybackTest",
               "CustomSearchSiteAcceptanceTest", "RealCiliduoSearchTest", "Ed2kTransferEngineTest", "PeerAddressTest", "UserEd2kAcceptanceTest",
               "UserMagnetEd2kFallbackAcceptanceTest"),
    "live": ("IptvPlaylistParserTest", "IptvWatchHistoryTest", "IptvPlaybackVerifierAcceptanceTest",
             "IptvPlaylistRepositoryNetworkTest", "IptvRefreshFallbackTest", "IptvSettingsPreferenceTest",
             "IptvPlayerGestureUiTest"),
    "network": ("NetworkAdaptiveExportTest", "NetworkPlaybackUiTest", "NetworkSearchParityAcceptanceTest", "NetworkBilibiliLiveAcceptanceTest",
                "NetworkDownloadDeletionTest"),
    "movie": ("MovieFeatureUiTest", "MoviePlaybackOnlineAcceptanceTest", "MovieDefaultSourcePlaybackAcceptanceTest",
              "MovieSourcePresetCatalogTest", "MovieHomeFeatureUiTest", "MovieSourcePlaybackProbeTest",
              "MovieSourcesOnlineAcceptanceTest", "MovieSourcesSearchAuditTest", "MovieSourceCompatibilityAuditTest",
              "MovieExtensionRuntimeTest"),
}
SHARED_ANDROID_CLASSES = (
    "DisplaySettingsFontTest", "UpdateInstallReconcileTest", "UserDataRetentionTest",
    "FeatureStorageDirectoriesTest", "SettingsVisualConsistencyTest",
)
MIGRATED_JVM_TEST_GROUPS = {
    "DisplaySettingsColorTest": "magnet",
    "FullscreenPlaybackGestureTest": "magnet",
    "UpdateTransferPolicyTest": "magnet",
    "CacheCoverageTest": "magnet",
    "TaskLanePolicyTest": "magnet",
    "TaskListSortPolicyTest": "magnet",
    "ResourceFormatTest": "magnet",
    "LiveVideoLayoutPolicyTest": "live",
    "PublishedSearchRouteResolverTest": "magnet",
}

TEST_PACKAGE_PREFIXES = {
    "Ed2kTransferEngineTest": "com.omniplayer.magnet",
    "MovieExtensionRuntimeTest": "com.omniplayer.movie",
    "MovieHomeFeatureUiTest": "com.omniplayer.movie",
    "MovieSourceCompatibilityAuditTest": "com.omniplayer.movie",
    "MovieSourcesOnlineAcceptanceTest": "com.omniplayer.movie",
    "MovieSourcesSearchAuditTest": "com.omniplayer.movie",
    "PublishedSearchRouteResolverTest": "com.omniplayer.magnet.search",
}

# A source file selects only the Android tests that exercise that surface.
# Unknown files inside a feature module conservatively select that feature's
# classes; app-shell files use narrower mappings below.
SOURCE_ANDROID_TESTS = {
    "magnet": {
        "search/": ("SearchAdapterWebViewTest", "SearchEngineStoreTest", "UserMagnetAcceptanceTest"),
        "settings/": ("MagnetSettingsEncodingTest",),
        "magnet-search.js": ("SearchAdapterWebViewTest",),
        "player/": ("FullscreenPlaybackControlsTest",),
        "CachePlaybackPolicy.kt": (),
        "CacheCoverage.kt": (),
        "TaskLanePolicy.kt": (),
        "PlaybackSelectionPolicy.kt": (),
        "TaskListSortPolicy.kt": (),
        "MagnetResourceFormat.kt": (),
        "StoredDataPolicy.kt": (),
        "TaskDownloadStatePolicy.kt": (),
        "TaskFilePathPolicy.kt": (),
        "TrackPreferenceStore.kt": (
            "CachePlaybackPolicyTest#audioAndSubtitlePreferencesPersistIndependentlyPerTorrentFile",
        ),
        "player_controls.xml": ("FullscreenPlaybackControlsTest",),
        "player_surface.xml": ("FullscreenPlaybackControlsTest",),
        "TorrentFileDataSource.kt": (
            "CachePlaybackPolicyTest#everyContainerDefersOnlyDistantTailProbesUntilFirstFrame",
            "LifecycleAndTaskDeletionTest#startupTailProbeRemainsValidForMkvMp4AviAndOtherContainers",
        ),
        "engine/": ("CachePlaybackPolicyTest", "LifecycleAndTaskDeletionTest", "UserMagnetAcceptanceTest"),
        "library/": ("LifecycleAndTaskDeletionTest",),
    },
    "live": {
        "settings/": ("IptvPlaylistParserTest",),
        "source/": ("IptvPlaylistParserTest",),
        "channels/": ("IptvWatchHistoryTest",),
        "IptvM3uParser.kt": (),
        "IptvPlaylistPolicy.kt": (),
        "LiveVideoLayoutPolicy.kt": (),
    },
    "network": {
        # Parser, adapter, and routing rules use fixture-backed
        # :network:testDebugUnitTest. Keep them off the app/emulator path.
        "NetworkSiteSearchAdapters.kt": (),
        "NetworkModels.kt": (),
        "NetworkSites.kt": (),
        "NetworkCatalog.kt": (),
        "NetworkMediaCandidates.kt": (),
        "NetworkEpisodeDisplay.kt": (),
        "NetworkMediaResolver.kt": (),
        "NetworkNormalVideoProcessor.kt": (),
        "NetworkVipVideoProcessor.kt": (),
        "NetworkParseSources.kt": (),
        "NetworkPlaybackActivityMonitor.kt": (),
        "NetworkMangoSearchRenderer.kt": ("NetworkSearchParityAcceptanceTest",),
        "NetworkHomeActivity.kt": ("NetworkPlaybackUiTest", "NetworkSearchParityAcceptanceTest"),
        "NetworkPlayerActivity.kt": ("NetworkPlaybackUiTest", "NetworkBilibiliLiveAcceptanceTest"),
        "NetworkSettingsActivity.kt": ("NetworkPlaybackUiTest",),
        "network_player_view.xml": ("NetworkPlaybackUiTest",),
        "NetworkScriptConfig.kt": ("NetworkPlaybackUiTest",),
        "NetworkUserScriptRuntime.kt": ("NetworkPlaybackUiTest",),
    },
}
APP_ANDROID_TESTS = {
    "app/src/main/java/com/omniplayer/MainActivity.kt": {
        "magnet": ("UserMagnetAcceptanceTest",),
        "live": (),
        "network": ("NetworkPlaybackUiTest",),
        "movie": ("MovieFeatureUiTest",),
    },
    "app/src/main/java/com/omniplayer/settings/SettingsActivity.kt": {
        "magnet": ("MagnetSettingsEncodingTest",),
        "live": ("IptvPlaylistParserTest",),
        "network": ("NetworkPlaybackUiTest",),
        "movie": ("MovieFeatureUiTest",),
    },
}
APP_SHARED_ANDROID_TESTS = {
    "app/src/main/java/com/omniplayer/MainActivity.kt": SHARED_ANDROID_CLASSES,
    "app/src/main/java/com/omniplayer/settings/SettingsActivity.kt": SHARED_ANDROID_CLASSES,
}
UI_CHECKS = {
    "magnet": {
        "search/": ("scripts/verify_search_pages.py", "scripts/verify_dobt_subtitle_search.py"),
        "settings/": ("scripts/verify_home_rotation_and_magnet_settings.py",),
    },
    "live": {"settings/": ("scripts/verify_live_settings_ui.py",), "source/": ("scripts/verify_live_settings_ui.py",)},
    "network": {},
    "movie": {},
}
RUNTIME_UI_SCRIPT_GROUPS = {
    "scripts/verify_home_rotation_and_magnet_settings.py": "magnet",
    "scripts/verify_search_pages.py": "magnet",
    "scripts/verify_dobt_subtitle_search.py": "magnet",
    "scripts/verify_live_settings_ui.py": "live",
}
RUNTIME_UI_SCRIPT_TESTS = {
    "scripts/verify_home_rotation_and_magnet_settings.py": ("MagnetSettingsEncodingTest",),
    "scripts/verify_search_pages.py": ("SearchAdapterWebViewTest",),
    "scripts/verify_dobt_subtitle_search.py": ("SearchAdapterWebViewTest",),
    "scripts/verify_live_settings_ui.py": ("IptvPlaylistParserTest",),
}
SCRIPT_ANDROID_TESTS = {
    "scripts/verify_streaming_tracks.py": (
        "CachePlaybackPolicyTest#audioAndSubtitlePreferencesPersistIndependentlyPerTorrentFile",
        "LifecycleAndTaskDeletionTest#startupTailProbeRemainsValidForMkvMp4AviAndOtherContainers",
    ),
}
WORKFLOW_GROUPS = {
    ".github/workflows/network-adapters.yml": ("network",),
    ".github/workflows/network-site-acceptance.yml": ("network",),
    ".github/workflows/network-online-acceptance.yml": ("network",),
    ".github/workflows/real-search.yml": ("network",),
    ".github/workflows/pagination.yml": ("magnet",),
    ".github/workflows/single-magnet.yml": ("magnet",),
    ".github/workflows/user-magnet-acceptance.yml": ("magnet",),
    ".github/workflows/public-acceptance.yml": ("magnet", "live", "network"),
    ".github/workflows/comparison.yml": ("magnet",),
    ".github/workflows/same-search.yml": ("magnet",),
    ".github/workflows/preferences.yml": ("magnet", "live", "movie", "network"),
    ".github/workflows/native-public.yml": ("live",),
}
WORKFLOW_TESTS = {
    ".github/workflows/network-adapters.yml": ("NetworkSearchParityAcceptanceTest",),
    ".github/workflows/network-site-acceptance.yml": ("NetworkSearchParityAcceptanceTest", "NetworkBilibiliLiveAcceptanceTest", "NetworkPlaybackUiTest"),
    ".github/workflows/real-search.yml": ("NetworkSearchParityAcceptanceTest",),
    ".github/workflows/pagination.yml": ("SearchAdapterWebViewTest",),
    ".github/workflows/single-magnet.yml": ("UserMagnetAcceptanceTest",),
    ".github/workflows/user-magnet-acceptance.yml": ("UserMagnetAcceptanceTest",),
    ".github/workflows/comparison.yml": ("SearchAdapterWebViewTest", "FullscreenPlaybackControlsTest"),
    ".github/workflows/same-search.yml": ("SearchAdapterWebViewTest",),
    ".github/workflows/preferences.yml": ("MagnetSettingsEncodingTest", "IptvPlaylistParserTest", "NetworkPlaybackUiTest"),
    ".github/workflows/native-public.yml": ("IptvPlaylistParserTest", "LiveVideoLayoutPolicyTest"),
}


@lru_cache(maxsize=None)
def git(*args: str) -> str:
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True, errors="replace").strip()


def changed_paths(base: str) -> list[str]:
    paths: set[str] = set()
    try:
        paths.update(filter(None, git("diff", "--name-only", f"{base}...HEAD").splitlines()))
    except subprocess.CalledProcessError:
        paths.update(filter(None, git("diff", "--name-only", base, "HEAD").splitlines()))
    # Ignore Windows checkout line-ending conversion so unrelated features
    # are not selected by CRLF-only worktree noise.
    paths.update(filter(None, git("diff", "--ignore-cr-at-eol", "--name-only").splitlines()))
    paths.update(filter(None, git("diff", "--cached", "--ignore-cr-at-eol", "--name-only").splitlines()))
    untracked = git("ls-files", "--others", "--exclude-standard").splitlines()
    paths.update(untracked)
    return sorted(paths)


def classify(paths: list[str]) -> tuple[list[str], bool]:
    if not paths:
        # With no source delta, evaluate each group's fingerprint independently:
        # only groups with no matching successful pass remain pending.
        return ["magnet", "live", "movie", "network"], False
    # CI routing and release workflow edits validate the planner/pipeline
    # contracts directly. They do not change product behavior, so they must
    # not fan out into every Android feature suite.
    ci_only = {
        "scripts/ci_plan.py", ".github/workflows/library.yml",
        ".github/workflows/refactor-regression.yml",
        "scripts/verify_release_pipeline.py", "scripts/verify_network_ci_contract.py",
    }
    if all(path in ci_only or path.startswith("docs/")
           or path == "scripts/check_docs.py" for path in paths):
        return [], False
    if any(path.startswith(FULL_REGRESSION_PATHS) or path.endswith((".toml", ".properties")) for path in paths):
        return ["magnet", "live", "movie", "network"], True
    workflow_paths = [path for path in paths if path.startswith(".github/workflows/")]
    if any(path not in WORKFLOW_GROUPS and path not in {
        ".github/workflows/docs.yml", ".github/workflows/library.yml",
        ".github/workflows/refactor-regression.yml",
    } for path in workflow_paths):
        return ["magnet", "live", "movie", "network"], True
    groups = [name for name, mapping in MODULES.items() if any(path.startswith(mapping[0]) for path in paths)]
    core_paths = [path for path in paths if path.startswith("core/")]
    if core_paths:
        for path in core_paths:
            if path.startswith("core/src/main/java/com/omniplayer/core/media/"):
                # The shared controls/media UI is consumed by Magnet and
                # Network playback. Live uses its own controls and is not
                # invalidated by this component.
                groups.extend(("magnet", "movie", "network"))
            elif path.startswith("core/src/test/"):
                owner = MIGRATED_JVM_TEST_GROUPS.get(Path(path).stem)
                if owner:
                    groups.append(owner)
            else:
                groups.extend(("magnet", "live", "movie", "network"))
    for path in workflow_paths:
        groups.extend(WORKFLOW_GROUPS.get(path, ()))
    # The app shell is not a blanket invalidation. Route known screen files to
    # only the feature tests whose entry points they host.
    if any(path.startswith("app/src/main/") for path in paths):
        if any(path in APP_ANDROID_TESTS for path in paths):
            groups.extend(name for path in paths for name in APP_ANDROID_TESTS.get(path, {}))
        else:
            groups.extend(("magnet", "live", "movie", "network"))
    # A verifier-only edit executes that verifier directly. The video-format
    # harness is the exception because it needs the Android playback fixture.
    if "scripts/verify_video_formats.py" in paths:
        groups.append("magnet")
    groups.extend(RUNTIME_UI_SCRIPT_GROUPS[path] for path in paths if path in RUNTIME_UI_SCRIPT_GROUPS)
    if any(path.startswith("app/src/androidTest/") for path in paths):
        for path in paths:
            class_name = Path(path).stem
            if class_name in MIGRATED_JVM_TEST_GROUPS:
                groups.append(MIGRATED_JVM_TEST_GROUPS[class_name])
            else:
                groups.extend(name for name, class_names in ANDROID_CLASSES.items() if class_name in class_names)
    groups = list(dict.fromkeys(groups))
    if not groups:
        return [], False
    return groups, False


def files_for(group: str) -> list[str]:
    prefix = MODULES[group][0]
    candidates = set(filter(None, git("ls-files", prefix).splitlines()))
    candidates.update(filter(None, git("ls-files", "--others", "--exclude-standard", prefix).splitlines()))
    core_files = filter(None, git("ls-files", "core/").splitlines())
    for path in core_files:
        if path.startswith("core/src/main/java/com/omniplayer/core/media/") and group == "live":
            continue
        candidates.add(path)
    candidates.update(filter(None, git("ls-files", "gradle/").splitlines()))
    candidates.update(filter(None, git("ls-files", "ui-inspector/").splitlines()))
    candidates.update(path for path in filter(None, git("ls-files", "app/src/main/").splitlines())
                      if path.endswith(("/MainActivity.kt", "/SettingsActivity.kt", "/AndroidManifest.xml")))
    candidates.update(filter(None, git("ls-files", f"{group}/build.gradle.kts").splitlines()))
    candidates.update(filter(None, git("ls-files", f"{group}/src/test/").splitlines()))
    candidates.update(path for path in ("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew") if (ROOT / path).exists())
    for name in ANDROID_CLASSES[group]:
        candidates.update(class_test_paths(name))
    for name, owner in MIGRATED_JVM_TEST_GROUPS.items():
        if owner == group:
            candidates.update(class_test_paths(name))
    candidates.update(path for path, owner in RUNTIME_UI_SCRIPT_GROUPS.items() if owner == group)
    # The planner and shared runners define how every feature is exercised.
    # Their fingerprints invalidate feature passes if CI routing itself changes.
    candidates.update(("scripts/ci_plan.py", "scripts/run_android_regressions.sh",
                       "scripts/run_ui_regressions.sh", "scripts/run_local_full_ci.ps1",
                       ".github/workflows/library.yml"))
    candidates.update(path for path, affected in WORKFLOW_GROUPS.items() if group in affected)
    return sorted(candidates)


def class_test_paths(class_name: str) -> list[str]:
    candidates = [f"app/src/androidTest/java/com/omniplayer/{class_name}.kt"]
    for module in ("core", "magnet", "live", "movie", "network"):
        for source_set in ("androidTest", "test"):
            candidates.extend((
                f"{module}/src/{source_set}/java/com/omniplayer/{class_name}.kt",
                f"{module}/src/{source_set}/java/com/omniplayer/{module}/{class_name}.kt",
            ))
    candidates.append(f"movie/src/androidTest/java/com/omniplayer/movie/{class_name}.kt")
    if class_name == "PublishedSearchRouteResolverTest":
        candidates.append(f"magnet/src/test/java/com/omniplayer/magnet/search/{class_name}.kt")
    return [path for path in dict.fromkeys(candidates) if (ROOT / path).is_file()]


def class_test_path(class_name: str) -> str:
    paths = class_test_paths(class_name)
    if class_name in MIGRATED_JVM_TEST_GROUPS:
        unit_path = next((path for path in paths if "/src/test/" in path), None)
        if unit_path:
            return unit_path
    return next(iter(paths), f"app/src/androidTest/java/com/omniplayer/{class_name}.kt")


def qualified_test_selector(selector: str) -> str:
    class_name, separator, method_name = selector.partition("#")
    method_selector = f"#{method_name}" if separator else ""
    qualified_name = class_name if class_name.startswith("com.omniplayer.") else f"{TEST_PACKAGE_PREFIXES.get(class_name, 'com.omniplayer')}.{class_name}"
    return f"{qualified_name}{method_selector}"


def select_android_tests(paths: list[str], groups: list[str], full: bool) -> list[str]:
    if full or not paths:
        selected = set(SHARED_ANDROID_CLASSES)
        selected.update(set().union(*(ANDROID_CLASSES[group] for group in groups)))
        return sorted(qualified_test_selector(name) for name in selected)
    selected: set[str] = set()
    test_root = "app/src/androidTest/java/com/omniplayer/"
    for path in paths:
        if path.startswith(test_root) and path.endswith(".kt"):
            class_name = Path(path).stem
            if class_name not in MIGRATED_JVM_TEST_GROUPS:
                selected.add(class_name)
            continue
        if path in RUNTIME_UI_SCRIPT_TESTS:
            selected.update(RUNTIME_UI_SCRIPT_TESTS[path])
            continue
        if path in SCRIPT_ANDROID_TESTS:
            selected.update(SCRIPT_ANDROID_TESTS[path])
            continue
        if path.startswith("core/src/main/java/com/omniplayer/core/media/"):
            selected.update(("FullscreenPlaybackControlsTest", "NetworkPlaybackUiTest"))
            continue
        if path.startswith("core/src/test/"):
            continue
        if path.startswith(("magnet/", "live/", "movie/", "network/")):
            group = path.split("/", 1)[0]
            if "/src/test/" in path:
                continue
            if "/src/androidTest/" in path and path.endswith((".kt", ".java")):
                selected.add(Path(path).stem)
                continue
            if "/src/androidTest/" in path:
                continue
            package_prefix = f"{group}/src/main/java/com/omniplayer/{group}/"
            relative = path[len(package_prefix):] if path.startswith(package_prefix) else Path(path).name
            matches = [
                (len(marker), test_selectors)
                for marker, test_selectors in SOURCE_ANDROID_TESTS.get(group, {}).items()
                if marker in relative
            ]
            if matches:
                most_specific = max(length for length, _ in matches)
                selected.update(
                    selector
                    for length, selectors in matches
                    if length == most_specific
                    for selector in selectors
                )
            else:
                selected.update(ANDROID_CLASSES[group])
        elif path in APP_ANDROID_TESTS:
            for class_names in APP_ANDROID_TESTS[path].values():
                selected.update(class_names)
            selected.update(APP_SHARED_ANDROID_TESTS.get(path, ()))
        elif path.startswith("app/src/main/"):
            selected.update(set().union(*(ANDROID_CLASSES[group] for group in groups)))
            selected.update(SHARED_ANDROID_CLASSES)
        elif path in WORKFLOW_TESTS:
            selected.update(WORKFLOW_TESTS[path])
    # A verifier-only change needs its linked instrumentation cases only when
    # its own test contract is tied to an Android acceptance class.
    return sorted(qualified_test_selector(selector) for selector in selected)


def fingerprint(group: str) -> str:
    digest = hashlib.sha256()
    for relative in files_for(group):
        digest.update(relative.encode("utf-8"))
        digest.update(b"\0")
        file_path = ROOT / relative
        digest.update(file_path.read_bytes() if file_path.is_file() else b"<deleted-or-missing>")
        digest.update(b"\0")
    return digest.hexdigest()


def check_fingerprint(check: str, groups: list[str]) -> str:
    script = ROOT / check
    text = script.read_text("utf-8-sig")
    candidates = {check}
    suffix = r"(?:kt|java|xml|gradle\.kts|gradle|properties|json|html|ps1|py|xlsx|sh|yml)"
    for match in re.findall(r"[\"']([^\"']+\." + suffix + r")[\"']", text):
        relative = match.replace("\\", "/")
        if relative.startswith("./"):
            relative = relative[2:]
        candidates.add(relative)
    if len(candidates) == 1:
        # A check with computed paths is conservatively tied to its owning
        # feature source tree, so it cannot be reused after relevant edits.
        for group in groups:
            prefix = MODULES[group][0]
            candidates.update(filter(None, git("ls-files", prefix).splitlines()))
    if check == "scripts/architecture-smoke-check.py":
        for prefix in ("app/", "core/", "live/", "magnet/", "movie/", "network/", "ui-inspector/"):
            candidates.update(filter(None, git("ls-files", prefix).splitlines()))
    elif check == "scripts/check_repository.py":
        candidates.update(filter(None, git("ls-files").splitlines()))
    elif check == "scripts/check_docs.py":
        candidates.update(filter(None, git("ls-files", "docs/").splitlines()))
        candidates.update(filter(None, git("ls-files", "--others", "--exclude-standard", "docs/").splitlines()))
    elif check == "scripts/verify_requirements_workbook.py":
        candidates.update(filter(None, git("ls-files", "docs/").splitlines()))
        candidates.add("scripts/build_requirements_workbook.ps1")
    if check == "scripts/check_repository.py":
        candidates.update(filter(None, git("ls-files", "--others", "--exclude-standard").splitlines()))
    if check in {"scripts/verify_network_ci_contract.py", "scripts/verify_release_pipeline.py"}:
        candidates.update(("scripts/ci_plan.py", "scripts/run_android_regressions.sh",
                           "scripts/run_ui_regressions.sh", "scripts/run_local_full_ci.ps1",
                           ".github/workflows/library.yml"))
    digest = hashlib.sha256()
    for relative in sorted(candidates):
        digest.update(relative.encode("utf-8")); digest.update(b"\0")
        file_path = ROOT / relative
        digest.update(file_path.read_bytes() if file_path.is_file() else b"<deleted-or-missing>"); digest.update(b"\0")
    return digest.hexdigest()


def select_static_checks(paths: list[str], groups: list[str], full: bool) -> list[str]:
    if full:
        checks = set(SHARED_CHECKS)
        for group in groups:
            checks.update(MODULES[group][1:])
        return sorted(checks)
    if not paths and groups:
        checks = set(SHARED_CHECKS)
        for group in groups:
            checks.update(MODULES[group][1:])
        return sorted(check for check in checks if (ROOT / check).is_file())
    checks: set[str] = set()
    for path in paths:
        if path == "scripts/ci_plan.py":
            # The planner has a built-in classification/fingerprint regression suite.
            continue
        elif path == ".github/workflows/library.yml":
            checks.add("scripts/verify_release_pipeline.py")
            checks.add("scripts/verify_network_ci_contract.py")
        elif path == ".github/workflows/refactor-regression.yml":
            checks.add("scripts/verify_release_pipeline.py")
        elif path == "scripts/verify_release_pipeline.py":
            checks.add(path)
        elif path == "scripts/verify_network_ci_contract.py":
            checks.add(path)
        if path.startswith("scripts/verify_") and path.endswith(".py"):
            if path not in RUNTIME_UI_SCRIPT_GROUPS:
                checks.add(path)
        elif path.startswith("docs/") and path.endswith((".html", ".xlsx")):
            checks.add("scripts/check_docs.py")
            if path.endswith(".xlsx"):
                checks.add("scripts/verify_requirements_workbook.py")
        elif path.startswith("scripts/build_requirements_workbook"):
            checks.add("scripts/verify_requirements_workbook.py")
        elif "/src/test/" in path or path.startswith("app/src/androidTest/"):
            continue
        elif path == ".github/workflows/docs.yml":
            checks.add("scripts/check_docs.py")
        elif path.startswith(".github/workflows/"):
            checks.add("scripts/verify_network_ci_contract.py")
        elif path.startswith("magnet/"):
            checks.add("scripts/architecture-smoke-check.py")
            relative = path.lower()
            if "/search/" in relative or "search" in Path(path).name.lower():
                checks.add("scripts/verify_search_adapters.py")
            elif "/player/" in relative or "player" in Path(path).name.lower():
                checks.add("scripts/verify_player_ui.py")
            elif "/engine/" in relative or "torrent" in Path(path).name.lower():
                checks.update(("scripts/verify_torrent_speed_config.py", "scripts/verify_torrent_tuning.py"))
                if Path(path).name in {"TorrentFileDataSource.kt", "TorrentHttpStream.kt"}:
                    checks.add("scripts/verify_streaming_tracks.py")
            elif "/library/" in relative or "task" in Path(path).name.lower():
                checks.add("scripts/verify_task_replay_controls.py")
            else:
                checks.update(MODULES["magnet"][1:])
            if Path(path).name in {"PlayerActivity.kt", "VlcTorrentPlayer.kt", "TrackPreferenceStore.kt"}:
                checks.add("scripts/verify_streaming_tracks.py")
        elif path.startswith("live/"):
            checks.add("scripts/architecture-smoke-check.py")
            relative = path.lower()
            if "/player/" in relative or "player" in Path(path).name.lower():
                checks.add("scripts/verify_player_ui.py")
            elif "settings" in relative or "source" in relative:
                checks.add("scripts/verify_current_iptv_settings.py")
        elif path.startswith("network/"):
            checks.add("scripts/architecture-smoke-check.py")
            name = Path(path).name.lower()
            if "search" in name or "site" in name or "catalog" in name or "mango" in name:
                checks.update(("scripts/verify_network_search_parity.py", "scripts/verify_network_feature.py"))
            elif "player" in name or "media" in name or "episode" in name:
                checks.update(("scripts/verify_episode_public_media.py", "scripts/verify_network_site_pipeline.py"))
            elif "script" in name or "parse" in name:
                checks.update(("scripts/verify_network_userscript_runtime.py", "scripts/verify_network_feature.py"))
            else:
                checks.add("scripts/verify_network_provider_architecture.py")
        elif path.startswith("app/src/main/"):
            checks.add("scripts/architecture-smoke-check.py")
            checks.add("scripts/verify_shared_action_ui.py")
        elif path.startswith("core/src/main/java/com/omniplayer/core/media/"):
            checks.update(("scripts/architecture-smoke-check.py", "scripts/verify_player_ui.py"))
        elif path.startswith(("core/", "gradle/", "ui-inspector/", "build.gradle", "settings.gradle", "gradle.properties")):
            checks.update(SHARED_CHECKS)
        else:
            checks.add("scripts/check_repository.py")
    return sorted(check for check in checks if (ROOT / check).is_file())


def select_ui_checks(paths: list[str], groups: list[str], full: bool = False) -> list[str]:
    if full:
        return sorted({check for group in groups for checks in UI_CHECKS[group].values() for check in checks})
    selected = set()
    for path in paths:
        if path in RUNTIME_UI_SCRIPT_GROUPS:
            selected.add(path)
        elif path.startswith("magnet/"):
            relative = path[len("magnet/src/main/java/com/omniplayer/magnet/"):]
            for marker, checks in UI_CHECKS["magnet"].items():
                if marker in relative:
                    selected.update(checks)
        elif path.startswith("live/"):
            relative = path[len("live/src/main/java/com/omniplayer/live/"):]
            for marker, checks in UI_CHECKS["live"].items():
                if marker in relative:
                    selected.update(checks)
        elif path in APP_ANDROID_TESTS:
            for group in APP_ANDROID_TESTS[path]:
                for checks in UI_CHECKS[group].values():
                    selected.update(checks)
        elif path.startswith("app/src/main/"):
            selected.update(check for group in UI_CHECKS.values() for checks in group.values() for check in checks)
    return sorted(selected)


def requires_video_format_check(paths: list[str], full: bool) -> bool:
    return full or any(
        path == "scripts/verify_video_formats.py" or
        (path.startswith("magnet/") and Path(path).name in {"VlcTorrentPlayer.kt", "TorrentHttpStream.kt"})
        for path in paths
    )


def default_state_dir() -> Path:
    if os.environ.get("OMNI_CI_STATE_DIR"):
        return Path(os.environ["OMNI_CI_STATE_DIR"])
    base = Path(os.environ.get("LOCALAPPDATA", Path.home()))
    return base / "OmniPlayer" / "ci-state"


def load_state(path: Path) -> dict:
    try:
        return json.loads(path.read_text("utf-8"))
    except (OSError, json.JSONDecodeError):
        return {"schema": 1, "passed": {}}


def is_reusable(previous: dict, current_fingerprint: str) -> bool:
    return previous.get("fingerprint") == current_fingerprint and previous.get("result") == "passed"


def record_check_passes(state_path: Path, checks: list[str], fingerprints: dict[str, str]) -> None:
    state = load_state(state_path)
    records = state.setdefault("passed_checks", {})
    for check in checks:
        records[check] = {
            "fingerprint": fingerprints[check], "result": "passed",
            "environment": "github-actions" if os.environ.get("GITHUB_ACTIONS") == "true" else "local",
            "passed_at_utc": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        }
    state_path.parent.mkdir(parents=True, exist_ok=True)
    state_path.write_text(json.dumps(state, ensure_ascii=False, indent=2) + "\n", "utf-8")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=("plan", "record", "test", "checks", "workflow"))
    parser.add_argument("--base", default="HEAD", help="comparison commit; use the release/PR base")
    parser.add_argument("--groups", help="comma-separated groups for recording")
    parser.add_argument("--state", type=Path, default=default_state_dir() / "passes.json")
    args = parser.parse_args()
    paths = changed_paths(args.base)
    groups, full = classify(paths)
    state = load_state(args.state)
    pending, reused = [], []
    app_source_changed = any(path.startswith(("app/src/main/", "app/src/androidTest/")) for path in paths)
    for group in groups:
        key = fingerprint(group)
        previous = state.get("passed", {}).get(group, {})
        (reused if is_reusable(previous, key) and not app_source_changed and not full else pending).append(group)
    full = full or (not paths and len(pending) == len(MODULES))
    execution_groups = groups if paths or full else pending
    check_groups = groups if not paths and not full else execution_groups
    checks = select_static_checks(paths, check_groups, full)
    check_state = state.get("passed_checks", {})
    run_checks, reused_checks = [], []
    check_fingerprints = {}
    for check in sorted(checks):
        key = check_fingerprint(check, groups)
        check_fingerprints[check] = key
        previous = check_state.get(check, {})
        (reused_checks if is_reusable(previous, key) else run_checks).append(check)
    android_tests = select_android_tests(paths, execution_groups, full)
    ui_checks = select_ui_checks(paths, execution_groups, full)
    output_data = {"changed_paths": paths, "groups": groups, "full_suite": full,
              "run_groups": pending, "reused_groups": reused,
              "fingerprints": {group: fingerprint(group) for group in groups},
              "static_checks": run_checks, "reused_checks": reused_checks,
              "check_fingerprints": check_fingerprints,
              "android_tests": android_tests, "ui_checks": ui_checks,
              "run_android": bool(android_tests),
              "video_format_check": requires_video_format_check(paths, full)}
    if args.command == "test":
        return self_test()
    if args.command == "checks":
        code = self_test()
        if code:
            return code
        for check in output_data["static_checks"]:
            print(f"CI CHECK {check}", flush=True)
            result = subprocess.run([sys.executable, str(ROOT / check)], cwd=ROOT)
            if result.returncode:
                return result.returncode
        record_check_passes(args.state, output_data["static_checks"], check_fingerprints)
        return 0
    if args.command == "workflow":
        output_path = os.environ.get("GITHUB_OUTPUT")
        if not output_path:
            parser.error("workflow command requires GITHUB_OUTPUT")
        with open(output_path, "a", encoding="utf-8") as output_file:
            output_file.write(f"run_groups={','.join(pending)}\n")
            output_file.write(f"groups={','.join(groups)}\n")
            output_file.write(f"reused_groups={','.join(reused)}\n")
            output_file.write(f"run_checks={','.join(run_checks)}\n")
            output_file.write(f"reused_checks={','.join(reused_checks)}\n")
            output_file.write(f"full_suite={'true' if full else 'false'}\n")
            output_file.write(f"android_tests={','.join(output_data['android_tests'])}\n")
            output_file.write(f"ui_checks={','.join(output_data['ui_checks'])}\n")
            output_file.write(f"run_android={'true' if output_data['run_android'] else 'false'}\n")
            output_file.write(f"video_format_check={'true' if output_data['video_format_check'] else 'false'}\n")
        print(json.dumps(output_data, ensure_ascii=False, indent=2))
        return 0
    if args.command == "record":
        selected_groups = ([group for group in args.groups.split(",") if group] if args.groups is not None else groups)
        for group in selected_groups:
            if group not in MODULES:
                parser.error(f"unknown group: {group}")
            state.setdefault("passed", {})[group] = {
                "fingerprint": fingerprint(group), "result": "passed",
                "environment": "github-actions" if os.environ.get("GITHUB_ACTIONS") == "true" else "local",
                "passed_at_utc": datetime.now(timezone.utc).isoformat(timespec="seconds"),
            }
        for check in run_checks:
            state.setdefault("passed_checks", {})[check] = {
                "fingerprint": check_fingerprints[check], "result": "passed",
                "environment": "github-actions" if os.environ.get("GITHUB_ACTIONS") == "true" else "local",
                "passed_at_utc": datetime.now(timezone.utc).isoformat(timespec="seconds"),
            }
        args.state.parent.mkdir(parents=True, exist_ok=True)
        args.state.write_text(json.dumps(state, ensure_ascii=False, indent=2) + "\n", "utf-8")
        print(f"Recorded successful CI groups in {args.state}")
        return 0
    print(json.dumps(output_data, ensure_ascii=False, indent=2))
    return 0


def self_test() -> int:
    cases = [
        (["magnet/src/main/X.kt"], (["magnet"], False)),
        (["live/src/main/X.kt"], (["live"], False)),
        (["network/src/main/X.kt"], (["network"], False)),
        (["network/src/main/X.kt", "magnet/src/main/Y.kt"], (["magnet", "network"], False)),
        (["core/src/main/java/com/omniplayer/core/media/PlayerUi.kt"], (["magnet", "movie", "network"], False)),
        (["core/src/test/java/com/omniplayer/FullscreenPlaybackGestureTest.kt"], (["magnet"], False)),
        (["core/src/test/java/com/omniplayer/DisplaySettingsColorTest.kt"], (["magnet"], False)),
        (["core/src/main/java/com/omniplayer/core/ui/OmniActions.kt"], (["magnet", "live", "movie", "network"], False)),
        (["scripts/ci_plan.py"], ([], False)),
        ([".github/workflows/library.yml"], ([], False)),
        ([".github/workflows/refactor-regression.yml"], ([], False)),
        (["app/src/main/java/com/omniplayer/MainActivity.kt"], (["magnet", "live", "network", "movie"], False)),
        (["network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt"], (["network"], False)),
        (["scripts/verify_network_feature.py"], ([], False)),
        (["scripts/verify_search_pages.py"], (["magnet"], False)),
        (["docs/ci-selection.html"], ([], False)),
        (["network/src/androidTest/java/com/omniplayer/NetworkPlaybackUiTest.kt"], (["network"], False)),
        (["network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt"], (["network"], False)),
        ([".github/workflows/pagination.yml"], (["magnet"], False)),
        ([".github/workflows/docs.yml"], ([], False)),
    ]
    for paths, expected in cases:
        actual = classify(paths)
        if actual != expected:
            print(f"FAIL classify {paths}: {actual} != {expected}")
            return 1
    if not is_reusable({"fingerprint": "same", "result": "passed"}, "same"):
        print("FAIL unchanged successful test must be reused")
        return 1
    if is_reusable({"fingerprint": "old", "result": "passed"}, "new"):
        print("FAIL changed input fingerprint must rerun")
        return 1
    if is_reusable({"fingerprint": "same", "result": "failed"}, "same"):
        print("FAIL failed test must never be reused")
        return 1
    network_logic_sources = (
        "NetworkSiteSearchAdapters.kt", "NetworkSites.kt", "NetworkCatalog.kt",
        "NetworkModels.kt", "NetworkMediaCandidates.kt", "NetworkEpisodeDisplay.kt", "NetworkMediaResolver.kt",
        "NetworkNormalVideoProcessor.kt", "NetworkVipVideoProcessor.kt", "NetworkParseSources.kt",
        "NetworkPlaybackActivityMonitor.kt",
    )
    for source in network_logic_sources:
        selected = select_android_tests(
            [f"network/src/main/java/com/omniplayer/network/{source}"], ["network"], False
        )
        if selected:
            print(f"FAIL code-only network source {source} must use JVM module tests, not app instrumentation: {selected}")
            return 1
    if select_android_tests(
        ["network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt"], ["network"], False
    ) != ["com.omniplayer.NetworkBilibiliLiveAcceptanceTest", "com.omniplayer.NetworkPlaybackUiTest"]:
        print("FAIL native player screen changes must retain targeted Activity/player coverage")
        return 1
    for source in (
        "CacheCoverage.kt", "TaskLanePolicy.kt", "TaskListSortPolicy.kt",
        "search/MagnetResourceFormat.kt", "engine/StoredDataPolicy.kt",
        "engine/PlaybackSelectionPolicy.kt", "engine/TaskDownloadStatePolicy.kt",
        "engine/TaskFilePathPolicy.kt", "player/CachePlaybackPolicy.kt",
    ):
        selected = select_android_tests(
            [f"magnet/src/main/java/com/omniplayer/magnet/{source}"], ["magnet"], False
        )
        if selected:
            print(f"FAIL pure magnet policy {source} must route to JVM module tests: {selected}")
            return 1
    torrent_task_tests = select_android_tests(
        ["magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt"], ["magnet"], False
    )
    migrated_task_tests = {
        "com.omniplayer.TaskLanePolicyTest", "com.omniplayer.PlaybackSelectionTest"
    }
    if set(torrent_task_tests) & migrated_task_tests:
        print(f"FAIL TorrentTasks policy assertions must stay on JVM: {set(torrent_task_tests) & migrated_task_tests}")
        return 1
    if select_android_tests(
        ["live/src/main/java/com/omniplayer/live/player/LiveVideoLayoutPolicy.kt"], ["live"], False
    ):
        print("FAIL pure Live layout math must use JVM module tests")
        return 1
    for source, group in (
        ("IptvM3uParser.kt", "live"),
        ("IptvPlaylistPolicy.kt", "live"),
        ("NetworkModels.kt", "network"),
    ):
        selected = select_android_tests(
            [f"{group}/src/main/java/com/omniplayer/{group}/{source}"], [group], False
        )
        if selected:
            print(f"FAIL pure parser/model source {source} must use JVM module tests: {selected}")
            return 1
    for migrated_class in MIGRATED_JVM_TEST_GROUPS:
        test_path = class_test_path(migrated_class)
        if select_android_tests([test_path], [MIGRATED_JVM_TEST_GROUPS[migrated_class]], False):
            print(f"FAIL migrated JVM test {migrated_class} must not run on Android")
            return 1
        if classify([test_path])[0] != [MIGRATED_JVM_TEST_GROUPS[migrated_class]]:
            print(f"FAIL migrated test edits must select their owning JVM module: {migrated_class}")
            return 1
    asset_path = "magnet/src/main/assets/magnet-search.js"
    if classify([asset_path])[0] != ["magnet"]:
        print("FAIL magnet search asset must not invalidate unrelated app features")
        return 1
    if select_android_tests([asset_path], ["magnet"], False) != ["com.omniplayer.SearchAdapterWebViewTest"]:
        print("FAIL magnet search JavaScript must run only its browser bridge smoke test")
        return 1
    shared_player_tests = select_android_tests(
        ["core/src/main/java/com/omniplayer/core/media/PlayerUi.kt"], ["magnet", "movie", "network"], False
    )
    if set(shared_player_tests) != {"com.omniplayer.FullscreenPlaybackControlsTest", "com.omniplayer.NetworkPlaybackUiTest"}:
        print(f"FAIL shared player controls must select only their actual consumers: {shared_player_tests}")
        return 1
    if classify(["scripts/ci_plan.py", ".github/workflows/library.yml", "docs/ci-selection.html"])[1]:
        print("FAIL CI planner and release documentation changes must not request full product regression")
        return 1
    if select_android_tests(["network/src/androidTest/java/com/omniplayer/NetworkPlaybackUiTest.kt"], ["network"], False) != ["com.omniplayer.NetworkPlaybackUiTest"]:
        print("FAIL one Android test file must select only its own test class")
        return 1
    if select_android_tests(["network/src/androidTest/assets/adaptive-sample.ts"], ["network"], False):
        print("FAIL Android test assets must not be selected as instrumentation classes")
        return 1
    common_settings_tests = select_android_tests(
        ["app/src/main/java/com/omniplayer/settings/SettingsActivity.kt"], ["magnet", "live", "movie", "network"], False
    )
    if not set(f"com.omniplayer.{name}" for name in SHARED_ANDROID_CLASSES).issubset(common_settings_tests):
        print("FAIL shared settings and update instrumentation tests must be selected for settings source changes")
        return 1
    all_registered_android_tests = set(SHARED_ANDROID_CLASSES).union(
        *(set(names) for names in ANDROID_CLASSES.values())
    )
    full_android_tests = set(select_android_tests([], ["magnet", "live", "movie", "network"], True))
    if not full_android_tests >= {qualified_test_selector(name) for name in all_registered_android_tests}:
        print("FAIL full regression selection must include every registered Android test")
        return 1
    if "com.omniplayer.MovieDefaultSourcePlaybackAcceptanceTest" not in full_android_tests:
        print("FAIL full regression selection must include default movie source playback acceptance")
        return 1
    migrated_android_names = {f"com.omniplayer.{name}" for name in MIGRATED_JVM_TEST_GROUPS}
    if full_android_tests & migrated_android_names:
        print(f"FAIL migrated JVM cases must stay out of full Android regression: {full_android_tests & migrated_android_names}")
        return 1
    if select_android_tests(["network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt"], ["network"], False):
        print("FAIL JVM unit-test edits must not start an Android emulator")
        return 1
    if select_static_checks(["scripts/verify_network_feature.py"], [], False) != ["scripts/verify_network_feature.py"]:
        print("FAIL static verifier-only change must not fan out to feature suites")
        return 1
    live_player_checks = select_static_checks(
        ["live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt"], ["live"], False
    )
    if "scripts/verify_player_ui.py" not in live_player_checks or "scripts/verify_live_settings_ui.py" in live_player_checks:
        print(f"FAIL live player source must use static player checks, not emulator settings screenshots: {live_player_checks}")
        return 1
    live_settings_checks = select_static_checks(
        ["live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt"], ["live"], False
    )
    if "scripts/verify_current_iptv_settings.py" not in live_settings_checks or "scripts/verify_live_settings_ui.py" in live_settings_checks:
        print(f"FAIL live settings static checks must stay separate from emulator screenshots: {live_settings_checks}")
        return 1
    streaming_source_checks = select_static_checks(
        ["magnet/src/main/java/com/omniplayer/magnet/engine/TorrentFileDataSource.kt"], ["magnet"], False
    )
    if "scripts/verify_streaming_tracks.py" not in streaming_source_checks:
        print(f"FAIL torrent data-source changes must run the workbook-linked streaming verifier: {streaming_source_checks}")
        return 1
    track_store_tests = select_android_tests(
        ["magnet/src/main/java/com/omniplayer/magnet/player/TrackPreferenceStore.kt"], ["magnet"], False
    )
    if track_store_tests != ["com.omniplayer.CachePlaybackPolicyTest#audioAndSubtitlePreferencesPersistIndependentlyPerTorrentFile"]:
        print(f"FAIL track preference changes must select only the workbook-linked preference test: {track_store_tests}")
        return 1
    if select_static_checks(["docs/ci-selection.html"], [], False) != ["scripts/check_docs.py"]:
        print("FAIL one documentation edit must only run documentation checks")
        return 1
    if select_ui_checks(["magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchUi.kt"], ["magnet"]) != ["scripts/verify_dobt_subtitle_search.py", "scripts/verify_search_pages.py"]:
        print("FAIL magnet search UI change must not fan out to player or task UI checks")
        return 1
    search_ui_static_checks = select_static_checks(
        ["magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchUi.kt"], ["magnet"], False
    )
    if "scripts/verify_search_pages.py" in search_ui_static_checks:
        print("FAIL device-based pagination UI verifier must not run in the static-check job")
        return 1
    if select_ui_checks(["network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt"], ["network"]):
        print("FAIL network search logic must not invoke unrelated UI scripts")
        return 1
    if select_ui_checks(["scripts/verify_search_pages.py"], ["magnet"]) != ["scripts/verify_search_pages.py"]:
        print("FAIL changed runtime UI verifier must be routed to the device runner")
        return 1
    if select_android_tests(["scripts/verify_search_pages.py"], ["magnet"], False) != ["com.omniplayer.SearchAdapterWebViewTest"]:
        print("FAIL changed runtime UI verifier must select only its minimal app setup test")
        return 1
    streaming_tests = select_android_tests(["scripts/verify_streaming_tracks.py"], ["magnet"], False)
    expected_streaming_tests = {
        "com.omniplayer.CachePlaybackPolicyTest#audioAndSubtitlePreferencesPersistIndependentlyPerTorrentFile",
        "com.omniplayer.LifecycleAndTaskDeletionTest#startupTailProbeRemainsValidForMkvMp4AviAndOtherContainers",
    }
    if set(streaming_tests) != expected_streaming_tests:
        print(f"FAIL streaming verifier must select its two workbook-linked test methods: {streaming_tests}")
        return 1
    data_source_tests = select_android_tests(
        ["magnet/src/main/java/com/omniplayer/magnet/engine/TorrentFileDataSource.kt"], ["magnet"], False
    )
    expected_data_source_tests = [
        "com.omniplayer.CachePlaybackPolicyTest#everyContainerDefersOnlyDistantTailProbesUntilFirstFrame",
        "com.omniplayer.LifecycleAndTaskDeletionTest#startupTailProbeRemainsValidForMkvMp4AviAndOtherContainers",
    ]
    if data_source_tests != expected_data_source_tests:
        print(f"FAIL torrent data-source changes must select only the two container streaming cases: {data_source_tests}")
        return 1
    if requires_video_format_check(["magnet/src/main/java/com/omniplayer/magnet/engine/TorrentFileDataSource.kt"], False):
        print("FAIL torrent data-source changes must not trigger the broad codec matrix")
        return 1
    if not requires_video_format_check(["magnet/src/main/java/com/omniplayer/magnet/engine/TorrentHttpStream.kt"], False):
        print("FAIL torrent stream changes must retain real container playback checks")
        return 1
    network_inputs = files_for("network")
    if any(path.startswith(("magnet/", "live/")) for path in network_inputs):
        print("FAIL network fingerprints must not include unrelated feature source")
        return 1
    if ".github/workflows/pagination.yml" in network_inputs:
        print("FAIL network fingerprints must not include unrelated magnet CI")
        return 1
    if "scripts/ci_plan.py" not in network_inputs or ".github/workflows/library.yml" not in network_inputs:
        print("FAIL feature fingerprints must include shared test-routing logic")
        return 1
    print("PASS granular CI routing, verifier isolation, and unchanged-pass reuse")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
