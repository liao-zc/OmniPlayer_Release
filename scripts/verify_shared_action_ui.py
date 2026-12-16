from pathlib import Path
import re

def source(path):
 text=(root/path).read_text("utf-8")
 return re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1),16)), text)
root=Path('.')
checks={
 'shared button defines consistent 48dp size and rounded shape': 'modifier = modifier.height(48.dp)' in source('core/src/main/java/com/omniplayer/core/ui/OmniActions.kt') and 'RoundedCornerShape(12.dp)' in source('core/src/main/java/com/omniplayer/core/ui/OmniActions.kt'),
 'shared bottom nav centralizes icon and label sizing': 'modifier = Modifier.size(24.dp)' in source('core/src/main/java/com/omniplayer/core/ui/OmniActions.kt') and 'MaterialTheme.typography.labelMedium' in source('core/src/main/java/com/omniplayer/core/ui/OmniActions.kt'),
 'magnet and network use the shared bottom navigation': all('OmniBottomNavigation' in source(p) for p in ['app/src/main/java/com/omniplayer/MainActivity.kt','network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt']),
 'settings and source action screens use the shared action button': all('OmniActionButton' in source(p) for p in ['app/src/main/java/com/omniplayer/settings/SettingsActivity.kt','live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt','magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt','network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt']),
 'requested named operations are migrated': 'OmniActionButton' in source('magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt') and '\u6dfb\u52a0\u641c\u7d22\u5f15\u64ce' in source('magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt') and '\u4fdd\u5b58\u78c1\u64ad\u8bbe\u7f6e' not in source('app/src/main/java/com/omniplayer/settings/SettingsActivity.kt') and 'OmniManagedEntryCard' in source('network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt') and 'onDelete =' in source('network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt') and 'Icons.Default.Delete' in source('core/src/main/java/com/omniplayer/core/ui/OmniActions.kt') and 'saveEntries(updated)' in source('live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt') and 'Text("\u4fdd\u5b58")' in source('live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt'),
}
for name,ok in checks.items():
 print(('PASS' if ok else 'FAIL')+' '+name)
if not all(checks.values()): raise SystemExit(1)
