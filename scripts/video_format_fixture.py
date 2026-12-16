"""Real container/codec clips downloaded via .torrent URLs, separate from film acceptance."""
import hashlib,json,struct,subprocess,time
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
import libtorrent as lt
import urllib.parse
root=Path('format-data');root.mkdir(exist_ok=True)
formats=[('mp4','libx264','aac',[]),('mkv','libx265','aac',['-preset','ultrafast']),('webm','libvpx-vp9','libopus',['-deadline','realtime']),('avi','mpeg4','libmp3lame',[]),('flv','flv','libmp3lame',[]),('wmv','wmv2','wmav2',[]),('mpg','mpeg2video','mp2',[]),('ts','libx264','aac',[]),('m2ts','mpeg2video','ac3',[]),('mov','libx264','aac',[]),('3gp','mpeg4','aac',[]),('f4v','libx264','aac',[]),('ogv','libtheora','libvorbis',[]),('av1.mp4','libaom-av1','aac',['-cpu-used','8','-crf','40']),('vp8.webm','libvpx','libvorbis',['-deadline','realtime']),('h263.3gp','h263','aac',['-ar','22050','-ac','1'])]
# Cap the local seed so the MKV streaming test can observe playback before EOF.
session=lt.session({'listen_interfaces':'0.0.0.0:6882','enable_dht':False,'enable_lsd':False,'enable_upnp':False,'enable_natpmp':False,'upload_rate_limit':512*1024,'ignore_limits_on_local_network':False})
handles=[];torrents={};rows=[]
run_id=str(time.time_ns())
for ext,video,audio,extra in formats:
    path=root/('Video.'+ext)
    size='352x288' if video=='h263' else '320x240'
    command=['ffmpeg','-y','-f','lavfi','-i',f'testsrc2=size={size}:rate=25','-f','lavfi','-i','sine=frequency=997:sample_rate=44100','-t',str(180 if ext=='mkv' else 8),'-c:v',video,'-c:a',audio,'-ac','2']+extra
    if ext=='mkv': command += ['-metadata','comment=ci-run-'+str(time.time_ns())]
    if ext.endswith(('mp4','mov')):command+=['-movflags','+faststart']
    if ext=='m2ts':command+=['-mpegts_m2ts_mode','1']
    if ext=='3gp':command+=['-ar','22050','-ac','1']
    subprocess.run(command+[str(path)],check=True)
    fs=lt.file_storage();lt.add_files(fs,str(path));creator=lt.create_torrent(fs,32768,lt.create_torrent.v1_only);creator.add_tracker('http://10.0.2.2:8898/announce');lt.set_piece_hashes(creator,str(root));data=creator.generate();ti=lt.torrent_info(data)
    handle=session.add_torrent({'ti':ti,'save_path':str(root.resolve())});handle.resume();handles.append(handle);torrents[ext]=lt.bencode(data)
    rows.append({'extension':ext,'path':path.name,'video_codec':video,'audio_codec':audio,'source':'http://10.0.2.2:8898/'+ext+'.torrent?ci='+run_id,'sha256':hashlib.sha256(path.read_bytes()).hexdigest(),'size':path.stat().st_size})
bad=root/'Broken.mp4';bad.write_bytes(b'Intentionally invalid media for error recovery test')
fs=lt.file_storage();lt.add_files(fs,str(bad));creator=lt.create_torrent(fs,32768,lt.create_torrent.v1_only);creator.add_tracker('http://10.0.2.2:8898/announce');lt.set_piece_hashes(creator,str(root));data=creator.generate()
handle=session.add_torrent({'ti':lt.torrent_info(data),'save_path':str(root.resolve())});handle.resume();handles.append(handle);torrents['broken']=lt.bencode(data)
rows.append({'invalid':True,'extension':'broken','path':bad.name,'source':'http://10.0.2.2:8898/broken.torrent?ci='+run_id,'size':bad.stat().st_size,'sha256':hashlib.sha256(bad.read_bytes()).hexdigest()})
end=time.time()+60
while not all(h.status().is_seeding for h in handles):
    if time.time()>end:raise RuntimeError('format seed verification timed out')
    time.sleep(.2)
class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        request_path=urllib.parse.urlsplit(self.path).path
        body=lt.bencode({'interval':5,'peers':bytes([10,0,2,2])+struct.pack('!H',6882)}) if request_path.startswith('/announce') else torrents[request_path.strip('/').removesuffix('.torrent')]
        self.send_response(200);self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)
Path('format-fixtures.json').write_text(json.dumps(rows,indent=2),encoding='utf-8')
ThreadingHTTPServer(('0.0.0.0',8898),Handler).serve_forever()
