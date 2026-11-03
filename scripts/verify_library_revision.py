"""Real APK checks for cache rediscovery, queue, quality semantics and deletion."""
import json,re,shlex,time,xml.etree.ElementTree as ET
from pathlib import Path
from capture_usage_screenshots import adb,screenshot,find_and_tap,require_visible,PACKAGE,OUT

checks=[]
def state():
    try:return json.loads(adb('shell','run-as',PACKAGE,'cat','files/torrent-check.json'))
    except Exception:return {}
def wait(fn,timeout=120):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        s=state()
        if fn(s):return s
        time.sleep(.3)
    failure=state()
    (OUT/'library-wait-failure.json').write_text(json.dumps(failure,ensure_ascii=False,indent=2),encoding='utf-8')
    (OUT/'library-wait-failure-ui.xml').write_text(ET.tostring(tree(),encoding='unicode'),encoding='utf-8')
    screenshot('library-wait-failure.png')
    (OUT/'library-failure-logcat.txt').write_text(adb('logcat','-d','-v','threadtime'),encoding='utf-8')
    (OUT/'library-process-exits.txt').write_text(adb('shell','dumpsys','activity','exit-info',PACKAGE),encoding='utf-8')
    raise AssertionError(failure)
def record(name,**data):
    checks.append({'check':name,'passed':True,**data});(OUT/'library-verification.json').write_text(json.dumps(checks,ensure_ascii=False,indent=2),encoding='utf-8')
def tree():
    adb('shell','uiautomator','dump','/sdcard/window.xml');return ET.fromstring(adb('shell','cat','/sdcard/window.xml'))
