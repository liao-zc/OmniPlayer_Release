"""Compare six real browser searches with actual APK results; retain access failures."""
import json,re,shlex,time
from pathlib import Path
from capture_usage_screenshots import adb,screenshot,require_visible,visible_text,PACKAGE,OUT
from magnet_hash import canonical_hash

baseline=json.loads((OUT/'browser-baseline.json').read_text(encoding='utf-8'));rows=[]
adb('install','-r','app/build/outputs/apk/debug/app-debug.apk')
for i,browser in enumerate(baseline,1):
    query=browser.get('query') or '哪吒'
    adb('shell','am','force-stop',PACKAGE)
    adb('shell','am','start','-W','-n',PACKAGE+'/com.omniplayer.MainActivity','--es','test-engine',shlex.quote(browser['engine']),'--es','test-query',shlex.quote(query))
    end=time.monotonic()+48;s={}
    while time.monotonic()<end:
        try:s=json.loads(adb('shell','run-as',PACKAGE,'cat','files/search-check.json'))
        except Exception:s={}
        if s.get('engine')==browser['engine'] and s.get('complete'):break
        time.sleep(1)
    require_visible('搜索结果','返回')
    text=visible_text()
    assert '查看本页原网页' not in text and '来自' not in text and '正在连接' not in text,text
    screenshot('real-search-app-'+str(i)+'.png')
    assert s.get('engine')==browser['engine'], 'Search ran with the wrong engine: '+str(s.get('engine'))
    hashes={canonical_hash(r['magnet']) for r in s.get('results',[])}-{None}
    app_rows=s.get('results',[])
    app_names=[r.get('title','').strip() for r in app_rows]
    placeholders={'[]','[ ]','磁力链接','磁力地址','格式待解析','待获取文件名'}
    bad_names=[name for name in app_names if not name or name in placeholders]
    missing_size=[r.get('title','') for r in app_rows if not (r.get('bytes',0)>0 or r.get('sizeText'))]
    article_titles={title.strip().casefold() for title in browser.get('article_titles',[]) if title.strip()}
    headline_collisions=[name for name in app_names if name.casefold() in article_titles]
    article_provider=browser['engine'] in ['BD电影首发站','Pomo','高清族']
    detail_hashes=browser.get('detail_hashes',[])
    expected=set(detail_hashes[0] if article_provider and detail_hashes else browser['hashes'])
    comparable=not browser.get('error') and s.get('state') in ['results','empty'] and s.get('complete')
    # Empty pages with access challenges are not proof of successful search.
    comparable=comparable and (bool(expected) or bool(hashes))
    difference=abs(len(hashes)-len(expected))/max(1,len(expected)) if comparable else None
    rows.append(dict(engine=browser['engine'],query=query,browserHashCount=len(expected),appHashCount=len(hashes),
        comparable=comparable,differenceRatio=difference,withinTenPercent=difference<=.1 if difference is not None else None,
        missing=sorted(expected-hashes),extra=sorted(hashes-expected),appFilenames=app_names,invalidFilenames=bad_names,missingSize=missing_size,articleHeadlineCollisions=headline_collisions,appState=s,browser=browser))
    (OUT/'real-search-comparison.json').write_text(json.dumps(rows,ensure_ascii=False,indent=2),encoding='utf-8')
required=['BD电影首发站','Pomo','高清族']
failures=[r for r in rows if r['engine'] in required and (not r['comparable'] or not r['withinTenPercent'] or r['invalidFilenames'] or r['missingSize'] or r['articleHeadlineCollisions'])]
if failures: raise SystemExit('Spider-Man browser/App search acceptance failed: '+json.dumps([{k:r[k] for k in ('engine','query','browserHashCount','appHashCount','comparable','withinTenPercent','invalidFilenames','missingSize','articleHeadlineCollisions')} for r in failures],ensure_ascii=False))
print('Observed real source comparisons:',[(r['engine'],r['comparable'],r['withinTenPercent']) for r in rows])
