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
               "scripts/verify_task_replay_controls.py", "scripts/verify_v0429.py",
               "scripts/verify_v0430.py", "scripts/verify_v0434.py", "scripts/verify_v0435.py",
               "scripts/verify_v0437.py", "scripts/verify_v0438.py"),
    "live": ("live/", "scripts/verify_current_iptv_settings.py"),
    "network": ("network/", "scripts/verify_current_network_playback.py",
                "scripts/verify_network_userscript_runtime.py",
                "scripts/verify_network_site_pipeline.py", "scripts/verify_episode_public_media.py",
                "scripts/verify_network_search_parity.py", "scripts/verify_network_provider_architecture.py",
                "scripts/verify_network_feature.py"),
}
SHARED_PREFIXES = ("core/", "app/", "gradle/", ".github/", "scripts/", "ui-inspector/",
                   "build.gradle", "settings.gradle", "gradle.properties", "gradlew", "gradle/wrapper/")
SHARED_CHECKS = ("scripts/architecture-smoke-check.py", "scripts/verify_shared_action_ui.py",
                 "scripts/check_repository.py", "scripts/check_docs.py", "scripts/verify_release_notes.py",
                 "scripts/verify_requirements_workbook.py", "scripts/verify_release_pipeline.py",
                 "scripts/verify_requested_updates.py", "scripts/verify_current_revision.py",
                 "scripts/verify_cache_replay_rotation.py", "scripts/verify_recent_requirements.py", "scripts/verify_update_flow.py",
                 "scripts/verify_update_fallback.py", "scripts/verify_user_data_retention.py")
ANDROID_CLASSES = {
    "magnet": ("SearchAdapterWebViewTest", "SearchEngineStoreTest", "ResourceFormatTest",
               "CachePlaybackPolicyTest", "CacheCoverageTest", "TaskLanePolicyTest",
               "TaskListSortPolicyTest", "PlaybackSelectionTest", "FullscreenPlaybackControlsTest",
               "FullscreenPlaybackGestureTest", "LifecycleAndTaskDeletionTest", "UserMagnetAcceptanceTest",
               "MagnetSettingsEncodingTest", "CompletedStoredDataTest", "LegacyTaskAndDownloadPolicyTest",
               "CloudAviPlaybackTest"),
    "live": ("IptvPlaylistParserTest", "IptvWatchHistoryTest", "LiveVideoLayoutPolicyTest"),
    "network": ("NetworkPlaybackUiTest", "NetworkSearchParityAcceptanceTest", "NetworkBilibiliLiveAcceptanceTest"),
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
    paths.update(filter(None, git("diff", "--name-only").splitlines()))
    paths.update(filter(None, git("diff", "--cached", "--name-only").splitlines()))
    untracked = git("ls-files", "--others", "--exclude-standard").splitlines()
    paths.update(untracked)
    return sorted(paths)


def classify(paths: list[str]) -> tuple[list[str], bool]:
    if not paths:
        # With no source delta, evaluate each group's fingerprint independently:
        # only groups with no matching successful pass remain pending.
        return ["magnet", "live", "network"], False
    if any(path.startswith(SHARED_PREFIXES) or path.endswith((".toml", ".properties")) for path in paths):
        return ["magnet", "live", "network"], True
    groups = [name for name, mapping in MODULES.items() if any(path.startswith(mapping[0]) for path in paths)]
    if not groups:
        return ["magnet", "live", "network"], True
    return groups, False


def files_for(group: str) -> list[str]:
    prefix = MODULES[group][0]
    candidates = set(filter(None, git("ls-files", prefix).splitlines()))
    candidates.update(filter(None, git("ls-files", "--others", "--exclude-standard", prefix).splitlines()))
    # Every feature depends on the app shell, shared core, build configuration,
    # and CI harness. Feature directories remain isolated from one another.
    for shared in ("app/", "core/", "gradle/", "scripts/"):
        candidates.update(filter(None, git("ls-files", shared).splitlines()))
        candidates.update(filter(None, git("ls-files", "--others", "--exclude-standard", shared).splitlines()))
    candidates.update(path for path in ("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew") if (ROOT / path).exists())
    candidates.update(MODULES[group][1:])
    candidates.update(SHARED_CHECKS)
    # Always include the planner and its self-test in the shared fingerprint.
    candidates.update(("scripts/ci_plan.py", "scripts/test_ci_plan.py", "scripts/run_android_regressions.sh",
                       "scripts/run_ui_regressions.sh", "scripts/run_local_full_ci.ps1",
                       "scripts/verify_video_formats.py"))
    candidates.update(filter(None, git("ls-files", ".github/workflows/").splitlines()))
    return sorted(candidates)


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
        for prefix in ("app/", "core/", "live/", "magnet/", "network/", "ui-inspector/"):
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
    candidates.update(("scripts/ci_plan.py", "scripts/run_android_regressions.sh",
                       "scripts/run_ui_regressions.sh", "scripts/run_local_full_ci.ps1"))
    candidates.update(filter(None, git("ls-files", ".github/workflows/").splitlines()))
    digest = hashlib.sha256()
    for relative in sorted(candidates):
        digest.update(relative.encode("utf-8")); digest.update(b"\0")
        file_path = ROOT / relative
        digest.update(file_path.read_bytes() if file_path.is_file() else b"<deleted-or-missing>"); digest.update(b"\0")
    return digest.hexdigest()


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
    for group in groups:
        key = fingerprint(group)
        previous = state.get("passed", {}).get(group, {})
        (reused if is_reusable(previous, key) else pending).append(group)
    full = full or (not paths and len(pending) == len(MODULES))
    if full:
        checks = set(SHARED_CHECKS)
        for group in groups:
            checks.update(MODULES[group][1:])
    elif groups:
        checks = {"scripts/architecture-smoke-check.py", "scripts/check_repository.py", "scripts/check_docs.py"}
        for group in groups:
            checks.update(MODULES[group][1:])
    else:
        checks = set()
    check_state = state.get("passed_checks", {})
    run_checks, reused_checks = [], []
    check_fingerprints = {}
    for check in sorted(checks):
        key = check_fingerprint(check, groups)
        check_fingerprints[check] = key
        previous = check_state.get(check, {})
        (reused_checks if is_reusable(previous, key) else run_checks).append(check)
    output_data = {"changed_paths": paths, "groups": groups, "full_suite": full,
              "run_groups": pending, "reused_groups": reused,
              "fingerprints": {group: fingerprint(group) for group in groups},
              "static_checks": run_checks, "reused_checks": reused_checks,
              "check_fingerprints": check_fingerprints,
              "android_classes": sorted(f"com.omniplayer.{name}" for name in set().union(*(ANDROID_CLASSES[g] for g in pending)))}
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
            output_file.write(f"android_classes={','.join(output_data['android_classes'])}\n")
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
        (["core/src/main/X.kt"], (["magnet", "live", "network"], True)),
        ([".github/workflows/library.yml"], (["magnet", "live", "network"], True)),
        (["app/src/main/java/com/omniplayer/MainActivity.kt"], (["magnet", "live", "network"], True)),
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
    print("PASS CI change-scope and unchanged-pass reuse classification")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
