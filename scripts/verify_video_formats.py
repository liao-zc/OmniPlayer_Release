import json,os,shlex,subprocess,time
from pathlib import Path
from capture_usage_screenshots import adb,screenshot,PACKAGE,OUT

# Userdebug emulator is used only to verify app-owned file hashes.
adb('root')
adb('wait-for-device')
adb('shell','pm','grant',PACKAGE,'android.permission.POST_NOTIFICATIONS')
adb('shell','appops','set',PACKAGE,'MANAGE_EXTERNAL_STORAGE','allow')

def read_state():
    try:
        return json.loads(adb('shell','run-as',PACKAGE,'cat','files/torrent-check.json'))
    except Exception:
        return {}

def launch(fixture, mode):
    adb('shell','am','force-stop',PACKAGE)
    adb('shell','am','start','-W','-n',PACKAGE+'/com.omniplayer.MainActivity',
        '--es','test-torrent-url',fixture['source'],'--es','mode',mode,
        '--es','title',fixture.get('path','Video.'+fixture['extension']))

fixtures=json.loads(Path('format-fixtures.json').read_text(encoding='utf-8'))
only=os.environ.get('OMNI_FORMAT_CASE','').strip().lower()
if only: fixtures=[row for row in fixtures if row['extension'].lower()==only]
if only and not fixtures: raise AssertionError(f'No generated fixture for {only}')
rows=[]
for fixture in fixtures:
    st={}
    download_ok=False
    stream_acceptance=None
    if fixture.get('extension') == 'mkv':
        launch(fixture,'play')
        deadline=time.monotonic()+90
        while time.monotonic()<deadline:
            st=read_state()
            if st.get('source')==fixture['source']:
                selected=st.get('currentFile',-1)
                selected_row=next((item for item in st.get('files',[]) if int(item.get('index',-2))==int(selected)),None)
                if selected_row and int(selected_row.get('done',0))>0:
                    stream_acceptance={'rendered':bool(st.get('renderedFrameAt',0)>0 or (st.get('playing') and st.get('videoHeight',0)>0)),
                        'position_ms':int(st.get('position',0)),'verified_file_bytes':int(selected_row.get('done',0)),
                        'file_size':int(selected_row.get('size',fixture['size']))}
                    if (stream_acceptance['rendered'] and stream_acceptance['position_ms']>=500 and
                        stream_acceptance['verified_file_bytes']<stream_acceptance['file_size']):
                        stream_acceptance['playback_advanced_before_completion']=True
                        break
            time.sleep(.25)
        assert (stream_acceptance and stream_acceptance['rendered'] and stream_acceptance.get('playback_advanced_before_completion') and
            stream_acceptance['verified_file_bytes']<stream_acceptance['file_size']), \
            f"MKV must render and advance playback while the selected torrent file is incomplete: {st}"
        print('PASS MKV rendered and advanced before full download',stream_acceptance,flush=True)
    # Controlled HTTP metadata can be interrupted by emulator startup or a stale task restore.
    # Retry once, and recognize restored complete files by their per-file verified byte counts.
    for attempt in range(2):
        launch(fixture,'download')
        deadline=time.monotonic()+90
        while time.monotonic()<deadline:
            st=read_state()
            files=st.get('files',[])
            verified_bytes=sum(int(row.get('done',0)) for row in files)
            complete=st.get('source')==fixture['source'] and st.get('complete') and verified_bytes>=fixture['size']
            if complete:
                download_ok=True
                break
            time.sleep(.4)
        if download_ok: break
        if attempt == 0: time.sleep(1)
    row={'check':'format-'+fixture['extension'],'fixture':fixture,'downloaded':bool(download_ok),'passed':False,'state':st,'partial_stream':stream_acceptance}
    if download_ok:
        path=st['folder']+'/'+fixture.get('path','Video.'+fixture['extension'])
        row['device_sha256']=adb('shell','sha256sum',path).split()[0]
        row['device_file_size']=int(adb('shell','wc','-c',path).split()[0])
        row['download_sha256_matches']=row['device_sha256']==fixture.get('sha256') and row['device_file_size']==fixture['size']
        launch(fixture,'play')
        deadline=time.monotonic()+(40 if not fixture.get('invalid') else 30)
        st={}
        played=False
        while time.monotonic()<deadline:
            st=read_state()
            if st.get('source')==fixture['source']:
                if st.get('playing') and st.get('position',0)>800 and st.get('videoHeight',0)>0:
                    played=True
                    break
                debug=st.get('playerDebug',{})
                if st.get('playerError') and ('\u64ad\u653e\u5931\u8d25' in st.get('playerError','') or 'decoder' in st.get('playerError','').lower()):
                    break
                if debug.get('vlcLengthMs',0)>0 and debug.get('vlcTimeMs',0)>=debug.get('vlcLengthMs',1) and debug.get('vlcVoutEventCount',0)==0:
                    break
            time.sleep(.4)
        screenshot('format-'+fixture['extension']+'.png')
        row['state']=st
        if fixture.get('invalid'):
            current=subprocess.run(['adb','shell','pidof',PACKAGE],text=True,capture_output=True)
            row['decoder_rejected_invalid_file']=not played and bool(st.get('playerError')) and current.returncode==0
            row['passed']=row['download_sha256_matches'] and row['decoder_rejected_invalid_file']
        else:
            row['rendered_video']=played
            row['passed']=row['download_sha256_matches'] and played
    rows.append(row)
    (OUT/'formats-verification.json').write_text(json.dumps(rows,ensure_ascii=False,indent=2),encoding='utf-8')
    print(('PASS' if row['passed'] else 'FAIL'),fixture['extension'],fixture.get('video_codec','invalid'),fixture.get('audio_codec',''),flush=True)
assert len(rows)==len(fixtures) and all(row['passed'] for row in rows),[(row['check'],row['state'].get('playerError'),row['state'].get('playerDebug')) for row in rows if not row['passed']]
