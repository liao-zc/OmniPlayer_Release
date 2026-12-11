"""Local deterministic search site with JS-only paging and a stale five-page label."""
import base64, hashlib, html, json, urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

def magnet(key, dn):
    return "magnet:?xt=urn:btih:" + hashlib.sha1(key.encode()).hexdigest() + "&dn=" + urllib.parse.quote(dn)

pages = {
    1: [(f"Nezha page one {i}", magnet(f"p1-{i}", f"nezha-p1-{i}.mkv")) for i in range(37)],
    2: [(f"Nezha page two {i}", magnet(f"p2-{i}", f"nezha-p2-{i}.mp4")) for i in range(17)],
    3: [],
    4: [(f"extra page four {i}", magnet(f"p4-{i}", f"nezha-p4-{i}.mkv")) for i in range(4)],
    5: [("extra page five", magnet("p5-0", "nezha-p5-0.mkv"))],
    6: [("extra page six", magnet("p6-0", "nezha-p6-0.mkv"))],
    7: [("extra page seven", magnet("p7-0", "nezha-p7-0.mkv"))],
    8: [("extra page eight", magnet("p8-0", "nezha-p8-0.mkv"))],
}
duplicate = ("duplicate resource title", pages[1][0][1].replace("nezha-p1-0.mkv", "duplicate-name.mkv"))

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        script = ["<title>Search fixture</title><div>Total 5 pages</div><nav id='pager' class='layui-laypage layui-laypage-default'></nav><main id='results'></main><script>const data={"]
        for number, rows in pages.items():
            script.append(f"{number}:[" + ",".join(json.dumps({"title": title, "uri": base64.b64encode(uri.encode()).decode()}) for title, uri in rows) + "],")
        script.append("}; const duplicate=" + json.dumps({"title": duplicate[0], "uri": base64.b64encode(duplicate[1].encode()).decode()}) + ";")
        script.append("""
function render(page){
 const rows=(data[page]||[]).slice(); if(page===1)rows.push(duplicate);
 document.querySelector('#results').innerHTML=rows.map(x=>'<article><h2>'+x.title+'</h2><time datetime="2026-10-29">2026-10-29</time><span>2.3GB movie heat 8.5</span><a href="'+atob(x.uri)+'">copy magnet</a></article>').join('');
 const start=Math.max(1,Math.min(page-2,4));
 document.querySelector('#pager').innerHTML=Array.from({length:5},(_,i)=>start+i).map(n=>n===page?'<span class="layui-laypage-curr"><em>'+n+'</em></span>':'<a href="javascript:void(0)" onclick="return go('+n+')">'+n+'</a>').join('')+(page<8?'<a rel="next" href="javascript:void(0)" onclick="return go('+(page+1)+')">Next page</a>':'');
}
function go(page){render(page);return false;} render(1);
</script>""")
        body = "<html><meta charset='utf-8'><body>" + "".join(script) + "</body></html>"
        data = body.encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html;charset=utf-8")
        self.send_header("Cache-Control", "no-store, no-cache, must-revalidate")
        self.send_header("Pragma", "no-cache")
        self.send_header("Expires", "0")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

Path("search-pages-expected.json").write_text(json.dumps({1: pages[1], 2: pages[2], 3: pages[3]}, ensure_ascii=False), encoding="utf-8")
ThreadingHTTPServer(("0.0.0.0", 8899), Handler).serve_forever()
