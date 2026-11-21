(function () {
  if (window.__fmpScan) { window.__fmpScan(); return; }
  const visited = new Set(), emitted = new Set(), failed = new Set();
  const provider = __PROVIDER_JSON__;
  const searchQuery = __QUERY_JSON__;
  const articleProvider = /(bdflixs\.com|pomo\.mom|hdzu\.org)/i.test(provider);
  const sourceNativeProvider = /(mg\.dobt\.cc|clg\.im|ciliduo\.(?:org|cyou|de))/i.test(provider);
  const directProvider = /(dobt\.cc|ciliduo\.(?:org|cyou|de))/i.test(provider);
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
  const genericResourceName=/^(?:(?:磁力(?:链接|地址)?|magnet(?:\s*link)?|下载(?:链接)?|复制(?:下载链接|磁力链接|链接)?|播放|云播|在线观看|复制下载链接)(?:\s*[·:：|—-]\s*(?:格式待解析|待解析|未知格式))?|格式待解析|待获取文件名|待获取资源名|磁力资源|link_blocked|\[\s*\]|\(\s*\)|（\s*）)$/i;
  const resourceName=x=>{const t=clean(x);return /magnet:\?|^https?:|^link_blocked$/i.test(t)||genericResourceName.test(t)?'':t;};
  const decode = x => { const e = document.createElement('textarea'); e.innerHTML = x; return e.value; };
  const magnetPattern=/magnet:\?[^\s"'<>`]+/i;
  function magnetFrom(value){const text=decode(String(value||''));const match=magnetPattern.exec(text);return match?match[0].replace(/[),.;\]}]+$/,''):'';}
  function magnetCount(node){
    if(!node)return 0;
    const values=new Set();
    for(const el of [node,...node.querySelectorAll('[href],[data-magnet],[data-url],[data-clipboard-text],[data-clipboard],[onclick]')]){
      for(const key of ['href','data-magnet','data-url','data-clipboard-text','data-clipboard','onclick']){
        const uri=magnetFrom(el.getAttribute&&el.getAttribute(key));if(uri){const hash=/(?:[?&])xt=urn:btih:([^&]+)/i.exec(uri);values.add(hash?hash[1].toLowerCase():uri);}
      }
    }
    return values.size;
  }
  function filenameText(value){
    let text=clean(value).replace(/magnet:\?[^\s<>]+/ig,' ').replace(/https?:\/\/[^\s<>]+/ig,' ');
    text=text.replace(/(?:磁力链接|磁力地址|磁力|magnet\s*link|复制下载链接|复制磁力|复制链接|复制|下载链接|下载|播放|云播|在线观看|格式待解析|待解析|未知格式)/ig,' ');
    text=text.replace(/(?:文件名|资源名|资源名称|名称)\s*[:：]\s*/ig,' ');
    text=text.replace(/(?:文件)?大小\s*[:：]?\s*\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB|字节|B)\b/ig,' ');
    text=text.replace(/[\[(（]\s*\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB)\s*[\])）]/ig,' ');
    text=text.replace(/\b\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB)\b/ig,' ');
    text=text.replace(/(?:发布时间|发布日期|上传时间|添加时间|创建时间|热度|人气|文件数|文件数量|包含文件)\s*[:：]?\s*[^|·,，;；]+/ig,' ');
    text=text.replace(/[|·•]+/g,' ').replace(/\s+/g,' ').replace(/^[\s:：\-—()（）]+|[\s:：\-—()（）]+$/g,'').trim();
    return resourceName(text);
  }
  function resourceRow(element){
    if(!element)return null;
    let node=element,best=null,bestScore=-Infinity;
    for(let depth=0;node&&node!==node.ownerDocument.body&&depth<10;depth++,node=node.parentElement){
      const text=clean(node.textContent||'');
      if(text.length>1800)break;
      const count=magnetCount(node);
      if(count>1)break;
      const candidate=filenameText(text);
      if(candidate){
        const hasSize=/(?:大小|文件大小|size|file\s*size)\s*[:：]?\s*\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB|字节|B|T|G|M|K)(?![a-z0-9])|[\[(（]\s*\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB)\s*[\])）]|\b\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB)\b/i.test(text);
        const score=(hasSize?100:0)-depth+Math.min(candidate.length,240)/240;
        if(score>bestScore){best=node;bestScore=score;}
        if(hasSize)return node;
      }
    }
    if(best)return best;
    const structural=element.closest('tr,li,dd,.magnet-item,.torrent-item,.download-item,.resource-item,.file-item,[class*="magnet"],[class*="torrent"],[class*="resource"],[class*="download"],[class*="file"]');
    return structural&&magnetCount(structural)<=1?structural:(element.parentElement||element);
  }
  function providerFilename(node,uri){
    if(!node)return '';
    // Prefer fields that explicitly describe a file. Generic title attributes often
    // belong to copy buttons (for example title="[]") and are not resource names.
    const explicit=[...node.querySelectorAll('[data-filename],[data-file-name],[data-name],[data-title]')]
      .map(el=>el.getAttribute('data-filename')||el.getAttribute('data-file-name')||el.getAttribute('data-name')||el.getAttribute('data-title'))
      .map(resourceName).find(Boolean);
    if(explicit)return explicit;
    const heading=[...node.querySelectorAll('h1,h2,h3,h4,h5,.file-title,.filename,.file-name,.magnet-title,.torrent-title,.resource-title,.resource-name,.result-title,.title,.name,[class*="file-title"],[class*="file-name"],[class*="filename"],[class*="resource-title"]')]
      .map(el=>filenameText(el.textContent)).find(Boolean);
    if(heading)return heading;
    const titled=[...node.querySelectorAll('[title]')]
      .filter(el=>!el.matches('button,[role="button"],.copy,[class*="copy"],[class*="action"]'))
      .map(el=>el.getAttribute('title')).map(resourceName).find(Boolean);
    if(titled)return titled;
    const clone=node.cloneNode(true);
    clone.querySelectorAll('script,style,noscript,button,[role="button"],.copy,[class*="copy"],[class*="action"]').forEach(el=>el.remove());
    const uriName=(()=>{const match=/(?:[?&])dn=([^&]+)/i.exec(uri||'');if(!match)return '';try{return resourceName(decodeURIComponent(match[1].replace(/\+/g,' ')));}catch(_){return '';}})();
    return filenameText(clone.textContent)||uriName;
  }
  let running = false, pending = 0; const linkErrors=[]; const metadata = new Map();
  const pagerSelector='.pagination,.pager,.pages,.page-numbers,.fenye,.pagebar,.layui-laypage,.laypage,.pagination-container,.page-navigator';
  function activeNumericPageNumber(includeLayui) {
    const selectors = includeLayui
      ? `${pagerSelector} .layui-laypage-curr,${pagerSelector} a.current,${pagerSelector} a.active,${pagerSelector} a[aria-current=page],${pagerSelector} li.active a`
      : `${pagerSelector} a.current,${pagerSelector} a.active,${pagerSelector} a[aria-current=page],${pagerSelector} li.active a`;
    for (const element of document.querySelectorAll(selectors)) {
      const match = /^\d+$/.exec(clean(element.textContent));
      if (match) return parseInt(match[0], 10);
    }
    return 0;
  }
  function currentPageNumber() {
    const appPage=parseInt(window.__fmpAppPage||'',10);
    if(Number.isFinite(appPage)&&appPage>0)return appPage;
    const params=new URL(location.href).searchParams;
    const urlPages=['__fmp_app_page','page','p','pg','pageNo','pageNum']
      .map(key=>parseInt(params.get(key)||'',10)).filter(number=>Number.isFinite(number)&&number>0);
    const pathPage=/\/page\/(\d+)/.exec(location.pathname);
    if(pathPage)urlPages.push(parseInt(pathPage[1],10));
    return Math.max(1,activeNumericPageNumber(true),...urlPages);
  }
  function sourcePageNumber(){
    const appPage=parseInt(window.__fmpAppPage||'',10);
    if(Number.isFinite(appPage)&&appPage>0)return appPage;
    const activePage = activeNumericPageNumber(true);
    if (activePage > 0) return activePage;
    const params=new URL(location.href).searchParams;
    for(const key of ['page','p','pg','pageNo','pageNum']){const n=parseInt(params.get(key)||'',10);if(Number.isFinite(n)&&n>0)return n;}
    const match=/\/page\/(\d+)/.exec(location.pathname);return match?parseInt(match[1],10):1;
  }
  function inPager(a) {
    if (a.closest(pagerSelector)) return true;
    for (let node=a, depth=0; node && depth<5; node=node.parentElement,depth++) {
      const marker=`${node.id||''} ${typeof node.className==='string'?node.className:''} ${node.getAttribute&&node.getAttribute('aria-label')||''}`;
      if (/(?:^|[ _-])(page|pager|pagination|fenye|pagebar|pagenav|listnav|laypage)(?:$|[ _-])/i.test(marker)) return true;
    }
    const label=clean(`${a.textContent||''} ${a.getAttribute('aria-label')||''} ${a.title||''} ${typeof a.className==='string'?a.className:''}`);
    return a.rel==='next'||a.rel==='prev'||/(?:^|[ _-])next(?:$|[ _-])/i.test(label)||/^(?:\u4e0b\u4e00\u9875|\u4e0b\u9875|\u540e\u4e00\u9875|next|›|»|>|\u672b\u9875|\u6700\u540e\u4e00\u9875)$/i.test(label);
  }
  function isNextPageAnchor(a) {
    const label=clean(`${a.textContent||''} ${a.getAttribute('aria-label')||''} ${a.title||''} ${typeof a.className==='string'?a.className:''}`);
    return a.rel==='next'||/(?:^|[ _-])next(?:$|[ _-])/i.test(label)||/^(?:\u4e0b\u4e00\u9875|\u4e0b\u9875|\u540e\u4e00\u9875|next|›|»|>|\u672b\u9875|\u6700\u540e\u4e00\u9875)$/i.test(label);
  }
  function nextUrl() {
    const anchors = [...document.querySelectorAll('a[href]')];
    const pagers = [...document.querySelectorAll(pagerSelector)];
    const explicit = anchors.find(a => inPager(a) && isNextPageAnchor(a));
    if (explicit && !explicit.closest('[aria-disabled=true],.disabled')) {
      const raw = explicit.getAttribute('href') || explicit.href;
      if (/^javascript:/i.test(raw)) return raw;
      const u = new URL(raw, location.href); if (/^https?:$/.test(u.protocol) && u.href !== location.href) return u.href;
    }
    const n = sourcePageNumber();
    const numbered = anchors.find(a => inPager(a) && parseInt(clean(a.textContent),10) === n+1);
    return numbered ? (numbered.getAttribute('href') || numbered.href) : '';
  }
  function info() {
    const pagerAnchors=[...document.querySelectorAll('a[href]')].filter(inPager);
    const pages=[...new Map(pagerAnchors.map(a=>({page:parseInt(clean(a.textContent),10),url:a.href})).filter(p=>p.page>0).map(p=>[p.page,p])).values()];
    const totalText=clean(document.body.textContent||'');
    const totalMatch=/(?:total\s*)(\d+)\s*pages?/i.exec(totalText);
    const last=pagerAnchors.find(a=>/^last(?:\s*page)?$|末页|最后一页/i.test(clean(a.textContent||a.getAttribute('aria-label'))));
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
    const localizedTotal=/(?:共\s*)(\d+)\s*页/.exec(totalText)||/(\d+)\s*页(?:共|\/|$)/.exec(totalText);
    const explicitTotal=totalMatch?+(totalMatch[1]||totalMatch[2]):localizedTotal?+localizedTotal[1]:0;
    const visibleLastPage=Math.max(0,...pages.map(p=>p.page));
    // For source-native search pages, the site's live next link is authoritative.
    // Some pages advertise a stale/fixed total (dobt currently shows five while
    // returning a usable next link), so expose the next page instead of locking
    // navigation to that stale total.
    const sourceTotal = sourceNativeProvider
      ? Math.max(explicitTotal,lastParam,visibleLastPage,current+(next?1:0))
      : 0;
    const totalPages=mappedTotal||sourceTotal||explicitTotal||lastParam||(next?Math.max(visibleLastPage,current+1):visibleLastPage||current);
    const waitingForDobtFrame=directProvider&&location.hostname.toLowerCase().includes('mg.dobt.cc');
    const waitingForCiliduoRoute=/ciliduo\.org/i.test(provider)&&
      (['ciliduo.org','ciliduo.cyou'].includes(location.hostname.toLowerCase())||/加载中/i.test(document.title));
    window.FreeMagnetResults.onPageInfoFrom(location.href, JSON.stringify({url:location.href,page:current,next:next,pending:pending,failures:failed.size,errors:[...failed],linkErrors:linkErrors,running:running,pages:mappedPages,pagerLinks:pagerAnchors.map(a=>({href:a.href,text:clean(a.textContent),rel:a.rel,classes:typeof a.className==='string'?a.className:'',parent:a.parentElement&&a.parentElement.className})),totalPages:totalPages,emitted:emitted.size,visited:visited.size,candidates:[...document.querySelectorAll('a[href]')].filter(a=>a.href.indexOf('detail')>=0).map(a=>({href:a.href,text:clean(a.textContent),origin:a.origin,locOrigin:location.origin,protocol:a.protocol,pagination:!!a.closest(pagerSelector),rel:a.rel})),complete:document.readyState==="complete"&&!running&&pending===0&&!waitingForDobtFrame&&!waitingForCiliduoRoute}));
  }
  function ciliduoAddressPageUrl(){
    const normalizeHost=host=>host.toLowerCase().replace(/^www\./,'');
    const host=normalizeHost(location.hostname);
    if(!provider.toLowerCase().includes('ciliduo.org')||!['ciliduo.org','ciliduo.cyou'].includes(host))return '';
    const links=[...document.querySelectorAll('a[href]')];
    // Follow the address published by each entry page in order. The domain
    // changes over time, so never hard-code the final search host.
    if(host==='ciliduo.org'){
      const intermediate=links.map(link=>link.href).find(raw=>{
        try{return normalizeHost(new URL(raw,location.href).hostname)==='ciliduo.cyou';}catch(_){return false;}
      });
      if(intermediate)return intermediate;
    }
    const publishedLink=links.find(link=>{
      try{
        const target=new URL(link.href,location.href);
        const nextHost=normalizeHost(target.hostname);
        const label=clean(link.textContent||link.title);
        return target.protocol==='https:' && nextHost!==host &&
          !['ciliduo.org','ciliduo.cyou'].includes(nextHost) &&
          (/^https?:\/\//i.test(label)||/最新|备用网址|最新地址|点击进入|访问网站/.test(label)||link.matches('a.jump'));
      }catch(_){return false;}
    });
    if(publishedLink)return publishedLink.href;
    const encoded=[...document.scripts].map(script=>/\bvar\s+spans\s*=\s*['"]([A-Za-z0-9+/=]+)['"]/.exec(script.textContent||'')?.[1]).find(Boolean);
    if(encoded){
      try{
        const target=new URL('https://'+atob(encoded));
        if(!['ciliduo.org','ciliduo.cyou'].includes(normalizeHost(target.hostname)))return target.href;
      }catch(_){}
    }
    return '';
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
    else if(/hdzu\.org/i.test(provider)) rows=[...doc.querySelectorAll('a[href^="/t/"],a[href*="/t/"]')]
      .filter(a=>/^\/t\/\d+(?:\/|$)/.test(new URL(a.href,doc.baseURI).pathname)&&!a.closest(pagerSelector)&&a.rel!=='next'&&a.rel!=='prev'&&clean(a.textContent||a.title).length>0);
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
    const attributes=node?[...node.querySelectorAll('[data-size],[data-filesize],[data-file-size],[aria-label],[title],[data-filename],[data-file-name],[data-name]')].map(x=>[x.getAttribute('data-size'),x.getAttribute('data-filesize'),x.getAttribute('data-file-size'),x.getAttribute('aria-label'),x.getAttribute('title'),x.getAttribute('data-filename'),x.getAttribute('data-file-name'),x.getAttribute('data-name')].filter(Boolean).join(' ')).join(' '):'';
    const text=clean(chunks.join(' ')+' '+attributes).replace(/magnet:\?[^\s<>]+/ig,'').replace(/https?:\/\/[^\s<>]+/ig,'');
    const occurrences=node?(node.innerHTML.match(/magnet:\?/ig)||[]).length:0;
    const m=/(?:[?&])xl=(\d+)/i.exec(uri), labeled=/(?:\u5927\u5c0f|size|file\s*size|\u6587\u4ef6\u5927\u5c0f)\s*[:：]?\s*(\d+(?:[.,]\d+)?)\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B|T|G|M|K|\u5b57\u8282)(?![a-z0-9])/i.exec(text), generic=/(?<![a-z0-9])(\d+(?:[.,]\d+)?)\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B|\u5b57\u8282)(?![a-z0-9])/i.exec(text), sizeMatch=labeled||(magnetCount(node)<=1?generic:null);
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
  function emit(uri, title, node, sourceMatched) {
    uri=decode(uri).trim(); if (!/^magnet:\?/i.test(uri)) return;
    let dn=''; const m=/(?:[?&])dn=([^&]+)/i.exec(uri);
    if(m)try{dn=decodeURIComponent(m[1].replace(/\+/g,' '));}catch(_){}
    const data=details(node,uri), old=metadata.get(uri);
    const siteTitle=articleProvider||sourceNativeProvider?providerFilename(node,uri):'';
    const validTitle=resourceName(siteTitle)||resourceName(dn)||(!articleProvider?resourceName(title):'');
    const value={title:validTitle||resourceName(dn)||'待获取文件名',source:uri,sourceMatched:!!sourceMatched,page:currentPageNumber(),...data};
    if(old){if(!data.bytes && old.bytes) {value.bytes=old.bytes;value.sizeText=old.sizeText;} if(value.title==='待获取文件名')value.title=old.title;if(!value.publishedAt)value.publishedAt=old.publishedAt;if(!value.format)value.format=old.format;}
    if(old && JSON.stringify(old)===JSON.stringify(value))return;
    emitted.add(uri);metadata.set(uri,value);window.FreeMagnetResults.onResultsFrom(location.href,JSON.stringify([value]));
  }
  function parse(doc, fallback) {
    [...doc.querySelectorAll('a[href],[data-magnet],[data-url],[data-clipboard-text],[data-clipboard],[onclick],input[value],textarea')].forEach(a=>{
      const values=['data-magnet','data-url','data-clipboard-text','data-clipboard','href','onclick','value'].map(key=>a.getAttribute&&a.getAttribute(key)).filter(Boolean);
      if(a.value)values.push(a.value);
      const uri=values.map(magnetFrom).find(Boolean)||'';
      if(!uri)return;
      const row=resourceRow(a);
      const heading=row && row.querySelector('h1,h2,h3,h4,.filename,.file-name,.magnet-title,.torrent-title,.resource-title,.title,.name,.item-title,.result-title,.search-title');
      const name=[heading && heading.textContent,a.getAttribute&&a.getAttribute('data-filename'),a.title,a.textContent,fallback].map(resourceName).find(Boolean)||'';
      emit(uri,name,row || (doc!==document?doc.body:null),doc===document||articleProvider||sourceNativeProvider);
    });
    const pattern=/magnet:\?[^"'<>\s]+/ig; let m;
    const html=doc.documentElement?doc.documentElement.outerHTML:'';
    while((m=pattern.exec(html))) {const uri=decode(m[0]);if(!emitted.has(uri)){const element=[...doc.querySelectorAll('a,button,[data-magnet],[data-url],[onclick],[data-clipboard-text],[data-clipboard]')].find(el=>['href','onclick','data-magnet','data-url','data-clipboard-text','data-clipboard'].some(key=>(el.getAttribute(key)||'').includes(m[0])));emit(uri,fallback,element?resourceRow(element):(doc!==document?doc.body:null),doc===document||articleProvider||sourceNativeProvider);}}
  }
  window.__fmpScan=function(){
    if(window.__fmpStopped)return;
    const addressPage=ciliduoAddressPageUrl();
    if(addressPage){window.location.replace(addressPage);return;}
    dismissAds();parse(document,directProvider?'':document.title); if(running&&pending>0){info();return;} running=true;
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
          notPager:!a.closest('.pagination,.pager,.pages,.page-numbers')&&!inPager(a),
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
  window.__fmpNavigateSourcePage=function(targetPage){
    const target=Math.max(1,parseInt(targetPage,10)||1), current=sourcePageNumber();
    const anchors=[...document.querySelectorAll('a[href]')].filter(inPager);
    const numeric=anchors.find(a=>parseInt(clean(a.textContent),10)===target);
    const next=target===current+1?anchors.find(isNextPageAnchor):null;
    const button=numeric||next;
    if(!button)return false;
    // The source may update its result list without changing the URL and may
    // render the active page as a non-anchor node (for example Layui). Keep the
    // requested app page explicit so empty pages still publish the right page
    // number and their own next link to the native pager.
    window.__fmpAppPage=target;
    button.click();
    // Some WebViews skip inline handlers on javascript:void(0) pager links.
    // Invoke the handler if the source's active page did not change.
    if(button.getAttribute('href')?.toLowerCase().startsWith('javascript:')&&
       activeNumericPageNumber(true)!==target){
      const handler=button.getAttribute('onclick');
      if(handler)try{new Function(handler).call(button);}catch(error){linkErrors.push('pager-click:'+String(error));}
    }
    setTimeout(()=>window.__fmpScan(),0);
    // Wait for the site's navigation or DOM mutation. Scanning the old page
    // on a fixed timer can mark the requested page complete with zero rows
    // before its real results arrive.
    return true;
  };
  window.__fmpScan();
  const observer=new MutationObserver(()=>window.__fmpScan());
  if(document.documentElement)observer.observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['href','data-magnet']});
  setTimeout(()=>observer.disconnect(),40000);
})();