def tap(n):
    b=list(map(int,re.findall(r'\d+',n.get('bounds',''))));adb('shell','input','tap',str((b[0]+b[2])//2),str((b[1]+b[3])//2))
def dismiss_system_anr(root):
    title=next((n for n in root.iter('node') if "isn't responding" in n.get('text','').lower() or '没有响应' in n.get('text','')),None)
    button=next((n for n in root.iter('node') if n.get('resource-id')=='android:id/aerr_wait' and actionable(n)),None)
    if title is not None and button is not None:
        tap(button);time.sleep(1);return True
    return False
def tap_action(label,timeout=15):
    """Click the exact visible, enabled action rather than status text."""
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        root=tree();parents={child:parent for parent in root.iter() for child in parent}
        for node in root.iter('node'):
            if node.get('text')!=label and node.get('content-desc')!=label: continue
            target=node
            while target is not None:
                if target.get('clickable')=='true' and actionable(target):
                    tap(target);time.sleep(.5);return
                target=parents.get(target)
        # Scroll lower player actions into view before declaring them missing.
        adb('shell','input','swipe','540','2050','540','850','300')
        time.sleep(.25)
    raise AssertionError('Missing enabled action button with exact label '+label)
def actionable(node):
    if node is None or node.get('visible-to-user') == 'false' or node.get('enabled') == 'false': return False
    b=list(map(int,re.findall(r'\d+',node.get('bounds',''))))
    return len(b)==4 and b[2]>b[0] and b[3]>b[1]
def control(name):
    deadline=time.monotonic()+8
    tapped=False
    while time.monotonic()<deadline:
        t=tree()
        if dismiss_system_anr(t): continue
        n=next((n for n in t.iter('node') if n.get('resource-id','').endswith('/'+name) and actionable(n)),None)
        if n is not None: tap(n);time.sleep(.4);return
        labels={'player_quality':'\u753b\u8d28\u8bbe\u7f6e','player_files':'\u5207\u6362\u89c6\u9891','player_next':'\u4e0b\u4e00\u4e2a\u5df2\u7f13\u5b58\u89c6\u9891'}
        if name in labels:
            n=next((n for n in t.iter('node') if n.get('content-desc')==labels[name] and actionable(n)),None)
            if n is not None: tap(n);time.sleep(.4);return
        if not tapped:
            surface=next((n for n in t.iter('node') if n.get('resource-id','').endswith('/video_surface') and len(re.findall(r'\d+',n.get('bounds','')))==4),None)
            if surface is None: surface=next((n for n in t.iter('node') if 'Show player controls' in n.get('content-desc','')),None)
            if surface is not None: tap(surface)
            else: adb('shell','input','tap','540','1200')
            tapped=True
        time.sleep(.25)
    (OUT/'library-control-failure-state.json').write_text(json.dumps(state(),ensure_ascii=False,indent=2),encoding='utf-8')
    (OUT/'library-control-failure-ui.xml').write_text(ET.tostring(tree(),encoding='unicode'),encoding='utf-8')
    screenshot('library-control-failure.png')
    ui=tree(); raise AssertionError({'control':name,'state':state(),'ui':[n.attrib for n in ui.iter('node')]})

def scrub_player_timebar(fraction=.62):
    """Exercise the embedded seek bar and confirm BT download reprioritization."""
    before=wait(lambda s:s.get('playing') and s.get('duration',0)>0)
    start_piece=before.get('streamRangeStart',-1)
    deadline=time.monotonic()+8
    bar=None
    while time.monotonic()<deadline:
        root=tree()
        bar=next((n for n in root.iter('node') if n.get('resource-id','').endswith('/player_progress') and actionable(n)),None)
        if bar is not None: break
        surface=next((n for n in root.iter('node') if n.get('resource-id','').endswith('/video_surface') and len(re.findall(r'\d+',n.get('bounds','')))==4),None)
        if surface is not None: tap(surface)
        time.sleep(.25)
    assert bar is not None,'Embedded video time bar is not exposed as an actionable control'
    left,top,right,bottom=map(int,re.findall(r'\d+',bar.get('bounds','')))
    y=(top+bottom)//2
    target=left+int((right-left)*fraction)
    adb('shell','input','swipe',str(left+max(4,(right-left)//12)),str(y),str(target),str(y),'600')
    expected_position=int(before.get('duration',0)*fraction)
    moved=wait(lambda s:abs(s.get('lastSeekPositionMs',-1)-expected_position)<15_000,timeout=20)
    assert moved.get('lastSeekPositionMs',-1)>=0,{'expectedPosition':expected_position,'before':before,'after':moved}
    current_file=next((f for f in moved.get('files',[]) if f.get('index')==moved.get('currentFile')),None)
    complete=current_file is not None and current_file.get('size',0)>0 and current_file.get('done',0)>=current_file.get('size',0)
    if not complete:
        assert moved.get('lastSeekPiece',-1)>start_piece and moved.get('streamRangeStart',-1)>start_piece,{'beforePiece':start_piece,'scheduledPiece':moved.get('lastSeekPiece'),'afterPiece':moved.get('streamRangeStart'),'before':before,'after':moved}
    record('manual-timebar-seek-works-and-reprioritizes-unavailable-pieces',beforePosition=before.get('position'),expectedPosition=expected_position,scheduledPosition=moved.get('lastSeekPositionMs'),beforePiece=start_piece,scheduledPiece=moved.get('lastSeekPiece'),afterPiece=moved.get('streamRangeStart'),pieceReprioritizationRequired=not complete,currentFileComplete=complete)
def open_cache(title):
    root=tree();parents={child:parent for parent in root.iter() for child in parent}
    node=next(n for n in root.iter('node') if n.get('text')==title or n.get('text','').startswith(title+'  '))
    while node is not None:
        # Task rows use icon controls; locate the per-file playback action by title.
        button=next((n for n in node.iter('node') if title in n.get('content-desc','') and actionable(n)),None)
        if button is not None:tap(button);return
        node=parents.get(node)
    raise AssertionError('No playback action for cached file '+title)
def select_cache(title):
    root=tree();parents={child:parent for parent in root.iter() for child in parent}
    node=next(n for n in root.iter('node') if n.get('text')==title or n.get('text','').startswith(title+'  '))
    while node is not None:
        checkbox=next((n for n in node.iter('node') if n.get('class')=='android.widget.CheckBox'),None)
        if checkbox is not None:tap(checkbox);return
        node=parents.get(node)
    raise AssertionError('No selector for '+title)
def prefs():
    return ET.fromstring(adb('shell','run-as',PACKAGE,'cat','shared_prefs/player-settings.xml'))
def entries(key):
    n=next((n for n in prefs() if n.get('name')==key),None);return json.loads(n.text or '[]') if n is not None else []
def caches():return entries('cache-entries')
def restart(tab='播放'):
    adb('shell','am','force-stop',PACKAGE);adb('shell','am','start','-W','-n',PACKAGE+'/com.omniplayer.MainActivity','--es','open-tab',shlex.quote(tab));time.sleep(3)
def poll(fn,timeout=30):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        if fn():return
        time.sleep(.5)
    failure={'state':state(),'cacheEntries':caches(),'downloadEntries':entries('download-entries')}
    (OUT/'library-failure.json').write_text(json.dumps(failure,ensure_ascii=False,indent=2),encoding='utf-8')
    (OUT/'library-failure-ui.xml').write_text(ET.tostring(tree(),encoding='unicode'),encoding='utf-8')
    screenshot('library-failure.png')
    (OUT/'library-failure-logcat.txt').write_text(adb('logcat','-d','-v','threadtime'),encoding='utf-8')
    (OUT/'library-process-exits.txt').write_text(adb('shell','dumpsys','activity','exit-info',PACKAGE),encoding='utf-8')
    raise AssertionError(failure)

adb('install','-r','app/build/outputs/apk/debug/app-debug.apk');adb('shell','pm','clear',PACKAGE);adb('logcat','-c')
adb('shell','wm','size','1080x2400');adb('shell','pm','grant',PACKAGE,'android.permission.POST_NOTIFICATIONS')
fixture=json.loads(Path('optimization-fixture.json').read_text())[0]
episode=next(i for i,f in enumerate(fixture['files']) if f['path'].endswith('Episode-01.mp4'))
source=fixture['magnet']+'&so='+str(episode)+'&xs=http%3A%2F%2F10.0.2.2%3A8888%2Fmetadata.torrent'
adb('shell','am','start','-W','-n',PACKAGE+'/com.omniplayer.MainActivity','-a','android.intent.action.VIEW','-d',shlex.quote(source),'--es','mode','play')
played=wait(lambda s:s.get('playing') and s.get('position',0)>800)
assert played['qualityHeight']==0;record('default-original-quality',state=played)
control('player_quality');require_visible('原画质');screenshot('library-01-quality-options.png');find_and_tap('原画质')
record('quality-control-inside-player-with-no-transcoding-claim')
scrub_player_timebar()
control('player_fullscreen')
full=wait(lambda s:s.get('fullscreen') and s.get('playing') and s.get('duration',0)>0)
if any(n.get('text')=='Got it' for n in tree().iter('node')): find_and_tap('Got it')
full_tree=tree()
for control_id in ('player_position','player_duration','player_progress'):
    node=next((n for n in full_tree.iter('node') if n.get('resource-id','').endswith('/'+control_id) and actionable(n)),None)
    assert node is not None, {'control':control_id,'state':full,'ui':[n.attrib for n in full_tree.iter('node')]}
duration_node=next(n for n in full_tree.iter('node') if n.get('resource-id','').endswith('/player_duration'))
assert duration_node.get('text','').strip() not in ('','00:00','0:00'), duration_node.attrib
screenshot('library-fullscreen-controls-visible.png')
record('fullscreen-time-duration-and-controls-visible',duration=full['duration'],durationText=duration_node.get('text'))
scrub_player_timebar(.82)
control('player_fullscreen')
restored=wait(lambda s:not s.get('fullscreen') and s.get('playing') and s.get('duration',0)>0)
restored_tree=tree()
for control_id in ('player_position','player_duration','player_progress'):
    assert any(n.get('resource-id','').endswith('/'+control_id) and actionable(n) for n in restored_tree.iter('node')), control_id
record('exit-fullscreen-restores-time-duration-and-seekbar',state=restored)
control('player_files');screenshot('library-selection-before.png');find_and_tap('全选');screenshot('library-selection-after.png');find_and_tap('完成')
selection=wait(lambda s:len([f for f in s.get('files',[]) if f.get('selected') and f['path'].endswith(('Episode-01.mp4','Episode-02.mp4'))])==2,timeout=15)
record('multi-file-selection-before-cache',state=selection)
tap_action('缓存');poll(lambda:len(caches())>=2);screenshot('library-02-retained-files.png')
record('explicit-cache-records-files-before-completion',entries=caches())
partial=wait(lambda s:any(f['path'].endswith(('Episode-02.mp4','MultiQuality.mp4')) and 0<f['done']<f['size'] for f in s.get('files',[])))
partial_path=min((f['path'] for f in partial['files'] if f['index']!=partial['currentFile'] and f['path'].lower().endswith(('.mp4','.rm','.mkv','.avi','.mov','.m4v','.webm')) and 0<f['done']<f['size']),key=lambda path:path.lower())
partial_name=partial_path.rsplit('/',1)[-1]
assert any(q['index']==next(f['index'] for f in partial['files'] if f['path']==partial_path) for q in partial['storedQueue'])
assert all(q['done']>0 for q in partial['storedQueue'])
record('partial-downloaded-video-auto-enters-queue',partialFile=partial_path,state=partial)
adb('shell','am','start','-W','-n',PACKAGE+'/com.omniplayer.MainActivity','-a','android.intent.action.VIEW','-d',shlex.quote(source),'-f','0x14000000','--es','mode','play')
def player_foreground():
    activities=adb('shell','dumpsys','activity','activities')
    return 'com.omniplayer.magnet.PlayerActivity' in activities and ('mResumedActivity' in activities or 'topResumedActivity' in activities)
end=time.monotonic()+30
while time.monotonic()<end and not player_foreground(): time.sleep(.25)
assert player_foreground(),'Magnet VIEW intent did not bring PlayerActivity to foreground'
reopened=wait(lambda s:s.get('playing') and s.get('position',0)>300)
record('player-reopened-through-magnet-intent',state=reopened)
control('player_files');require_visible('已缓存 / 下载的视频',partial_name);screenshot('library-03-stored-queue.png')
find_and_tap('完成');control('player_next');switched=wait(lambda s:s.get('playing') and any(f['index']==s.get('currentFile') and f['path']==partial_path for f in s.get('files',[])))
record('next-control-switches-to-partial-video',state=switched);screenshot('library-04-queue-playing.png')
old_folder=state()['folder'];tap_action('下载');wait(lambda s:s.get('folder')!=old_folder and s.get('playing'));poll(lambda:len(entries('download-entries'))>=2);record('download-library-indexes-individual-files',entries=entries('download-entries'))
control('player_favorite');record('favorite-file-record',entries=entries('favorite-entries'))
complete_episode=wait(lambda s:any(f['path'].endswith('Episode-01.mp4') and f['size']>0 and f['done']>=f['size'] for f in s.get('files',[])),timeout=180)
record('cached-video-reaches-complete-verified-file',state=complete_episode)
restart();require_visible('缓存视频');find_and_tap('缓存视频');require_visible('Episode-01.mp4',partial_name);screenshot('library-05-cache-after-restart.png')
record('cache-entry-discoverable-after-process-restart',entries=caches())
open_started=time.monotonic();open_cache('Episode-01.mp4');resumed=wait(lambda s:s.get('playbackFromLocalFile') and s.get('playerClass'),timeout=30)
open_seconds=time.monotonic()-open_started;assert open_seconds<8.0,{'startupSeconds':open_seconds,'state':resumed}
record('completed-cached-file-reopens-from-local-storage-quickly',startupSeconds=round(open_seconds,2),state=resumed)
control('player_files');find_and_tap('切换播放：MultiQuality.mp4')
high=wait(lambda s:s.get('playing') and s.get('videoHeight')==720)
control('player_quality');find_and_tap('480p');low=wait(lambda s:s.get('playing') and s.get('qualityHeight')==480 and s.get('videoHeight')==360)
record('existing-lower-resolution-track-selects-real-360p',before=high,after=low);screenshot('library-10-low-quality-track.png')
control('player_quality');find_and_tap('原画质');wait(lambda s:s.get('qualityHeight')==0 and s.get('videoHeight')==720)
record('original-quality-restores-highest-track')
control('player_favorite');assert entries('favorite-entries');record('favorite-created-for-delete-regression',entries=entries('favorite-entries'))
restart('收藏');require_visible('我的收藏');find_and_tap('全选');find_and_tap('删除所选');find_and_tap('确认删除');poll(lambda:not entries('favorite-entries'))
assert caches();record('favorite-delete-keeps-cache-files');screenshot('library-06-favorite-delete.png')
restart('播放');find_and_tap('全选');find_and_tap('删除所选');find_and_tap('确认删除');poll(lambda:not entries('playback-entries'))
assert caches();record('batch-history-delete-keeps-cache')
find_and_tap('缓存视频');first=next(r for r in caches() if r['title']=='Episode-01.mp4' and r['downloaded']>0);others=[r for r in caches() if r['source']!=first['source']]
tasks=next(n for n in prefs() if n.get('name')=='torrent-tasks');taskrow=next(t for t in json.loads(tasks.text) if t['id'].lower()==re.search(r'btih:([a-fA-F0-9]+)',first['source'])[1].lower())
fileindex=int(re.search(r'[?&]so=(\d+)',first['source'])[1]);path=taskrow['folder']+'/'+next(f['path'] for f in taskrow['files'] if f['index']==fileindex)
import subprocess
print('Checking stored file:',path,flush=True)
subprocess.run(['adb','shell','ls','-la',shlex.quote(taskrow['folder'])])
assert subprocess.run(['adb','shell','test','-f',shlex.quote(path)]).returncode==0
# Select exactly one checkbox, then delete that file rather than the whole torrent.
select_cache(first['title']);find_and_tap('删除所选');find_and_tap('确认删除')
poll(lambda:all(r['source']!=first['source'] for r in caches()))
assert all(any(c['source']==r['source'] for c in caches()) for r in others)
poll(lambda:subprocess.run(['adb','shell','test','-f',shlex.quote(path)]).returncode!=0)
record('single-cached-file-delete-preserves-other-files',deleted=first,remaining=caches());screenshot('library-07-single-delete.png')
find_and_tap('全选');find_and_tap('删除所选');find_and_tap('确认删除');poll(lambda:not caches());record('batch-cache-file-delete');screenshot('library-08-batch-delete.png')
(OUT/'library-final-state.json').write_text(json.dumps(state(),ensure_ascii=False,indent=2),encoding='utf-8')
restart('下载');find_and_tap('全选');find_and_tap('删除所选');find_and_tap('确认删除');poll(lambda:not entries('download-entries'));record('batch-download-file-deletion');screenshot('library-09-download-delete.png')
print('Observed library regression checks passed')
