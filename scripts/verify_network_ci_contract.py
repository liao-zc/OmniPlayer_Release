from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8", errors="strict")

workflow = read(".github/workflows/network-site-acceptance.yml")
adapter_workflow = read(".github/workflows/network-adapters.yml")
ui_test = read("network/src/androidTest/java/com/omniplayer/NetworkPlaybackUiTest.kt")
web_player = read("network/src/main/java/com/omniplayer/network/NetworkNormalVideoProcessor.kt")
search_test = read("network/src/androidTest/java/com/omniplayer/NetworkSearchParityAcceptanceTest.kt")
gradle_properties = read("gradle.properties")
fingerprint_helper = read("scripts/github_fingerprints.ps1")

checks = {
    "self-hosted Actions verifies exact source commit, installed SDK and cached Gradle, and isolated configured AVD": "runs-on: [self-hosted, Windows, X64, omniplayer-release]" in workflow and "Seed the exact remote source tree" in workflow and "sourceCommit -ne $env:GITHUB_SHA" in workflow and "$testedCommit -ne $env:GITHUB_SHA" in workflow and "git -C $source worktree add --detach $destination $env:GITHUB_SHA" in workflow and "Use the installed Android SDK" in workflow and "Verify installed Android SDK packages" in workflow and "gradle-8.13-bin" in workflow and "Gradle 8.13 is not installed or cached" in workflow and "setup-gradle@v4" not in workflow and "ACCEPTANCE_AVD=$avd" in workflow and "-read-only" in workflow and "sdkmanager" not in workflow and ("adb shell am instrument -w -r" in workflow or "'shell','am','instrument','-w','-r'" in workflow),
    "acceptance token has read-only access to prior Actions run evidence": "actions: read" in workflow,
    "acceptance avoids quota-bound artifacts and writes pass markers to shared workspace": "upload-artifact" not in workflow and "acceptance-results-$env:GITHUB_RUN_ID.txt" in workflow and "if ($env:GITHUB_STEP_SUMMARY -and" in workflow,
    "unchanged player controls require a verified prior pass and matching source fingerprints": all(token in workflow for token in ("reuse_verified_player_controls_from_run", "type: string", "OK \\((\\d+) tests\\)", "gh run view $priorRunId --repo $env:GITHUB_REPOSITORY --log", "priorHeadSha", "priorWorkflowId", "controlSourceChanges.Count -gt 0", "reused unchanged fullscreen controls")),
    "unchanged network-player UI tests are reused only after a verified prior pass and matching UI fingerprints": all(token in workflow for token in ("reuse_verified_network_player_ui_from_run", "NetworkPlaybackUiTest", "OK \\(4 tests\\)", "uiSourceChanges.Count -gt 0", "reused unchanged network-player UI tests")),
    "previous APKs and unit-test pass are reused only when build source fingerprints are unchanged": "diff --name-only $oldCommit HEAD" in workflow and "buildChanges.Count -eq 0" in workflow and "unchanged app/core/magnet/live/network module tests" in workflow,
    "verified APKs and module tests are reused without running Gradle again when both APKs are present": all(token in workflow for token in ("$mainApk = Join-Path $PWD.Path", "$testApk = Join-Path $PWD.Path", "Reusing the verified app APKs and unchanged app/core/magnet/live/network module tests.", "if ((Test-Path -LiteralPath $mainApk) -and (Test-Path -LiteralPath $testApk))")),
    "remote network CI jobs use isolated per-attempt worktrees and correctly rooted read-only dependency cache": all(token in workflow for token in ("github.run_attempt", "release-work-$env:GITHUB_RUN_ID-$env:GITHUB_RUN_ATTEMPT", "Join-Path $env:USERPROFILE '.gradle\\caches'", "GRADLE_RO_DEP_CACHE", "diff --name-only $oldCommit HEAD", "buildChanges.Count -eq 0")) and all(token in adapter_workflow for token in ("github.run_attempt", "network-ci-$env:GITHUB_RUN_ID-$env:GITHUB_RUN_ATTEMPT", "git clone --shared --branch omni-sync-main")) and "Remove-Item -LiteralPath $destination -Recurse" not in (workflow + adapter_workflow),
    "hosted run includes five-site, selected-episode playback and shared player controls": all(name in workflow for name in ("NetworkSearchParityAcceptanceTest", "NetworkBilibiliLiveAcceptanceTest", "FullscreenPlaybackControlsTest", "FullscreenPlaybackGestureTest")),
    "instrumentation accepts only a complete passing AndroidJUnitRunner result, independent of adb wrapper exit status": "app-debug-androidTest.apk" in workflow and workflow.count("Android acceptance group passed:") >= 1 and "adb logcat -d" in workflow and "successfulInstrumentation" in workflow and "INSTRUMENTATION_CODE: -1" in workflow and "OK \\(\\d+ tests?\\)" in workflow and "FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_STATUS_CODE: -2" in workflow and "& gradle --stop" in workflow and "-memory 3072 -cores 6" in workflow and "-gpu auto" in workflow and "Invoke-BoundedAdb" in workflow and "device list" in workflow and "org.gradle.jvmargs=-Xmx1024m" in gradle_properties and "-Xmx512m" not in workflow and "Write-Output $_" in workflow and "WaitForExit(420000)" in workflow,
    "failed and timed-out provider/query cases are buffered, diagnosed, and do not stop the matrix": all(token in workflow for token in ("$acceptanceFailed = $false", "$acceptanceFailed = $true", "$acceptanceResults = [System.Collections.Generic.List[string]]::new()", "$acceptanceResults.Add(\"Android acceptance group timed out after 7 minutes", "WaitForExit(15000)", "NetworkEpisodeProbe", "[System.IO.File]::WriteAllLines($resultFile, $acceptanceResults", "if ($acceptanceFailed) { throw")) and "throw \"Android instrumentation timed out after 7 minutes" not in workflow,
    "unchanged module and player-control tests are reused using feature-source fingerprints": all(token in workflow for token in ("reuse_verified_module_tests_from_run", "acceptance-module-tests-reusable.txt", "assembleDebugAndroidTest", "network/src/main", "network/src/test", "network/build.gradle.kts", "$moduleTestRoots | Where-Object", "$changedPath.StartsWith", "moduleSourceChanges.Count -eq 0", "controlSourcePaths", "controlSourceChanges.Count -gt 0")),
    "fingerprint comparisons use GitHub object metadata for API-created commits": "scripts/github_fingerprints.ps1" in workflow and workflow.count(". scripts/github_fingerprints.ps1") == 2 and "repos/$env:GITHUB_REPOSITORY/compare/$BaseCommit...$HeadCommit" in fingerprint_helper,
    "live-site emulator networking uses the checked-in CONNECT proxy": "scripts/search_test_proxy.py" in workflow and "adb reverse tcp:18888 tcp:18888" in workflow and "networkProxyPort" in workflow and ("-e networkProxyPort 18888" in workflow or "'networkProxyPort','18888'" in workflow),
    "website picker automation matches selected labels with checkmarks": 'removePrefix("\\u2713 ") == label' in ui_test,
    "site-query acceptance verifies search, detail, complete episodes and in-app playback": "testSites.size * testQueries.size * 3" in search_test and "assertBuiltInPlayback" in search_test and "onRenderedFirstFrame" in search_test,
    "one self-hosted run covers seven 全网视频 parsers across three queries with source evidence": all(token in workflow for token in ("all_network_parser_matrix", "timeout-minutes: 360", "'jx-aibox','jx-lxyy','jx-qige','jx-txnq','jx-789','jx-bingdou','jx-qilin'", "@{ Site = 'wsyzy'; Query = $queryId; Parser = $parserId; Test = '' }", "'networkParserSource',$target.Parser")) and all(token in search_test for token in ("NetworkParseSources.select(context, selectedParserId)", "The requested 全网视频 parser is selected", "requestedParser=$parserSourceId usedSource=${playbackSourceId.get()}", "selected parser produced no source identity")),
    "optional popups are dismissed while required login and membership gates remain visible": all(token in web_player for token in ('[class*="download"]', "requiresLogin", "if(requiresLogin){", "login required", "continue without login", "control.click()")) and "submit()" not in web_player,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Network CI contract failed: " + "; ".join(failed))
