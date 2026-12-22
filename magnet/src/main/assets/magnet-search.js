(function () {
  const requestedProfile = __PROFILE_JSON__;
  const requestedQuery = __QUERY_JSON__;
  const requestedSession = __SESSION_JSON__;
  if (window.__fmpConfigureScan) {
    window.__fmpConfigureScan(requestedQuery, requestedProfile, requestedSession);
    return;
  }
  const visited = new Set(), emitted = new Set(), failed = new Set();
  let profile = requestedProfile;
  let searchQuery = requestedQuery;
  let searchSession = requestedSession;
  const clean = x => (x || '').replace(/\s+/g, ' ').trim();
  const normalizeHost=value=>String(value||'').toLowerCase().replace(/^www\./,'');
  const hostMatches=(pattern,host)=>pattern.startsWith('*.')?host.endsWith(pattern.slice(1))&&host!==pattern.slice(2):pattern===host;
  let verificationAttempts=0,verificationPending=false;
  function continueGenericVerification(){
    if(verificationPending||verificationAttempts>=3)return;
    const pageText=clean(document.body?.innerText||'');
    const verificationPage=/(?:verification page|please click.{0,100}(?:button|continue|visit)|human verification.{0,80}(?:continue|proceed|visit)|security check.{0,80}(?:continue|proceed|visit)|\u8bf7.{0,24}\u70b9\u51fb.{0,36}(?:\u6309\u94ae|\u7ee7\u7eed|\u8bbf\u95ee)|\u9a8c\u8bc1\u9875\u9762|\u5b89\u5168\u9a8c\u8bc1.{0,24}(?:\u7ee7\u7eed|\u8bbf\u95ee)|\u4eba\u673a\u9a8c\u8bc1.{0,36}(?:\u7ee7\u7eed|\u8bbf\u95ee)|\u8bf7\u5b8c\u6210.{0,24}\u9a8c\u8bc1.{0,36}(?:\u7ee7\u7eed|\u8bbf\u95ee))/i.test(pageText);
    if(!verificationPage){verificationAttempts=0;return;}
    const controls=[...document.querySelectorAll('button,a,[role="button"],input[type="button"],input[type="submit"],[onclick]')];
    const button=controls.find(element=>{
      const style=getComputedStyle(element);
      const label=clean(element.innerText||element.value||element.getAttribute('aria-label')||element.title||'').toLocaleLowerCase().replace(/[\s\u00a0/.:_-]+/g,'');
      const explicitContinue=/^(?:click(?:here|tocontinue|tovisit)?|continue(?:tovisit|toaccess|towebsite|browsing)?|confirm(?:andcontinue|access|visit)?|verify(?:andcontinue)?|proceed|visit(?:site|website)?|access(?:site|website)?|entersite|click\u70b9\u51fb\u8bbf\u95ee|\u70b9\u51fb(?:\u7ee7\u7eed|\u8bbf\u95ee|\u8fd9\u91cc|\u6b64\u5904|\u4e0b\u9762|\u6309\u94ae|\u786e\u8ba4)?|\u70b9\u6b64(?:\u8fdb\u5165|\u8bbf\u95ee)|\u7ee7\u7eed(?:\u8bbf\u95ee|\u8fdb\u5165|\u524d\u5f80)?|\u786e\u8ba4(?:\u8fdb\u5165|\u8bbf\u95ee|\u5e76\u7ee7\u7eed)|\u786e\u5b9a(?:\u8fdb\u5165|\u8bbf\u95ee)|\u7acb\u5373\u8bbf\u95ee|\u9a8c\u8bc1(?:\u5e76\u7ee7\u7eed)?|\u8bbf\u95ee(?:\u7f51\u7ad9|\u9875\u9762)?|\u8fdb\u5165(?:\u7f51\u7ad9|\u9875\u9762)?)$/i.test(label);
      return explicitContinue&&element.offsetWidth>0&&element.offsetHeight>0&&element.getClientRects().length>0&&
        style.visibility!=='hidden'&&style.display!=='none'&&!element.disabled;
    });
    if(!button)return;
    verificationPending=true;
    verificationAttempts++;
    button.scrollIntoView({block:'center',inline:'center'});
    button.click();
    setTimeout(()=>{verificationPending=false;continueGenericVerification();info();},1600);
  }
  function dismissAds() {
    continueGenericVerification();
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
  const genericResourceName=/^(?:\u00f8magnet(?:\s+magnet)?|magnet(?:\s*(?:link|search|torrent))?|torrent search|download(?:\s*link)?|copy(?:\s*(?:link|magnet|download))?|play|online|link|open link|link operation|report abuse|file list|format pending|unknown format|\u94fe\u63a5|\u78c1\u529b(?:\u94fe\u63a5|\u5730\u5740)?|\u4e0b\u8f7d(?:\u94fe\u63a5)?|\u590d\u5236(?:\u94fe\u63a5|\u78c1\u529b\u94fe\u63a5|\u4e0b\u8f7d\u94fe\u63a5)?|\u64ad\u653e|\u5728\u7ebf(?:\u89c2\u770b|\u94fe\u63a5)?|\u6253\u5f00\u94fe\u63a5|\u94fe\u63a5\u64cd\u4f5c|\u8fdd\u89c4\u4e3e\u62a5|\u6587\u4ef6\u5217\u8868|\u683c\u5f0f\u5f85\u89e3\u6790|\u5f85\u83b7\u53d6(?:\u6587\u4ef6\u540d|\u8d44\u6e90\u540d)|\u672a\u63d0\u4f9b\u6587\u4ef6\u540d|\u78c1\u529b\u8d44\u6e90|link_blocked|\[\s*\]|\(\s*\)|\uff08\s*\uff09)$/i;
  const resourceName=x=>{
    const t=clean(x);
    if(!t||/magnet:\?|^https?:|^link_blocked$/i.test(t)||genericResourceName.test(t))return '';
    if(/\u94fe\u63a5\u64cd\u4f5c|\u6536\u5f55\u65f6\u95f4|\u6536\u5f55\u65e5\u671f|\u6587\u4ef6\u5217\u8868|\u683c\u5f0f\u5f85\u89e3\u6790|\u94fe\u63a5.{0,8}(?:\u5df2)?\u88ab\u5c4f\u853d|\u8fdd\u89c4\u4e3e\u62a5|\bDMCA\b|\b(?:indexed|collection)\s*time\b|\bfile\s*list\b|\bformat\s*pending\b/i.test(t))return '';
    return t;
  };
  const numericOnlyName=x=>/^[\d\s.,:：/_-]+$/.test(clean(x));
  const descriptiveName=x=>{
    const name=resourceName(x);
    if(!name)return '';
    const meaningful=name.replace(/\b(?:magnet|copy|download|play)\b/ig,' ').trim();
    return meaningful&&!numericOnlyName(meaningful)?name:'';
  };
  function matchesSearchText(value){
    const terms=clean(searchQuery).toLocaleLowerCase().match(/[\p{Script=Han}]+|[a-z0-9]+/giu)||[];
    const title=clean(value).toLocaleLowerCase();
    if(!terms.length||!title)return false;
    const titleTerms=title.match(/[\p{Script=Han}]+|[a-z0-9]+/giu)||[];
    const hits=terms.filter(term=>titleTerms.some(candidate=>candidate.includes(term)||(term.includes(candidate)&&candidate.length>2))).length;
    return hits>0&&hits*2>=terms.length;
  }
  const decode = x => { const e = document.createElement('textarea'); e.innerHTML = x; return e.value; };
  const resourceLinkPattern=/(?:magnet:\?[^\s"'<>`]+|ed2k:\/\/\|file\|[^|]*\|\d+\|[a-f0-9]{32}\|(?:[^|]*\|)*\/)/i;
  function resourceLinkFrom(value){const text=decode(String(value||'')).replace(/%7c/ig,'|');const match=resourceLinkPattern.exec(text);return match?match[0].replace(/[),.;\]}]+$/,''):'';}
  function magnetCount(node){
    if(!node)return 0;
    const values=new Set();
    for(const el of [node,...node.querySelectorAll('[href],[data-magnet],[data-url],[data-clipboard-text],[data-clipboard],[onclick]')]){
      for(const key of ['href','data-magnet','data-url','data-clipboard-text','data-clipboard','onclick']){
      const uri=resourceLinkFrom(el.getAttribute&&el.getAttribute(key));if(uri){const hash=/(?:[?&])xt=urn:btih:([^&]+)/i.exec(uri)||/^ed2k:\/\/\|file\|[^|]*\|\d+\|([a-f0-9]{32})\|(?:[^|]*\|)*\//i.exec(uri);values.add(hash?hash[1].toLowerCase():uri);}
      }
    }
    return values.size;
  }
  function filenameText(value){
    let text=String(value||'').replace(/magnet:\?[^\s<>]+/ig,' ').replace(/ed2k:\/\/\|file\|[^|]*\|\d+\|[a-f0-9]{32}\|(?:[^|]*\|)*\//ig,' ').replace(/https?:\/\/[^\s<>]+/ig,' ');
    text=text.replace(/(?:\u94fe\u63a5\u64cd\u4f5c|link\s*operation)\s*[:\uff1a]?/ig,' ')
      .replace(/(?:\u6587\u4ef6\u540d|\u8d44\u6e90\u540d|\u8d44\u6e90\u540d\u79f0|file\s*name|filename|resource\s*name)\s*[:\uff1a]\s*/ig,' ')
      .replace(/(?:\u6253\u5f00\u94fe\u63a5|open\s*link|\u5728\u7ebf\s*\u94fe\u63a5|online\s*link|\u8fdd\u89c4\u4e3e\u62a5|report\s*abuse|\u6587\u4ef6\u5217\u8868|file\s*list|\u683c\u5f0f\u5f85\u89e3\u6790|format\s*pending|unknown\s*format)/ig,' ')
      .replace(/(?:DMCA|\u6536\u5f55(?:\u65f6\u95f4|\u65e5\u671f)|indexed\s*time|collection\s*(?:time|date))\s*[:\uff1a]?\s*\d{4}(?:[-/.\u5e74]\d{1,2}){1,2}/ig,' ')
      .replace(/(?:\u5927\u5c0f|\u6587\u4ef6\u6570|\u70ed\u5ea6|size|file\s*count|heat)\s*[:\uff1a]?\s*(?:[-\u2014\u2013]|\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB|B|\u5b57\u8282))?/ig,' ')
      .replace(/(?:\u6dfb\u52a0\u65f6\u95f4|\u521b\u5efa\u65f6\u95f4|\u66f4\u65b0\u65f6\u95f4|\u4e0a\u4f20\u65f6\u95f4|\u53d1\u5e03\u65f6\u95f4|added\s*time|created\s*time|updated\s*time|uploaded\s*time|published\s*time)\s*(?:[:\uff1a]\s*|\s+\d)[^|\u00b7\u2022,\uff0c;\uff1b\n]+/ig,' ')
      .replace(/(?:\d+\s*(?:\u4e2a|\u9879)?\s*(?:\u6587\u4ef6|files?)|(?:\u6587\u4ef6\u6570|\u6587\u4ef6\u6570\u91cf|file\s*count)\s*[:\uff1a]?\s*\d+)/ig,' ')
      .replace(/(?:\u70ed\u5ea6|\u4eba\u6c14|\u6d4f\u89c8\u91cf|\u4e0b\u8f7d\u6b21\u6570)\s*[:\uff1a]\s*\d+(?:[.,]\d+)?/ig,' ')
      .replace(/(?:\u70ed\u5ea6|\u4eba\u6c14|\u6d4f\u89c8\u91cf|\u4e0b\u8f7d\u6b21\u6570)\s+\d+(?:[.,]\d+)?/ig,' ')
      .replace(/(?:^|\s)U\s+\d+(?:[.,]\d+)?(?=\s|$)/ig,' ')
      .replace(/\b(?:heat|popularity|views|downloads)\s*:\s*\d+(?:[.,]\d+)?/ig,' ')
      .replace(/(?:\u683c\u5f0f|format)\s*[:\uff1a]?\s*[-\u2014\u2013]/ig,' ')
      .replace(/\bDMCA\b|\u8fdd\u89c4\u4e3e\u62a5|\u683c\u5f0f\s*[-\u2014\u2013]|\u6587\u4ef6\u6570\s*[-\u2014\u2013]|\u70ed\u5ea6\s*[-\u2014\u2013]/ig,' ')
      .replace(/(?:\u78c1\u529b(?:\u94fe\u63a5|\u5730\u5740)?|magnet\s*link|\u590d\u5236|copy|\u4e0b\u8f7d|download|\u64ad\u653e|play|\u5728\u7ebf\u89c2\u770b|online\s*view)/ig,' ')
      .replace(/\b\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB|B)\b/ig,' ')
      .replace(/\b20\d{2}[-/.]\d{1,2}[-/.]\d{1,2}\b/g,' ')
      .replace(/[\[(（]\s*[\])）]/g,' ')
      .replace(/[|\u00b7\u2022]+/g,' ').replace(/\s+/g,' ').replace(/^[\s:：]+|[\s:：]+$/g,'');
    return resourceName(text);
  }
  function resourceRow(element){
    if(!element)return null;
    let node=element,best=null,bestScore=-Infinity;
    for(let depth=0;node&&node!==node.ownerDocument.body&&depth<10;depth++,node=node.parentElement){
      const text=clean(node.innerText||node.textContent||'');
      if(text.length>1800)break;
      const count=magnetCount(node);
      if(count>1)break;
      const candidate=filenameText(text);
      if(candidate){
        const hasSize=/(?:大小|文件大小|size|file\s*size)\s*[:：]?\s*\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB|字节|B|T|G|M|K)(?![a-z0-9])|[\[(（]\s*\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB)\s*[\])）]|\b\d+(?:[.,]\d+)?\s*(?:TiB|GiB|MiB|KiB|TB|GB|MB|KB)\b/i.test(text);
        const hasHeat=/(?:下载热度|热度(?:值|指数)?|人气(?:值|指数)?|浏览量|访问量|访问次数|点击量|点击次数|播放量|做种(?:数)?|下载次数|heat|hot|popularity|views|downloads|seeds|hits|score)\s*[:：]?\s*\d/i.test(text);
        const hasDate=/(?:19|20)\d{2}[-/.年]\d{1,2}[-/.月]\d{1,2}/.test(text);
        const hasFormat=/\.(?:mp4|m4v|mkv|webm|avi|mov|ts|m2ts|mpeg|mpg|vob|flv|wmv|rmvb?|ogv|3gp|h264|h265|hevc|zip|rar|7z|iso|pdf|srt|ass|ssa|vtt|mp3|flac|wav|aac|m4a)\b/i.test(text);
        const score=(hasSize?100:0)+(hasHeat?36:0)+(hasDate?28:0)+(hasFormat?16:0)-depth*2-Math.max(0,text.length-300)/300+Math.min(candidate.length,240)/240;
        if(score>bestScore){best=node;bestScore=score;}
      }
    }
    if(best)return best;
    const structural=element.closest('tr,li,dd,.magnet-item,.torrent-item,.download-item,.resource-item,.file-item,[class*="magnet"],[class*="torrent"],[class*="resource"],[class*="download"],[class*="file"]');
    return structural&&magnetCount(structural)<=1?structural:(element.parentElement||element);
  }
  function resourceFilename(node,uri){
    if(!node)return '';
    // Read names from file-specific fields first. Avoid treating the whole result
    // card as a filename: it mixes labels, actions, dates, size and page text.
    const explicit=[...node.querySelectorAll('[data-filename],[data-file-name],[data-name],[data-title]')]
      .map(el=>el.getAttribute('data-filename')||el.getAttribute('data-file-name')||el.getAttribute('data-name')||el.getAttribute('data-title'))
      .map(filenameText).map(descriptiveName).find(Boolean);
    if(explicit)return explicit;
    const semantic=[...node.querySelectorAll('[itemprop="name"],[download]')]
      .map(el=>el.getAttribute('download')||el.textContent)
      .map(filenameText).map(descriptiveName).find(Boolean);
    if(semantic)return semantic;
    const sampleFile=[...node.querySelectorAll('.sample,[class*="sample"]')]
      .map(el=>filenameText(el.textContent)).map(descriptiveName)
      .find(value=>value&&/\.(?:mp4|m4v|mkv|webm|avi|mov|ts|m2ts|mpeg|mpg|flv|wmv|rmvb?|ogv|3gp|h264|h265|hevc|zip|rar|7z|iso|pdf|srt|ass|ssa|vtt|mp3|flac|wav|aac|m4a)\b/i.test(value));
    if(sampleFile)return sampleFile;
    const heading=[...node.querySelectorAll('h1,h2,h3,h4,h5,.sample,.file-title,.filename,.file-name,.magnet-title,.torrent-title,.resource-title,.resource-name,.result-title,.title,.name,[class*="sample"],[class*="file-title"],[class*="file-name"],[class*="filename"],[class*="resource-title"]')]
      .map(el=>descriptiveName(el.textContent)).find(Boolean);
    if(heading)return heading;
    const titled=[...node.querySelectorAll('[title]')]
      .filter(el=>!el.matches('button,[role="button"],.copy,[class*="copy"],[class*="action"]'))
      .map(el=>el.getAttribute('title')).map(filenameText).map(descriptiveName).find(Boolean);
    if(titled)return titled;
    const uriName=(()=>{const match=/(?:[?&])dn=([^&]+)/i.exec(uri||'');if(!match)return '';try{return descriptiveName(decodeURIComponent(match[1].replace(/\+/g,' ')));}catch(_){return '';}})();
    const filename=/\.(?:mp4|m4v|mkv|webm|avi|mov|ts|m2ts|mpeg|mpg|flv|wmv|rmvb?|ogv|3gp)(?:$|\s)/i;
    const leafName=[...node.querySelectorAll('a,span,strong,em,p,b,td,li,dd,small')]
      .filter(el=>el.children.length===0&&!el.closest('button,[role="button"],.copy,[class*="copy"],[class*="action"]'))
      .map(el=>filenameText(el.textContent)).find(value=>value&&filename.test(value));
    return leafName||uriName;
  }
  const MAX_DETAIL_LINKS=240, DETAIL_REQUEST_TIMEOUT_MS=12000;
  let running = false, pending = 0, completedLinks = 0, generation = 0; const linkErrors=[]; const metadata = new Map(), activeControllers = new Set();
  async function fetchDetailPage(url, signal) {
    let response = await fetch(url, {credentials:'include', signal:signal});
    for (let attempt = 0; attempt < 4 && response.ok; attempt++) {
      const html = await response.text();
      const challenge = new DOMParser().parseFromString(html, 'text/html');
      const bodyText = clean(challenge.body && challenge.body.innerText);
      if (!/(?:verification page|please click.{0,100}(?:button|continue|visit)|human verification|security check|continue to (?:visit|access|proceed)|请.{0,30}(?:点击|继续|访问|前往)|验证页面|安全验证|人机验证)/i.test(bodyText)) return html;
      const control = [...challenge.querySelectorAll('button,a,[role="button"],input[type="submit"]')]
        .find(element => /^(?:click(?:here|tocontinue|tovisit)?|continue(?:tovisit|toaccess|towebsite|browsing)?|confirm(?:andcontinue|access|visit)?|visit(?:site|website)?|proceed|verify(?:andcontinue)?|entersite|点击(?:继续|访问|前往|进入|确认)?|点此(?:进入|访问)|继续(?:访问|进入|前往)?|确认(?:进入|访问|并继续)|确定(?:进入|访问)|立即访问|访问(?:网站)?|前往(?:网站|页面)?|进入(?:网站|页面)?)$/i
          .test(clean(element.innerText || element.value || element.getAttribute('aria-label') || element.title).toLowerCase().replace(/[\s\u00a0/.:_-]+/g, '')));
      if (!control) return html;
      const targetLink=control.matches('a[href]')?new URL(control.getAttribute('href'),url):null;
      if(targetLink&&/^https?:$/.test(targetLink.protocol)){
        response=await fetch(targetLink.href,{credentials:'include',signal:signal});
        continue;
      }
      const form=control.closest('form')||challenge.querySelector('form');
      if(form){
        const action=new URL(form.getAttribute('action')||url,url);
        if(action.origin!==new URL(url).origin)return html;
        const method=(form.getAttribute('method')||'GET').toUpperCase();
        const fields=new URLSearchParams();
        for(const input of form.querySelectorAll('input[name],select[name],textarea[name]')){
          if((input.type==='checkbox'||input.type==='radio')&&!input.checked)continue;
          fields.append(input.name,input.value||'');
        }
        if(control.name)fields.append(control.name,control.value||control.innerText||'');
        if(method==='GET')action.search=fields.toString();
        response=await fetch(action.href,{method:method==='POST'?'POST':'GET',headers:method==='POST'?{'Content-Type':'application/x-www-form-urlencoded'}:undefined,body:method==='POST'?fields.toString():undefined,credentials:'include',signal:signal});
        continue;
      }
      const scriptText = [...challenge.scripts].map(script => script.textContent || '').join('\n');
      const redirect=/(?:window\.)?location(?:\.href)?\s*=\s*['"]([^'"]+)['"]|location\.replace\(\s*['"]([^'"]+)['"]\s*\)/i.exec(scriptText);
      const redirectTarget=redirect&&(redirect[1]||redirect[2]);
      if(redirectTarget){
        const target=new URL(redirectTarget,url);
        if(!/^https?:$/.test(target.protocol))return html;
        response=await fetch(target.href,{credentials:'include',signal:signal});
        continue;
      }
      const request = /fetch\s*\(\s*(['"])([^'"]*)\1\s*,\s*\{([\s\S]*?)\}\s*\)/i.exec(scriptText);
      if (!request || !/method\s*:\s*['"]POST['"]/i.test(request[3])) return html;
      const body = /body\s*:\s*(['"])(.*?)\1/i.exec(request[3])?.[2];
      if (!body) return html;
      const action = new URL(request[2] || url, url);
      if (action.origin !== new URL(url).origin) return html;
      const headers = {'Content-Type':'application/x-www-form-urlencoded'};
      const contentType = /['"]Content-Type['"]\s*:\s*['"]([^'"]+)['"]/i.exec(request[3])?.[1];
      if (contentType) headers['Content-Type'] = contentType;
      const accepted = await fetch(action.href, {method:'POST', headers:headers, body:body, credentials:'include', signal:signal});
      if (!accepted.ok) return html;
      const payload = await accepted.json().catch(() => null);
      if (!payload || Number(payload.code) !== 1) return html;
      response = await fetch(url, {credentials:'include', signal:signal});
    }
    return response.ok ? response.text() : '';
  }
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
    const current=currentPageNumber(), next=nextUrl();
    const localizedTotal=/(?:共\s*)(\d+)\s*页/.exec(totalText)||/(\d+)\s*页(?:共|\/|$)/.exec(totalText);
    const explicitValue=totalMatch?Number(totalMatch[1]||totalMatch[2]||0):localizedTotal?Number(localizedTotal[1]||localizedTotal[2]||0):0;
    const explicitTotal=Number.isFinite(explicitValue)?explicitValue:0;
    const visibleLastPage=Math.max(0,...pages.map(p=>p.page));
    const totalPages=Math.max(explicitTotal,lastParam||0,visibleLastPage,current+(next?1:0),1);
    const routeHosts=(profile.routeHosts||[]).map(normalizeHost), currentHost=normalizeHost(location.hostname);
    const waitingForPublishedRoute=profile.resolvePublishedRoute&&routeHosts.some(pattern=>hostMatches(pattern,currentHost))&&emitted.size===0;
    const frameSelectors=profile.frameSelectors||[];
    const waitingForConfiguredFrame=frameSelectors.length>0&&[...document.querySelectorAll(frameSelectors.join(','))].some(frame=>
      /^https?:/.test(frame.src)&&!/banner|advert|tracking|analytics|popunder/i.test([frame.id,frame.className,frame.title,frame.src].join(' '))
    );
    window.FreeMagnetResults.onPageInfoFrom(location.href, JSON.stringify({url:location.href,page:current,next:next,pending:pending,completedLinks:completedLinks,failures:failed.size,errors:[...failed],linkErrors:linkErrors,running:running,pages:pages,pagerLinks:pagerAnchors.map(a=>({href:a.href,text:clean(a.textContent),rel:a.rel,classes:typeof a.className==='string'?a.className:'',parent:a.parentElement&&a.parentElement.className})),totalPages:totalPages,emitted:emitted.size,visited:visited.size,complete:document.readyState==='complete'&&!running&&pending===0&&!verificationPending&&!waitingForConfiguredFrame&&!waitingForPublishedRoute}));
  }
  function publishedRouteUrl(){
    if(!profile.resolvePublishedRoute)return '';
    const host=normalizeHost(location.hostname), routeHosts=(profile.routeHosts||[]).map(normalizeHost);
    if(!routeHosts.some(pattern=>hostMatches(pattern,host)))return '';
    const intermediate=(profile.intermediateHosts||[]).map(normalizeHost);
    const isIntermediate=targetHost=>intermediate.some(pattern=>hostMatches(pattern,targetHost));
    const links=[...document.querySelectorAll('a[href]')];
    const selected=links.find(link=>{
      try{
        const target=new URL(link.href,location.href), nextHost=normalizeHost(target.hostname);
        const label=clean(link.textContent||link.title);
        const labelHost=/^https:\/\//i.test(label)?normalizeHost(new URL(label).hostname):'';
        const addressLabel=labelHost===nextHost||isIntermediate(nextHost);
        return target.protocol==='https:'&&nextHost!==host&&addressLabel&&(isIntermediate(nextHost)||!routeHosts.some(pattern=>hostMatches(pattern,nextHost)));
      }catch(_){return false;}
    });
    if(selected)return selected.href;
    const variable=String(profile.encodedAddressVariable||'').replace(/[.*+?^${}()|[\]\\]/g,'\\$&');
    const encoded=variable&&[...document.scripts].map(script=>new RegExp('\\bvar\\s+'+variable+'\\s*=\\s*[\'\"]([A-Za-z0-9+/=]+)[\'\"]').exec(script.textContent||'')?.[1]).find(Boolean);
    if(encoded){try{const target=new URL('https://'+atob(encoded));if(target.protocol==='https:'&&normalizeHost(target.hostname)!==host)return target.href;}catch(_){}}
    return '';
  }
  function configuredDetailLinks(doc){
    const selectors=profile.detailLinkSelectors||[];
    if(!selectors.length)return [];
    const links=[...new Set(selectors.flatMap(selector=>[...doc.querySelectorAll(selector)]))];
    return [...new Map(links.map(link=>[new URL(link.href,doc.baseURI).href,link])).values()];
  }  function resourceTime(node, count) {
    if(!node)return '';
    const doc=node.ownerDocument;
    const time=(node.matches&&node.matches('time[datetime],time,[data-date],[data-time]')?node:null)||node.querySelector('time[datetime],time,[data-date],[data-time]');
    let value=time&&(time.getAttribute('datetime')||time.getAttribute('data-date')||time.getAttribute('data-time')||time.textContent);
    if(!value&&doc!==document) {
      const meta=doc.querySelector('meta[property="article:published_time"],meta[itemprop="datePublished"],meta[name="date"]');
      value=meta&&meta.content;
    }
    if(!value) {
      const match=/(?:发布时间|发布日期|发布于|上传时间|添加时间|创建时间|收录时间|日期|时间|date|time|created|uploaded|published|added|indexed)\s*[:：]?\s*((?:19|20)\d{2}[-/.年]\d{1,2}[-/.月]\d{1,2}日?(?:[ T]\d{1,2}:\d{2}(?::\d{2})?)?|刚刚|今天|昨天|前天|\d+\s*(?:分钟|小时|天|周|个月|年)前)/i.exec(clean(node.textContent));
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
    const attributeSelector='[data-size],[data-filesize],[data-file-size],[data-date],[data-time],[data-heat],[data-seeds],[aria-label],[title],[data-filename],[data-file-name],[data-name],[class*="heat"],[class*="hot"],[class*="seed"],[class*="view"],[class*="count"],[class*="hit"],[class*="popularity"],[class*="browse"],[id*="heat"],[id*="hot"],[id*="seed"],[id*="view"],[id*="count"],[id*="hit"],[id*="popularity"],[id*="browse"]';
    const attributeNodes=node?[(node.matches&&node.matches(attributeSelector)?node:null),...node.querySelectorAll(attributeSelector)].filter(Boolean):[];
    const attributes=attributeNodes.map(x=>['data-size','data-filesize','data-file-size','data-date','data-time','data-heat','data-seeds','aria-label','title','data-filename','data-file-name','data-name','class','id'].map(key=>x.getAttribute(key)).filter(Boolean).join(' ')).join(' ');
    const text=clean(chunks.join(' ')+' '+attributes).replace(/magnet:\?[^\s<>]+/ig,'').replace(/ed2k:\/\/\|file\|[^|]*\|\d+\|[a-f0-9]{32}\|(?:[^|]*\|)*\//ig,'').replace(/https?:\/\/[^\s<>]+/ig,'');
    const occurrences=node?(node.innerHTML.match(/magnet:\?/ig)||[]).length:0;
    const m=/(?:[?&])xl=(\d+)/i.exec(uri), labeled=/(?:\u5927\u5c0f|size|file\s*size|\u6587\u4ef6\u5927\u5c0f|length|content\s*size)\s*[:：]?\s*(\d+(?:[.,]\d+)?)\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B|T|G|M|K|\u5b57\u8282)(?![a-z0-9])/i.exec(text), generic=/(?<![a-z0-9])(\d+(?:[.,]\d+)?)\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B|\u5b57\u8282)(?![a-z0-9])/i.exec(text), sizeMatch=labeled||(magnetCount(node)<=1?generic:null);
    let bytes=m?+m[1]:0, sizeText='';
    if(sizeMatch){const unit=sizeMatch[2].toUpperCase();const power=unit.startsWith('T')?4:unit.startsWith('G')?3:unit.startsWith('M')?2:unit.startsWith('K')?1:0;
      sizeText=sizeMatch[1].replace(',','.')+sizeMatch[2];if(!bytes)bytes=Math.round(parseFloat(sizeMatch[1].replace(',','.'))*Math.pow(unit.includes('I')?1024:1000,power));}
    const category=/纪录片/.test(text)?'纪录片':/动漫|动画/.test(text)?'动漫':/剧集|电视剧|连续剧/.test(text)?'剧集':/电影/.test(text)?'电影':'视频';
    const score=/(?:下载热度|热度(?:值|指数)?|人气(?:值|指数)?|浏览量|访问量|访问次数|点击量|点击次数|播放量|做种(?:数)?|下载次数|hit\s*count|hits|views|downloads|popularity|heat|hot|seeds|score|data-heat|data-seeds)\s*[:：]?\s*(\d+(?:[.,]\d+)?)/i.exec(text)||/(?:^|\s)U\s+(\d+(?:\.\d+)?)(?=\s|$)/.exec(text);
    const semanticScore=attributeNodes.map(el=>{
      const marker=[el.getAttribute('class'),el.id,el.getAttribute('aria-label'),el.getAttribute('title')].filter(Boolean).join(' ');
      if(!/(?:heat|hot|seed|view|count|hit|popularity|browse)/i.test(marker))return '';
      const value=clean(el.innerText||el.textContent);
      const match=/^\D*(\d+(?:[.,]\d+)?)(?:\s*(?:万|亿|k|m))?\D*$/i.exec(value);
      return match&&value.length<80?match[1]:'';
    }).find(Boolean)||'';
    const formatSource=clean((node&&node.textContent||'')+' '+uri+' '+(node&&node.querySelector('h1,h2,h3,h4,.title,.name')?.textContent||''));
    const supportedFormat='(?:mp4|m4v|mkv|webm|avi|mov|ts|m2ts|mpeg|mpg|vob|flv|wmv|rmvb?|ogv|3gp|h264|h265|hevc|zip|rar|7z|tar|gz|bz2|xz|iso|pdf|srt|ass|ssa|vtt|mp3|flac|wav|aac|m4a|docx?|xlsx?|pptx?)';
    const formatMatch=new RegExp('\\.('+supportedFormat+')\\b','i').exec(formatSource)||new RegExp('(?:文件格式|格式|file\\s*format|format)\\s*[:：]?\\s*\\.?('+supportedFormat+')\\b','i').exec(text);
    const countMatch=/(?:文件数|文件数量|包含文件|共)\s*[:：]?\s*(\d+)\s*(?:个文件|个|files?)?/i.exec(text);
    const fileCount=countMatch?parseInt(countMatch[1],10):0;
    return {bytes:bytes,sizeText:sizeText,type:category,heat:score?score[1].replace(',','.'):semanticScore.replace(',','.'),publishedAt:resourceTime(node,occurrences),format:formatMatch?'.'+formatMatch[1].toUpperCase():'',fileCount:fileCount};
  }
  function emit(uri, title, node, inheritedDetails) {
    uri=decode(uri).trim().replace(/%7c/ig,'|'); if (!/^magnet:\?/i.test(uri) && !/^ed2k:\/\/\|file\|/i.test(uri)) return;
    let dn=''; const m=/(?:[?&])dn=([^&]+)/i.exec(uri);
    if(m)try{dn=decodeURIComponent(m[1].replace(/\+/g,' '));}catch(_){}
    const ed2k=/^ed2k:\/\/\|file\|([^|]*)\|(\d+)\|([a-f0-9]{32})\|(?:[^|]*\|)*\//i.exec(uri);
    if(ed2k&&!dn)try{dn=decodeURIComponent(ed2k[1].replace(/\+/g,'%2B'));}catch(_){}
    const pageDetails=details(node,uri), data={...(inheritedDetails||{}),...pageDetails}, old=metadata.get(uri);
    if(pageDetails.bytes<=0&&inheritedDetails?.bytes>0)data.bytes=inheritedDetails.bytes;
    if(!pageDetails.sizeText&&inheritedDetails?.sizeText)data.sizeText=inheritedDetails.sizeText;
    if(!pageDetails.heat&&inheritedDetails?.heat)data.heat=inheritedDetails.heat;
    if(!pageDetails.publishedAt&&inheritedDetails?.publishedAt)data.publishedAt=inheritedDetails.publishedAt;
    if(!pageDetails.format&&inheritedDetails?.format)data.format=inheritedDetails.format;
    if(!pageDetails.fileCount&&inheritedDetails?.fileCount)data.fileCount=inheritedDetails.fileCount;
    if(pageDetails.type==='视频'&&inheritedDetails?.type&&inheritedDetails.type!=='视频')data.type=inheritedDetails.type;
    const siteTitle=resourceFilename(node,uri);
    const magnetFilename=/\.[a-z0-9]{2,8}(?:$|\s)/i.test(dn)?descriptiveName(dn):'';
    const inheritedFilename=descriptiveName(inheritedDetails?.filename);
    const inheritedFileName=inheritedFilename&&/\.[a-z0-9]{2,8}(?:$|\s)/i.test(inheritedFilename)?inheritedFilename:'';
    const validTitle=magnetFilename||inheritedFileName||descriptiveName(siteTitle)||descriptiveName(dn)||descriptiveName(title);
    const hash=(/(?:[?&])xt=urn:btih:([^&]+)/i.exec(uri)||ed2k||[])[1]||'';
    const unknownTitle='\u672a\u63d0\u4f9b\u6587\u4ef6\u540d'+(hash?' - '+hash.slice(0,8):'');
    const resourceTitle=validTitle||descriptiveName(dn)||unknownTitle;
    const titleFormat=/\.((?:mp4|m4v|mkv|webm|avi|mov|ts|m2ts|mpeg|mpg|vob|flv|wmv|rmvb?|ogv|3gp|h264|h265|hevc|zip|rar|7z|tar|gz|bz2|xz|iso|pdf|srt|ass|ssa|vtt|mp3|flac|wav|aac|m4a|docx?|xlsx?|pptx?))\b/i.exec(resourceTitle);
    if(titleFormat)data.format='.'+titleFormat[1].toUpperCase();
    const value={title:resourceTitle,source:uri,sourceMatched:matchesSearchText(resourceTitle),page:currentPageNumber(),...data};
    if(old){
      if(!data.bytes&&old.bytes)value.bytes=old.bytes;
      if(!data.sizeText&&old.sizeText)value.sizeText=old.sizeText;
      if(value.title===unknownTitle&&resourceName(old.title))value.title=old.title;
      if(!value.heat)value.heat=old.heat;
      if(!value.publishedAt)value.publishedAt=old.publishedAt;
      if(!value.format)value.format=old.format;
      if(!value.fileCount&&old.fileCount)value.fileCount=old.fileCount;
      if(value.type==='视频'&&old.type&&old.type!=='视频')value.type=old.type;
    }
    if(old && JSON.stringify(old)===JSON.stringify(value))return;
    emitted.add(uri);metadata.set(uri,value);window.FreeMagnetResults.onResultsFrom(location.href,JSON.stringify([value]));
  }
  function parse(doc, fallback, inheritedDetails) {
    [...doc.querySelectorAll('a[href],[data-magnet],[data-url],[data-clipboard-text],[data-clipboard],[onclick],input[value],textarea')].forEach(a=>{
      const values=['data-magnet','data-url','data-clipboard-text','data-clipboard','href','onclick','value'].map(key=>a.getAttribute&&a.getAttribute(key)).filter(Boolean);
      if(a.value)values.push(a.value);
      const uri=values.map(resourceLinkFrom).find(Boolean)||'';
      if(!uri)return;
      const row=resourceRow(a);
      const heading=row && row.querySelector('h1,h2,h3,h4,.filename,.file-name,.magnet-title,.torrent-title,.resource-title,.title,.name,.item-title,.result-title,.search-title');
      const detailHeading=doc!==document?doc.querySelector('main h1,article h1,#content h1,#wall h1,h1,h2,.entry-title,.detail-title,.magnet-title,.file-title,.filename,.file-name,.torrent-title,.resource-title'):null;
      const name=[heading && heading.textContent,a.getAttribute&&a.getAttribute('data-filename'),a.title,a.innerText||a.textContent,detailHeading&&detailHeading.textContent,(fallback&&fallback!==doc.title?'':fallback)].map(filenameText).find(Boolean)||'';
      emit(uri,name,row || (doc!==document?doc.body:null),inheritedDetails);
    });
    const pattern=/(?:magnet:\?[^"'<>\s]+|ed2k:\/\/\|file\|[^|]*\|\d+\|[a-f0-9]{32}\|(?:[^|]*\|)*\/)/ig; let m;
    const html=doc.documentElement?doc.documentElement.outerHTML:'';
    while((m=pattern.exec(html))) {const uri=decode(m[0]);if(!emitted.has(uri)){const element=[...doc.querySelectorAll('a,button,[data-magnet],[data-url],[onclick],[data-clipboard-text],[data-clipboard]')].find(el=>['href','onclick','data-magnet','data-url','data-clipboard-text','data-clipboard'].some(key=>(el.getAttribute(key)||'').includes(m[0])));emit(uri,fallback,element?resourceRow(element):(doc!==document?doc.body:null),inheritedDetails);}}
  }
  window.__fmpScan=function(){
    if(window.__fmpStopped)return;
    const addressPage=publishedRouteUrl();
    if(addressPage){window.location.replace(addressPage);return;}
    dismissAds();parse(document,profile.scanListingOnly?'':document.title);
    if(running){info();return;}
    running=true;
    if(profile.scanListingOnly){running=false;info();return;}
    const configured=configuredDetailLinks(document);
    const anchors=configured.length?configured:[...document.querySelectorAll('a[href]')];
    anchors.forEach(anchor=>{
      try{
        const address=new URL(anchor.href,location.href);
        if(address.protocol==='http:'&&address.hostname===location.hostname&&(!address.port||address.port==='80')){
          address.protocol='https:';address.port='';anchor.href=address.href;
        }
      }catch(_){}
    });
    const linkElements=profile.detailLinkSelectors?.length?anchors:[...document.querySelectorAll('a[href],[data-href],[data-url],[onclick],[role="link"]')];
    function detailAddress(element){
      let raw=element.getAttribute('href')||element.getAttribute('data-href')||element.getAttribute('data-url')||'';
      if(/^javascript:/i.test(raw))raw='';
      if(!raw){
        const source=element.getAttribute('onclick')||'';
        const route=/(?:window\.)?open\s*\(\s*['"]([^'"]+)['"]|(?:window\.)?location(?:\.href)?\s*=\s*['"]([^'"]+)['"]|location\.assign\s*\(\s*['"]([^'"]+)['"]|location\.replace\s*\(\s*['"]([^'"]+)['"]/i.exec(source);
        raw=route&&(route[1]||route[2]||route[3]||route[4])||'';
      }
      if(/^javascript:/i.test(raw)){
        const route=/(?:window\.)?open\s*\(\s*['"]([^'"]+)['"]|(?:window\.)?location(?:\.href)?\s*=\s*['"]([^'"]+)['"]|location\.assign\s*\(\s*['"]([^'"]+)['"]|location\.replace\s*\(\s*['"]([^'"]+)['"]/i.exec(raw);
        raw=route&&(route[1]||route[2]||route[3]||route[4])||'';
      }
      try{const target=new URL(raw,location.href);return /^https?:$/.test(target.protocol)?target.href:'';}catch(_){return '';}
    }
    const links=linkElements.map(anchor=>{
      const href=detailAddress(anchor);
      if(!href)return null;
      const row=resourceRow(anchor)||anchor.closest('article,li,tr,[class*="result"],[class*="item"],[class*="torrent"],[class*="resource"],[class*="file"],.card');
      return {anchor:anchor,href:href,row:row};
    }).filter(Boolean).filter(candidate=>{
      try{
        const a=candidate.anchor,row=candidate.row,href=candidate.href;
        const marker=clean([a.id,a.className,row&&row.id,row&&row.className,href].join(' '));
        const action=clean(a.textContent||a.title||a.getAttribute('aria-label'));
        const sameOrigin=new URL(href).origin===location.origin;
        const resultContext=Boolean(row)||action.length>2;
        const adMarker=/(?:banner|advert|tracking|analytics|popunder|sponsor)/i.test(marker);
        return resultContext&&(sameOrigin||action.length>2)&&href!==location.href&&!visited.has(href)&&
          !(adMarker&&!row)&&
          !a.closest('.pagination,.pager,.pages,.page-numbers')&&!inPager(a)&&a.rel!=='next'&&a.rel!=='prev'&&
          !/^(?:首页|上一页|下一页|上页|下页|返回|登录|注册|next|previous|\d+)$/i.test(action);
      }catch(_){return false;}
    });
    const queryTerms=clean(searchQuery).toLocaleLowerCase().split(/\s+/).filter(Boolean);
    const urls=[...new Map(links.map(a=>[a.href,a])).values()]
      .map((candidate,index)=>{
        const anchor=candidate.anchor,row=candidate.row;
        const text=clean([anchor.textContent,anchor.title,row&&row.textContent].join(' ')).toLocaleLowerCase();
        const matches=queryTerms.reduce((count,term)=>count+(text.includes(term)?1:0),0);
        const resultShape=row?40:0, heading=anchor.closest('h1,h2,h3,h4,h5')?20:0;
        const fileSignal=/\.(?:mp4|mkv|avi|webm|mov|ts|m2ts|mp3|flac|zip|rar|7z|iso|pdf)(?:\b|$)/i.test(text);
        return {anchor:anchor,href:candidate.href,row:row,score:matches*100+resultShape+heading+(fileSignal?50:0),index:index};
      })
      .sort((first,second)=>second.score-first.score||first.index-second.index)
      .slice(0,MAX_DETAIL_LINKS)
      ;
    pending=urls.length;
    linkErrors.push('detail-candidates='+urls.length);
    urls.slice(0,12).forEach(link=>linkErrors.push('detail-candidate='+link.href+'|'+clean(link.anchor.textContent||link.anchor.title).slice(0,100)));
    if(!pending){running=false;info();return;}
    info();
    async function worker(){
      const workerGeneration=generation;
      while(urls.length&&workerGeneration===generation){
        const link=urls.shift();visited.add(link.href);const controller=new AbortController();activeControllers.add(controller);const timer=setTimeout(()=>controller.abort(),DETAIL_REQUEST_TIMEOUT_MS);
        try{
          const detailHtml=await fetchDetailPage(link.href,controller.signal);
          if(!detailHtml)throw Error('empty detail response');
          const fallback=[link.anchor.title,link.anchor.innerText||link.anchor.textContent,link.row?.querySelector('h1,h2,h3,h4,.title,.entry-title,.sample')?.innerText].map(descriptiveName).find(Boolean)||'';
          if(!window.__fmpStopped&&workerGeneration===generation){
            const inherited=details(link.row,'');
            const sampleElements=link.row?[...link.row.querySelectorAll('.sample,[class*="sample"]')]:[];
            inherited.filename=sampleElements
              .map(el=>filenameText(el.textContent)).map(descriptiveName)
              .find(value=>value&&/\.(?:mp4|m4v|mkv|webm|avi|mov|ts|m2ts|mpeg|mpg|flv|wmv|rmvb?|ogv|3gp|h264|h265|hevc|zip|rar|7z|iso|pdf|srt|ass|ssa|vtt|mp3|flac|wav|aac|m4a)\b/i.test(value))||'';
            parse(new DOMParser().parseFromString(detailHtml,'text/html'),fallback,inherited);
          }
          failed.delete(link.href);
        }catch(_){if(workerGeneration===generation)failed.add(link.href);}
        finally{clearTimeout(timer);activeControllers.delete(controller);if(workerGeneration===generation){completedLinks++;pending--;info();}}
      }
    }
    const scanGeneration=generation;
    Promise.all(Array.from({length:6},worker)).then(()=>{if(scanGeneration===generation){running=false;info();}},error=>{if(scanGeneration===generation){linkErrors.push('worker:'+String(error));running=false;info();}});
  };  window.__fmpNavigateSourcePage=function(targetPage){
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
  window.__fmpConfigureScan=function(nextQuery,nextProfile,nextSession){
    const changed=nextSession!==searchSession||nextQuery!==searchQuery||JSON.stringify(nextProfile)!==JSON.stringify(profile);
    if(changed){
      activeControllers.forEach(controller=>controller.abort());activeControllers.clear();
      generation++;searchQuery=nextQuery;profile=nextProfile;searchSession=nextSession;window.__fmpStopped=false;
      visited.clear();emitted.clear();failed.clear();metadata.clear();linkErrors.length=0;
      completedLinks=0;pending=0;running=false;
    }
    window.__fmpScan();
  };
  window.__fmpScan();
  const observer=new MutationObserver(()=>window.__fmpScan());
  window.__fmpObserver=observer;
  if(document.documentElement)observer.observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['href','data-magnet']});
  setTimeout(()=>observer.disconnect(),40000);
})();
