(function () {
  if (window.__fmpScan) { window.__fmpScan(); return; }
  const visited = new Set(), emitted = new Set(), failed = new Set();
  const provider = __PROVIDER_JSON__;
  const searchQuery = __QUERY_JSON__;
  const articleProvider = /(bdflixs\.com|pomo\.mom|hdzu\.org)/i.test(provider);
  const directProvider = /dobt\.cc/i.test(provider);
  const clean = x => (x || '').replace(/\s+/g, ' ').trim();
  function dismissAds() {
    const closeLabel = /^(close|dismiss|skip(?:\s+ad)?|×|✕|✖|关闭|關閉|跳过广告|跳過廣告|关闭广告|關閉廣告)$/i;
    const adHint = /(^|[\s_-])(ad|ads|advert|advertisement|popup|popunder)([\s_-]|$)|广告|廣告/i;
    for (const button of document.querySelectorAll('button,a,[role="button"],[aria-label],[title]')) {
      const label = clean([button.textContent, button.getAttribute('aria-label'), button.title].join(' '));
      if (!closeLabel.test(label)) continue;
      const layer = button.closest('[class],[id],[role="dialog"]');
      if (layer && adHint.test(`${layer.id || ''} ${layer.className || ''} ${layer.textContent || ''}`)) button.click();
    }
    for (const layer of document.querySelectorAll('body *')) {
      if (!(layer instanceof HTMLElement)) continue;
      const style = getComputedStyle(layer);
      if (style.position !== 'fixed' || Number(style.zIndex || 0) < 10) continue;
      const hint = `${layer.id || ''} ${typeof layer.className === 'string' ? layer.className : ''} ${layer.getAttribute('aria-label') || ''}`;
      if (adHint.test(hint) && layer !== document.body) layer.remove();
    }
    for (const frame of document.querySelectorAll('iframe[src]')) {
      const style = getComputedStyle(frame);
      if ((style.position === 'fixed' || style.position === 'absolute') && adHint.test(frame.src)) frame.remove();
    }
  }
  const resourceName=x=>{const t=clean(x);return /magnet:\?|^https?:|^link_blocked$|^(?:(?:磁力|magnet)(?:下载|链接)?|下载|复制|播放|查看详[情细]|详情|详细|查看|更多|点击查看|点击下载)$/i.test(t)?'':t;};
  const decode = x => { const e = document.createElement('textarea'); e.innerHTML = x; return e.value; };
  let running = false, pending = 0; const linkErrors=[]; const metadata = new Map();
  const pagerSelector='.pagination,.pager,.pages,.page-numbers';
  function currentPageNumber() {
    const appPage=new URL(location.href).searchParams.get('__fmp_app_page');
    if(appPage&&Number.isFinite(parseInt(appPage,10))&&parseInt(appPage,10)>0)return parseInt(appPage,10);
    const active=document.querySelector(`${pagerSelector} .current,${pagerSelector} .active,${pagerSelector} [aria-current=page]`);
    const value=active&&parseInt(clean(active.textContent),10); if(Number.isFinite(value)&&value>0)return value;
    const params=new URL(location.href).searchParams;
    for(const key of ['__fmp_app_page','page','p','pg','pageNo','pageNum']){const number=parseInt(params.get(key)||'',10);if(Number.isFinite(number)&&number>0)return number;}
    return 1;
  }
  function sourcePageNumber(){
    const active=document.querySelector(`${pagerSelector} .current,${pagerSelector} .active,${pagerSelector} [aria-current=page]`);
    const value=active&&parseInt(clean(active.textContent),10);if(Number.isFinite(value)&&value>0)return value;
    const params=new URL(location.href).searchParams;
    for(const key of ['page','p','pg','pageNo','pageNum']){const n=parseInt(params.get(key)||'',10);if(Number.isFinite(n)&&n>0)return n;}
    const match=/\/page\/(\d+)/.exec(location.pathname);return match?parseInt(match[1],10):1;
  }
  function nextUrl() {
    const anchors = [...document.querySelectorAll('a[href]')];
    const explicit = anchors.find(a => a.rel === 'next' || /\bnext\b/i.test(typeof a.className==='string'?a.className:''));
    if (explicit && !explicit.closest('[aria-disabled=true],.disabled')) {
      const u = new URL(explicit.href, location.href); if (/^https?:$/.test(u.protocol) && u.href !== location.href) return u.href;
    }
    const n = sourcePageNumber();
    const numbered = anchors.find(a => a.closest('.pagination,.pager,.pages,.page-numbers') && parseInt(clean(a.textContent),10) === n+1);
    return numbered ? numbered.href : '';
  }
  function info() {
    const pager=document.querySelector(pagerSelector), scope=pager||document;
    const pages=[...scope.querySelectorAll('a[href]')].map(a=>({page:parseInt(clean(a.textContent),10),url:a.href})).filter(p=>p.page>0);
    const totalText=clean(document.body.textContent||'');
    const totalMatch=/(?:total\s*)(\d+)\s*pages?/i.exec(totalText);
    const last=[...scope.querySelectorAll('a[href]')].find(a=>/^last(?:\s*page)?$/i.test(clean(a.textContent||a.getAttribute('aria-label'))));
    const lastParam=last&&(()=>{const params=new URL(last.href,location.href).searchParams;for(const key of ['page','p','pg','pageNo','pageNum']){const n=parseInt(params.get(key)||'',10);if(Number.isFinite(n)&&n>0)return n;}return 0;})();
    const current=currentPageNumber();
    let next=nextUrl(), mappedPages=pages, mappedTotal=0;
    if(articleProvider){
      const articles=siteArticleLinks(document), sourcePage=Math.floor((current-1)/10)+1, pagerNext=nextUrl();
      mappedPages=articles.map((a,i)=>({page:(sourcePage-1)*10+i+1,url:withAppPage(location.href,(sourcePage-1)*10+i+1)}));
      const countMatch=/(\d+)\s*(?:\u7bc7|\u6761|\u4e2a\u7ed3\u679c|results)/i.exec(totalText);
      mappedTotal=countMatch?parseInt(countMatch[1],10):(pagerNext?sourcePage*10+1:Math.max(0,...mappedPages.map(p=>p.page)));
      if((current-1)%10+1<articles.length) next=withAppPage(location.href,current+1);
      else if(pagerNext) next=withAppPage(pagerNext,current+1);
      else next='';
    }
    const explicitTotal=totalMatch?+(totalMatch[1]||totalMatch[2]):0;
    const visibleLastPage=Math.max(0,...pages.map(p=>p.page));
    const totalPages=mappedTotal||explicitTotal||lastParam||visibleLastPage||(next?current+1:current);
    const waitingForDobtFrame=directProvider&&location.hostname.toLowerCase().includes('mg.dobt.cc');
    window.FreeMagnetResults.onPageInfo(JSON.stringify({url:location.href,page:current,next:next,pending:pending,failures:failed.size,errors:[...failed],linkErrors:linkErrors,running:running,pages:mappedPages,totalPages:totalPages,emitted:emitted.size,visited:visited.size,candidates:[...document.querySelectorAll('a[href]')].filter(a=>a.href.indexOf('detail')>=0).map(a=>({href:a.href,text:clean(a.textContent),origin:a.origin,locOrigin:location.origin,protocol:a.protocol,pagination:!!a.closest(pagerSelector),rel:a.rel})),complete:document.readyState==="complete"&&!running&&pending===0&&!waitingForDobtFrame}));
  }
  function withAppPage(raw,page){const u=new URL(raw,location.href);u.searchParams.set('__fmp_app_page',String(page));return u.href;}
  function siteArticleLinks(doc){
    let rows=[];
    if(/bdflixs\.com/i.test(provider)) rows=[...doc.querySelectorAll('article.post-item-list h2.entry-title a[href],article.post-item-list h2 a[href]')];
    else if(/pomo\.mom/i.test(provider)) {
      const q=clean(searchQuery).toLowerCase();
      rows=[...doc.querySelectorAll('.topic-item .topic-title a[href],.topic-item h2 a[href],main h1 a[href],main a[href]')]
        .filter(a=>!q||clean([a.textContent,a.title,a.closest('article,.card,.movie-item,.topic-item')?.textContent].join(' ')).toLowerCase().includes(q));
    }
    else if(/hdzu\.org/i.test(provider)) rows=[...doc.querySelectorAll('a[href^="/t/"],a[href*="/t/"]')].filter(a=>a.closest('.topic-item,.movie-item,.media,.panel-body,#list-topic'));
    return [...new Map(rows.map(a=>[new URL(a.href,doc.baseURI).href,a])).values()];
  }
  function resourceTime(node, count) {
    if(!node)return '';
    const doc=node.ownerDocument;
    const time=node.querySelector('time[datetime],time')||(doc&&doc.querySelector('time[datetime],time'));
    let value=time&&(time.getAttribute('datetime')||time.textContent);
    if(!value&&doc!==document) {
      const meta=doc.querySelector('meta[property="article:published_time"],meta[itemprop="datePublished"],meta[name="date"]');
      value=meta&&meta.content;
    }
    if(!value) {
      const match=/(?:发布时间|发布日期|发布于|上传时间|添加时间|创建时间|日期|时间)\s*[:：]?\s*((?:19|20)\d{2}[-/.年]\d{1,2}[-/.月]\d{1,2}日?(?:[ T]\d{1,2}:\d{2}(?::\d{2})?)?|刚刚|今天|昨天|前天|\d+\s*(?:分钟|小时|天|周|个月|年)前)/.exec(clean(node.textContent));
      value=match&&match[1];
    }
    return resourceDay(value);
  }
  function resourceDay(input) {
    const value=clean(input); if(!value)return '';
    const date=/(19|20)\d{2}[-/.年](\d{1,2})[-/.月](\d{1,2})/.exec(value);
    if(date){const year=/(?:19|20)\d{2}/.exec(value)?.[0]||'';return `${year}-${String(date[2]).padStart(2,'0')}-${String(date[3]).padStart(2,'0')}`;}
    const now=new Date(), relative=/(\d+)\s*(分钟|小时|天|周|个月|年)前/.exec(value),day=d=>`${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')}`;
    if(/刚刚|今天/.test(value))return day(now);
    if(/昨天/.test(value))now.setDate(now.getDate()-1);
    else if(/前天/.test(value))now.setDate(now.getDate()-2);
    else if(relative){const n=+relative[1],unit=relative[2];if(unit==='分钟'||unit==='小时'){}else if(unit==='天')now.setDate(now.getDate()-n);else if(unit==='周')now.setDate(now.getDate()-7*n);else if(unit==='个月')now.setMonth(now.getMonth()-n);else now.setFullYear(now.getFullYear()-n);}
    else return value;
    return day(now);
  }
  function details(node, uri) {
    const chunks=[];if(node){const walker=document.createTreeWalker(node,NodeFilter.SHOW_TEXT);let part;while((part=walker.nextNode()))if(!part.parentElement.closest('script,style,noscript'))chunks.push(part.textContent);}
    const attributes=node?[...node.querySelectorAll('[data-size],[data-filesize],[data-file-size],[aria-label],[title]')].map(x=>[x.getAttribute('data-size'),x.getAttribute('data-filesize'),x.getAttribute('data-file-size'),x.getAttribute('aria-label'),x.getAttribute('title')].filter(Boolean).join(' ')).join(' '):'';
    const text=clean(chunks.join(' ')+' '+attributes).replace(/magnet:\?[^\s<>]+/ig,'').replace(/https?:\/\/[^\s<>]+/ig,'');
    const occurrences=node?(node.innerHTML.match(/magnet:\?/ig)||[]).length:0;
    const m=/(?:[?&])xl=(\d+)/i.exec(uri), labeled=/(?:\u5927\u5c0f|size|file\s*size|\u6587\u4ef6\u5927\u5c0f)\s*[:：]?\s*(\d+(?:[.,]\d+)?)\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B|T|G|M|K|\u5b57\u8282)(?![a-z0-9])/i.exec(text), generic=/(?<![a-z0-9])(\d+(?:[.,]\d+)?)\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B|T|G|M|K|\u5b57\u8282)(?![a-z0-9])/i.exec(text), sizeMatch=labeled||(occurrences<=2?generic:null);
    let bytes=m?+m[1]:0, sizeText='';
    if(sizeMatch){const unit=sizeMatch[2].toUpperCase();const power=unit.startsWith('T')?4:unit.startsWith('G')?3:unit.startsWith('M')?2:unit.startsWith('K')?1:0;
      sizeText=sizeMatch[1].replace(',','.')+sizeMatch[2];if(!bytes)bytes=Math.round(parseFloat(sizeMatch[1].replace(',','.'))*Math.pow(unit.includes('I')?1024:1000,power));}
    const category=/纪录片/.test(text)?'纪录片':/动漫|动画/.test(text)?'动漫':/剧集|电视剧|连续剧/.test(text)?'剧集':/电影/.test(text)?'电影':'视频';
    const docText=node&&node.ownerDocument!==document?clean(node.ownerDocument.body&&node.ownerDocument.body.textContent):'';
    const score=/(?:热度|人气|浏览量|播放量|做种|下载次数|score)\s*[:：]?\s*(\d+(?:\.\d+)?)/i.exec(text)||/(?:热度|人气|浏览量|播放量|做种|下载次数|score)\s*[:：]?\s*(\d+(?:\.\d+)?)/i.exec(docText);
    const formatSource=clean((node&&node.textContent||'')+' '+uri+' '+(node&&node.querySelector('h1,h2,h3,h4,.title,.name')?.textContent||''));
    const formatMatch=/\.((?:mp4|m4v|mkv|webm|avi|mov|ts|m2ts|mpeg|mpg|vob|flv|wmv|rmvb?|ogv|3gp|h264|h265|hevc|zip|rar|7z|tar|gz|bz2|xz|iso|pdf|srt|ass|ssa|vtt|mp3|flac|wav|aac|m4a|docx?|xlsx?|pptx?))\b/i.exec(formatSource);
    const countMatch=/(?:文件数|文件数量|包含文件|共)\s*[:：]?\s*(\d+)\s*(?:个文件|个|files?)?/i.exec(text);
    const fileCount=countMatch?parseInt(countMatch[1],10):0;
    return {bytes:bytes,sizeText:sizeText,type:category,heat:score?score[1]:'',publishedAt:resourceTime(node,occurrences),format:formatMatch?'.'+formatMatch[1].toUpperCase():'',fileCount:fileCount};
  }
  function emit(uri, title, node) {
    uri=decode(uri).trim(); if (!/^magnet:\?/i.test(uri)) return;
    let dn=''; const m=/(?:[?&])dn=([^&]+)/i.exec(uri);
    if(m)try{dn=decodeURIComponent(m[1].replace(/\+/g,' '));}catch(_){}
    const data=details(node,uri), old=metadata.get(uri);
    const validTitle=resourceName(title);
    const value={title:validTitle||resourceName(dn)||'待获取文件名',source:uri,...data};
    if(old){if(!data.bytes && old.bytes) {value.bytes=old.bytes;value.sizeText=old.sizeText;} if(value.title==='待获取文件名')value.title=old.title;if(!value.publishedAt)value.publishedAt=old.publishedAt;if(!value.format)value.format=old.format;}
    if(old && JSON.stringify(old)===JSON.stringify(value))return;
    emitted.add(uri);metadata.set(uri,value);window.FreeMagnetResults.onResults(JSON.stringify([value]));
  }
  function parse(doc, fallback) {
    [...doc.querySelectorAll('a[href],[data-magnet],[data-url],input[value],textarea')].forEach(a=>{
      const uri=a.getAttribute('data-magnet')||a.getAttribute('data-url')||a.getAttribute('href')||a.value||'';
      let row=a.closest('article,.result,.search-item,.item,.download-item,.magnet-item,.torrent-item,li,tr,.card,.panel');
      if(!row){let parent=a;for(let depth=0;depth<6&&parent.parentElement;depth++){parent=parent.parentElement;const text=clean(parent.textContent);const magnets=parent.querySelectorAll('a[href^="magnet:"],[data-magnet],[data-url]').length;if(text.length<2400&&magnets<=2&&/(?:\u5927\u5c0f|size|file\s*size|\u6587\u4ef6\u5927\u5c0f|\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB)\b)/i.test(text)){row=parent;break;}}}
      const heading=row && row.querySelector('h1,h2,h3,h4,.title,.name,.item-title,.result-title,.search-title');
      const name=[heading && heading.textContent,a.textContent,a.title,fallback,doc!==document?doc.title:''].map(resourceName).find(Boolean)||'';
      emit(uri,name,row || (doc!==document?doc.body:null));
    });
    const pattern=/magnet:\?[^"'<>\s]+/ig; let m;
    const html=doc.documentElement?doc.documentElement.outerHTML:'';
    while((m=pattern.exec(html))) {if(!emitted.has(decode(m[0])))emit(m[0],fallback,null);}
  }
  window.__fmpScan=function(){
    if(window.__fmpStopped)return;dismissAds();parse(document,directProvider?'':document.title); if(running&&pending>0){info();return;} running=true;
    if(articleProvider){
      const appPage=parseInt(new URL(location.href).searchParams.get('__fmp_app_page')||'1',10)||1;
      const articles=siteArticleLinks(document), index=(appPage-1)%10, selected=articles[index];
      if(!selected){running=false;info();return;}
      const target=new URL(selected.href,location.href).href;pending=1;info();
      fetch(target,{credentials:'include'}).then(r=>{if(!r.ok)throw Error(r.status);return r.text();}).then(html=>{if(!window.__fmpStopped)parse(new DOMParser().parseFromString(html,'text/html'),clean(selected.textContent));})
        .catch(()=>failed.add(target)).finally(()=>{pending=0;running=false;info();});
      return;
    }
    if(directProvider){running=false;info();return;}
    const links=[...document.querySelectorAll('a[href]')].filter(a=>{
      try{
        const tests={protocol:/^https?:$/.test(a.protocol),origin:a.origin===location.origin,
          different:a.href!==location.href,unvisited:!visited.has(a.href),
          notPager:!a.closest('.pagination,.pager,.pages,.page-numbers'),
          notNext:a.rel!=='next'&&a.rel!=='prev',
          name:!/^(首页|上一页|下一页|上页|下页|返回|登录|注册|next|previous|\d+)$/i.test(clean(a.textContent)),
          text:clean(a.textContent||a.title).length>0};
        if(a.href.indexOf('detail')>=0)linkErrors.push(JSON.stringify({href:a.href,tests:tests}));
        return Object.values(tests).every(Boolean);
      }catch(e){linkErrors.push(String(e));return false;}
    });
    const urls=[...new Map(links.map(a=>[a.href,a])).values()]; pending=urls.length; linkErrors.push('detail-candidates='+urls.length); if(!pending){running=false;info();return;} info();
    async function worker(){
      while(urls.length){
        const a=urls.shift();visited.add(a.href);const controller=new AbortController();const timer=setTimeout(()=>controller.abort(),12000);
        try{const response=await fetch(a.href,{credentials:'include',signal:controller.signal});if(!response.ok)throw Error(response.status);
          if(!window.__fmpStopped)parse(new DOMParser().parseFromString(await response.text(),'text/html'),[a.title,a.textContent,a.closest('article,.result,.item,li,.card')?.querySelector('h1,h2,h3,h4,.title,.entry-title')?.textContent].map(resourceName).find(Boolean)||'');failed.delete(a.href);
        }catch(_){failed.add(a.href);}finally{clearTimeout(timer);pending--;info();}
      }
    }
    Promise.all(Array.from({length:6},worker)).then(()=>{running=false;info();},e=>{linkErrors.push('worker:'+String(e));running=false;info();});
  };
  window.__fmpScan();
  const observer=new MutationObserver(()=>window.__fmpScan());
  if(document.documentElement)observer.observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['href','data-magnet']});
  setTimeout(()=>observer.disconnect(),40000);
})();
