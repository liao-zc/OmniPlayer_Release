#!/usr/bin/env python3
"""Keep feature implementation independent and test fixtures out of production."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
FEATURES = ("magnet", "live", "network", "movie")
FEATURE_DEPENDENCIES = {"core", "media"}
FEATURE_PACKAGE = re.compile(r"^\s*import\s+(?:static\s+)?com\.omniplayer\.(magnet|live|network|movie)(?:\.|\s|$)", re.MULTILINE)
PROJECT_DEPENDENCY = re.compile(r'project\(\s*":([a-zA-Z0-9_-]+)"\s*\)')
TEST_TERMS = ("少年包青天", "我是歌手", "中国好声音", "蜘蛛侠", "Spider-Man")

failures = []
shared_dependencies = set(PROJECT_DEPENDENCY.findall((ROOT / "media" / "build.gradle.kts").read_text(encoding="utf-8")))
if shared_dependencies != {"core"}:
    failures.append(f"media: shared module dependencies must be core only; found {sorted(shared_dependencies)}")
for source in (ROOT / "media" / "src/main").rglob("*.kt"):
    imported_features = set(FEATURE_PACKAGE.findall(source.read_text(encoding="utf-8")))
    if imported_features:
        failures.append(f"{source.relative_to(ROOT)}: shared module imports feature code {sorted(imported_features)}")

for feature in FEATURES:
    module = ROOT / feature
    gradle_file = module / "build.gradle.kts"
    dependencies = set(PROJECT_DEPENDENCY.findall(gradle_file.read_text(encoding="utf-8")))
    if "core" not in dependencies or not dependencies.issubset(FEATURE_DEPENDENCIES):
        failures.append(f"{feature}: feature modules may depend only on core and shared media; found {sorted(dependencies)}")

    for source in (module / "src/main").rglob("*"):
        if not source.is_file():
            continue
        parts = {part.lower() for part in source.relative_to(module).parts}
        if any(token in part for part in parts for token in ("github", "catvod")):
            failures.append(f"{feature}: upstream-specific path name: {source.relative_to(ROOT)}")
        if source.suffix not in {".kt", ".java"}:
            continue
        text = source.read_text(encoding="utf-8")
        other_features = {name for name in FEATURE_PACKAGE.findall(text) if name != feature}
        if other_features:
            failures.append(f"{source.relative_to(ROOT)}: imports other features {sorted(other_features)}")
        if any(term in text for term in TEST_TERMS):
            failures.append(f"{source.relative_to(ROOT)}: test search phrase found in production source")

if failures:
    raise SystemExit("Feature boundary check failed:\n" + "\n".join(failures))
print("Feature boundary check passed: features use only core/shared media, media depends only on core, and test phrases stay in tests.")
