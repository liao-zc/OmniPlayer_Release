"""Local deterministic search site with a stale five-page label and valid next links to page eight."""
import hashlib,html,json,urllib.parse
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path

def magnet(key,dn):
    return "magnet:?xt=urn:btih:"+hashlib.sha1(key.encode()).hexdigest()+"&dn="+urllib.parse.quote(dn)
pages={
 1:[(f"哪吒资源文件 {i}",magnet(f"p1-{i}",f"nezha-p1-{i}.mkv")) for i in range(37)],
 2:[(f"哪吒第二页资源 {i}",magnet(f"p2-{i}",f"nezha-p2-{i}.mp4")) for i in range(17)],
 3:[],
 4:[(f"extra page four {i}",magnet(f"p4-{i}",f"nezha-p4-{i}.mkv")) for i in range(4)],
 5:[("extra page five",magnet("p5-0","nezha-p5-0.mkv"))],
 6:[("extra page six",magnet("p6-0","nezha-p6-0.mkv"))],
 7:[("extra page seven",magnet("p7-0","nezha-p7-0.mkv"))],
 8:[("extra page eight",magnet("p8-0","nezha-p8-0.mkv"))],
}
duplicate=("重复资源标题",pages[1][0][1].replace("nezha-p1-0.mkv","duplicate-name.mkv"))
class Handler(BaseHTTPRequestHandler):
 def do_GET(self):
  u=urllib.parse.urlparse(self.path); p=int(urllib.parse.parse_qs(u.query).get("page",["1"])[0])
  body='<title>搜索测试页</title><div>Total 5 pages</div><nav class="layui-laypage layui-laypage-default">'+''.join(f'<a href="/search?page={n}">{n}</a>' for n in range(1,6))+'</nav>'
  body+=''.join('<article><h2>'+title+'</h2><time datetime="2026-10-29">2026-10-29</time><span>2.3GB 电影 热度：8.5</span><a href="'+html.escape(uri,quote=True)+'">查看详情</a></article>' for title,uri in pages.get(p,[]))
  if p==1:
   title,uri=duplicate
   body+='<article><h2>'+title+'</h2><span>2.3GB 电影</span><a href="'+html.escape(uri,quote=True)+'">复制磁力</a></article>'
  if p<8: body+='<nav class="layui-laypage layui-laypage-default"><a rel="next" href="/search?page='+str(p+1)+'">下一页</a></nav>'
  data=('<html><meta charset="utf-8"><body>'+body+'</body></html>').encode()
  self.send_response(200);self.send_header("Content-Type","text/html;charset=utf-8");self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)
Path("search-pages-expected.json").write_text(json.dumps({1:pages[1],2:pages[2],3:pages[3]},ensure_ascii=False),encoding="utf-8")
ThreadingHTTPServer(("0.0.0.0",8899),Handler).serve_forever()