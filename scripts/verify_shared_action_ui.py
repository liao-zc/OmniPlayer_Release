from pathlib import Path
root=Path('.')
checks={
 'shared button defines consistent 48dp size and rounded shape': 'modifier = modifier.height(48.dp)' in (root/'core/src/main/java/com/omniplayer/core/ui/OmniActions.kt').read_text('utf-8') and 'RoundedCornerShape(12.dp)' in (root/'core/src/main/java/com/omniplayer/core/ui/OmniActions.kt').read_text('utf-8'),
 'shared bottom nav centralizes icon and label sizing': 'modifier = Modifier.size(24.dp)' in (root/'core/src/main/java/com/omniplayer/core/ui/OmniActions.kt').read_text('utf-8') and 'MaterialTheme.typography.labelMedium' in (root/'core/src/main/java/com/omniplayer/core/ui/OmniActions.kt').read_text('utf-8'),
 'magnet and network use the shared bottom navigation': all('OmniBottomNavigation' in (root/p).read_text('utf-8') for p in ['app/src/main/java/com/omniplayer/MainActivity.kt','network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt']),
 'settings and source action screens use the shared action button': all('OmniActionButton' in (root/p).read_text('utf-8') for p in ['app/src/main/java/com/omniplayer/settings/SettingsActivity.kt','live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt','magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt','network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt']),
 'requested named operations are migrated': all('OmniActionButton' in (root/p).read_text('utf-8') and word in (root/p).read_text('utf-8') for p,word in [('live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt','保存直播源'),('app/src/main/java/com/omniplayer/settings/SettingsActivity.kt','保存磁播设置'),('magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt','添加搜索引擎'),('network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt','删除视频网站')]),
}
for name,ok in checks.items():
 print(('PASS' if ok else 'FAIL')+' '+name)
if not all(checks.values()): raise SystemExit(1)
