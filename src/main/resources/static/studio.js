/* A single conversation drives creation. The browser never classifies an author's writing intent. */
(() => {
  'use strict';
  const $=id=>document.getElementById(id);
  const backend=/^https?:$/.test(location.protocol);
  const params=new URLSearchParams(location.search);
  // Retired host bookmarks return to the regular dialogue, keeping the selected work and conversation.
  if(params.get('host')==='codex'){
    params.delete('host');
    const url=new URL(location.href);url.search=params.toString();history.replaceState(null,'',url);
  }
  let works=[],work=null,conversations=[],conversation=null,view=null,displayed=null,busy=false,loading=true,pending=null;
  let chapterShown=null,activeTab='outline';
  const notice=text=>{ $('notice').textContent=text || ''; };
  const base=()=>`/works/${encodeURIComponent(work.id)}/conversations/${encodeURIComponent(conversation.id)}`;
  const storageKey=()=>`shinian.dialogue.pending:${work.id}:${conversation.id}`;
  function remember(value) {
    sessionStorage.setItem(storageKey(),JSON.stringify(value));pending=value;
  }
  function forget() {sessionStorage.removeItem(storageKey());pending=null;}
  async function api(url,method='GET',body) {
    const response=await fetch(url,{method,cache:'no-store',headers:body===undefined?{}:{'Content-Type':'application/json'},
      body:body===undefined?undefined:JSON.stringify(body)});
    let data;
    try{data=await response.json();}catch{throw new Error('服务器响应未能完整读取，请先核对发送结果。');}
    if(!response.ok){const error=new Error(data?.message || data?.error?.message || `请求未完成（${response.status}）`);error.status=response.status;throw error;}
    return data;
  }
  function controls() {
    document.body.dataset.busy=String(busy);
    const blocked=!backend || busy || loading || !!pending || view?.canContinue || view?.outcome==='RUNNING';
    $('message').disabled=!!blocked;$('send-message').disabled=!!blocked || !$('message').value.trim();
    ['new-story','new-conversation','refresh-works','refresh-context'].forEach(id=>$(id).disabled=!backend || busy || loading);
    $('new-conversation').disabled=!work || busy || loading || !!pending;
    document.querySelectorAll('.work-item,.conversation-item').forEach(b=>b.disabled=busy || loading);
    $('outline-version').disabled=!view?.outlines?.length || busy || !!pending;
    $('chapter-id').disabled=!view?.chapterLibrary?.chapters?.length || busy || !!pending;
    $('chapter-version').disabled=!chapterShown || busy || !!pending;
    const canExport=view?.chapterLibrary?.chapters.some(doc=>doc.acceptedVersion!=null);
    $('export-md').disabled=$('export-txt').disabled=!canExport || busy || loading || !!pending;
    $('recovery').hidden=!pending;$('recover-operation').disabled=busy;
    $('continuation').hidden=!view?.canContinue || !!pending;$('retry-continuation').disabled=busy;
    $('thinking').hidden=!busy || !conversation;
  }
  async function run(action) {
    if(busy)return;
    busy=true;controls();
    try{await action();}
    catch(error){notice(error.message || '连接失败，请确认后端正在运行。');}
    finally{busy=false;controls();}
  }
  function locate() {
    const url=new URL(location.href);url.search='';
    if(work)url.searchParams.set('workId',work.id);
    if(conversation)url.searchParams.set('conversationId',conversation.id);
    history.replaceState(null,'',url);
  }
  function renderSidebar() {
    $('works').replaceChildren();
    if(!works.length){const p=document.createElement('p');p.className='list-heading';p.textContent='你的故事会出现在这里';$('works').append(p);}
    for(const item of works) {
      const button=document.createElement('button');button.type='button';button.className='work-item';
      button.textContent=item.idea.length>30?item.idea.slice(0,30)+'…':item.idea;button.title=item.idea;
      button.setAttribute('aria-current',String(work?.id===item.id));
      button.addEventListener('click',()=>run(()=>selectWork(item)));$('works').append(button);
    }
    $('conversation-section').hidden=!work;$('conversations').replaceChildren();
    conversations.forEach((item,i)=>{
      const button=document.createElement('button');button.type='button';button.className='conversation-item';button.dataset.conversation=item.id;
      button.textContent=`对话 ${i+1}`;button.setAttribute('aria-current',String(conversation?.id===item.id));
      button.addEventListener('click',()=>run(()=>selectConversation(item)));$('conversations').append(button);
    });
    $('work-title').textContent=work?work.idea.slice(0,26):'新的创作';
    document.title=work?`${work.idea.slice(0,15)} · 拾念`:'拾念 · 对话创作';
  }
  // Render a small Markdown subset with DOM nodes. Raw HTML, scripts and remote media are always text.
  function inline(element,text) {
    const pieces=text.split(/(\*\*[^*]+\*\*|`[^`]+`)/g);
    for(const piece of pieces) {
      if(piece.startsWith('**') && piece.endsWith('**')) {const strong=document.createElement('strong');strong.textContent=piece.slice(2,-2);element.append(strong);}
      else if(piece.startsWith('`') && piece.endsWith('`')) {const code=document.createElement('code');code.textContent=piece.slice(1,-1);element.append(code);}
      else element.append(document.createTextNode(piece));
    }
  }
  function markdown(element,text) {
    element.replaceChildren();let list=null;
    for(const line of text.split(/\r?\n/)) {
      if(!line.trim()){list=null;continue;}
      const heading=/^(#{1,3})\s+(.+)$/.exec(line),item=/^\s*([-*]|\d+\.)\s+(.+)$/.exec(line);
      if(item){const ordered=/\d/.test(item[1]);if(!list || list.tagName!==(ordered?'OL':'UL')){list=document.createElement(ordered?'ol':'ul');element.append(list);}const li=document.createElement('li');inline(li,item[2]);list.append(li);continue;}
      list=null;
      const node=document.createElement(heading?'h'+heading[1].length:/^---+$/.test(line)?'hr':'p');
      if(node.tagName!=='HR')inline(node,heading?heading[2]:line);element.append(node);
    }
  }
  function render() {
    const messages=[...(view?.messages || [])];
    if(pending?.request.content && messages.length===pending.request.expectedMessageCount)
      messages.push({role:'user',content:pending.request.content});
    $('welcome').hidden=messages.length>0;$('messages').replaceChildren();
    for(const message of messages) {
      const article=document.createElement('article');article.className='message '+(message.role==='user'?'user':'assistant');
      if(message.role!=='user'){const avatar=document.createElement('span');avatar.className='assistant-avatar';avatar.textContent='拾';article.append(avatar);}
      const bubble=document.createElement('div');bubble.className='bubble';bubble.textContent=message.content;article.append(bubble);$('messages').append(article);
    }
    const outlines=view?.outlines || [];displayed=outlines.find(o=>o.version===displayed?.version) || outlines.at(-1) || null;
    $('outline-version').replaceChildren();
    if(!outlines.length)$('outline-version').add(new Option('暂无版本',''));
    for(const o of outlines)$('outline-version').add(new Option(`第 ${o.version} 版 · ${outlineStatus(o)}`,o.version));
    $('outline-version').value=displayed?.version || '';
    renderDocument();
    renderChapters();
    renderManuscript();
    $('stage').textContent=({DISCUSS_IDEA:'灵感讨论',CONFIRM_REQUIREMENT:'确认新想法',CLARIFY_OUTLINE:'等待你补充',REVIEW_OUTLINE:'大纲审阅',
      SELECT_PLATFORM:'确认平台',RECONFIRM_SKILL:'确认写作规范',READY_FOR_CHAPTER_SETUP:'正文准备',REVIEW_CHAPTER:'章节审阅',CONTINUE_CHAPTER:'可续写或导出'})[view?.stage] || '灵感讨论';
    const profile=view?.publication?.selection?.profileId;
    $('platform-status').textContent=view?.publication?.options?.find(o=>o.profileId===profile)?.label || '';
    updateHint();
    $('message-scroll').scrollTop=$('message-scroll').scrollHeight;
    controls();
  }
  function renderDocument() {
    $('document-empty').hidden=!!displayed;$('outline-content').hidden=!displayed;
    if(displayed)markdown($('outline-content'),displayed.content);else $('outline-content').replaceChildren();
    renderProgress();
    $('outline-status').textContent=displayed?`第 ${displayed.version} 版 · ${outlineStatus(displayed)}`:'尚未生成大纲';
    $('composer-hint').textContent=displayed?`正在查看第 ${displayed.version} 版 · 直接说出你的意见`:'讨论、修改、采用，都可以直接说。';
  }
  function renderProgress() {
    const progress=view?.progress;
    const panel=$('plot-progress');
    const list=$('plot-list');
    list.replaceChildren();
    panel.hidden=!progress || displayed?.version!==progress.outlineVersion;
    if(panel.hidden)return;
    const count=progress.items.filter(item=>item.links.length).length;
    $('plot-summary').textContent=progress.items.length?
      `正式稿已关联 ${count} / ${progress.items.length} 个情节`:'此版大纲暂无可识别的情节';
    const note=progress.needsReview.map(n=>`第 ${n} 章`).join('、');
    $('plot-note').textContent=note ? `${note} 缺少有效关联，需核对正文或创作依据。`:
      count && count===progress.items.length ? '全部情节已关联。请核对结尾和正文原句，再决定是否完稿。':
      '仅统计已采用且依据有效的章节。展开可核对正文原句。';
    for(const item of progress.items){
      const row=document.createElement('li');
      const label=document.createElement('span');
      label.textContent=(item.links.length?'已关联 · ':'待写或核对 · ')+item.text;
      row.append(label);
      for(const link of item.links){
        const source=document.createElement('button');
        source.type='button';
        source.textContent=`第 ${link.position} 章 · 第 ${link.version} 版　「${link.quote}」`;
        source.addEventListener('click',()=>{
          if(busy || pending)return;
          chapterShown={chapterId:link.chapterId,version:link.version};
          renderChapters();tab('chapter');$('chapter-view').scrollTop=0;
        });
        row.append(source);
      }
      list.append(row);
    }
  }
  function outlineStatus(outline) {
    const accepted=view?.outlines?.find(o=>o.status==='ACCEPTED');
    if(outline.status==='PENDING_REVIEW' && accepted && outline.version<accepted.version)return '历史稿';
    return {PENDING_REVIEW:'待审阅',ACCEPTED:'已采用',SUPERSEDED:'历史稿'}[outline.status] || outline.status;
  }
  async function refresh() {
    if(!conversation)return;
    view=await api(base()+'/dialogue');render();
  }
  // Codex writes through the host API. Keep the viewed conversation current without sending model requests.
  let syncingHost=false;
  const documentKey=value=>JSON.stringify([value?.messages,value?.outlines,value?.publication,value?.chapterLibrary]);
  async function syncHostChanges(){
    if(syncingHost || busy || pending || !conversation || document.hidden)return;
    syncingHost=true;
    const activeWork=work.id,activeConversation=conversation.id;
    try {
      const incoming=await api(base()+'/dialogue');
      if(busy || pending || work?.id!==activeWork || conversation?.id!==activeConversation)return;
      if(documentKey(incoming)===documentKey(view))return;
      const oldScroll=$('message-scroll').scrollTop;
      const nearEnd=$('message-scroll').scrollHeight-oldScroll-$('message-scroll').clientHeight<80;
      const oldChapter=view?.chapterLibrary;
      if(incoming.chapterLibrary?.revision!==oldChapter?.revision){
        const changed=incoming.chapterLibrary?.chapters.find(doc=>{
          const before=oldChapter?.chapters.find(old=>old.id===doc.id);
          return !before || before.pendingVersion!==doc.pendingVersion || before.acceptedVersion!==doc.acceptedVersion;
        });
        if(changed){chapterShown={chapterId:changed.id};tab('chapter',false);}
      }
      if(JSON.stringify(incoming.outlines)!==JSON.stringify(view?.outlines))displayed=null;
      view=incoming;render();
      if(!nearEnd)$('message-scroll').scrollTop=oldScroll;
    } catch(_) { /* Preserve the last readable draft while the local backend restarts. */ }
    finally {syncingHost=false;}
  }
  setInterval(syncHostChanges,4000);
  function updateHint(){
    if(activeTab==='manuscript') {
      $('composer-hint').textContent='修改或采用章节时，请先在正文中打开对应版本。';
      return;
    }
    $('composer-hint').textContent=activeTab==='chapter'&&chapterShown?`正文第 ${chapterShown.position} 章 · 第 ${chapterShown.version} 版`:
      displayed?`正在查看大纲第 ${displayed.version} 版 · 直接说出你的意见`:'讨论、修改、采用，都可以直接说。';
  }
  function renderChapters(){
    const docs=view?.chapterLibrary?.chapters || [];
    const doc=docs.find(d=>d.id===chapterShown?.chapterId) || docs.at(-1);
    const selected=doc?.versions.find(v=>v.version===chapterShown?.version) || doc?.versions.find(v=>v.version===(doc.pendingVersion || doc.acceptedVersion)) || doc?.versions.at(-1);
    chapterShown=selected?{chapterId:doc.id,version:selected.version,position:doc.position}:null;
    $('chapter-id').replaceChildren();$('chapter-version').replaceChildren();
    for(const item of docs)$('chapter-id').add(new Option(`第 ${item.position} 章 · ${item.versions.at(-1)?.title || ''}`,item.id));
    if(doc){
      $('chapter-id').value=doc.id;
      for(const v of doc.versions)$('chapter-version').add(new Option(`第 ${v.version} 版 · ${v.version===doc.pendingVersion?'待审阅':v.version===doc.acceptedVersion?'当前采用':'历史稿'}`,v.version));
      $('chapter-version').value=selected.version;
    }
    $('chapter-empty').hidden=!!selected;$('chapter-content').hidden=!selected;
    $('chapter-empty').querySelector('p').textContent=view && !view.chapterLibrary?
      '当前旧模式只支持大纲；正文与章节请从 MySQL 工作台打开作品后继续。':
      '采用大纲并选好平台后，直接告诉我“开始写第一章”。修改、采用、恢复历史和续写下一章，也在对话里提出。';
    if(selected)markdown($('chapter-content'),`# ${selected.title}\n\n${selected.content}`);else $('chapter-content').replaceChildren();
    const changed=selected && basisChanged(doc,selected);
    renderChecks(selected,changed);
    $('chapter-status').textContent=selected?`第 ${doc.position} 章第 ${selected.version} 版 · ${selected.version===doc.pendingVersion?'待审阅，尚未替换正式稿':selected.version===doc.acceptedVersion?'当前采用稿':'历史稿，仅查看'}${changed?' · 创作依据已变化，需重新检查／修订':''}`:'';
    updateHint();
  }
  function renderChecks(version,changed) {
    const panel=$('chapter-checks');
    panel.hidden=!version;
    if(!version)return;
    const content=version.content;
    const count=Array.from(content.replace(/\s/g,'')).length;
    const notes=[];
    const paragraphs=new Set();
    for(const line of content.split(/\r?\n/)){
      const text=line.trim();
      if(text.length<20)continue;
      if(paragraphs.has(text))notes.push(`重复段落 · ${text.slice(0,36)}…`);
      paragraphs.add(text);
    }
    const plan=view?.progress;
    if(!changed && plan?.items.length){
      for(const item of plan.items){
        if(item.text.length>=20 && content.includes(item.text))notes.push(`大纲原句 · ${item.text}`);
      }
      const links=version.evidence || [];
      if(!links.length)notes.push('本版没有情节对应记录，请核对正文。');
      for(const link of links){
        const node=plan.items.find(item=>item.number===link.node);
        if(node)notes.push(`情节 ${node.number} · ${node.text}　「${link.quote}」`);
      }
    }
    const list=$('check-list');list.replaceChildren();
    for(const note of notes){const row=document.createElement('li');row.textContent=note;list.append(row);}
    $('check-summary').textContent=`正文 ${count} 字符 · 审阅提示`;
    if(!notes.length){const row=document.createElement('li');row.textContent='未发现重复长段。';list.append(row);}
  }
  function basisChanged(doc,version) {
    const basis=view?.publication?.basis;
    const refs=view.chapterLibrary.chapters.filter(d=>d.position<doc.position);
    const previous=version.basis.preceding;
    return version.basis.outlineVersion!==basis?.acceptedOutlineVersion ||
      version.basis.requirementVersion!==basis?.requirementVersion ||
      version.basis.selectionRevision!==basis?.selectionRevision ||
      previous.length!==refs.length || refs.some((d,i)=>previous[i].chapterId!==d.id || previous[i].version!==d.acceptedVersion);
  }
  function renderManuscript() {
    const docs=view?.chapterLibrary?.chapters || [];
    const adopted=docs.filter(doc=>doc.acceptedVersion!=null);
    $('manuscript-tab').hidden=!adopted.length;
    if(!adopted.length && activeTab==='manuscript')tab('outline');
    const panel=$('manuscript-content');
    panel.replaceChildren();
    if(activeTab!=='manuscript')return;
    const stale=[];
    for(const doc of adopted) {
      const version=doc.versions.find(v=>v.version===doc.acceptedVersion);
      const chapter=document.createElement('section');
      const heading=document.createElement('h1');
      heading.textContent=version.title;
      const prose=document.createElement('div');
      markdown(prose,version.content);
      chapter.append(heading,prose);
      panel.append(chapter);
      if(basisChanged(doc,version))stale.push(doc.position);
    }
    $('manuscript-status').textContent=`已采用 ${adopted.length} 章`;
    const warnings=[];
    if(docs.some(doc=>doc.pendingVersion!=null))warnings.push('待审稿未计入全文，下载仍使用已采用版本。');
    if(stale.length)warnings.push(`第 ${stale.join('、')} 章的创作依据已变化，请核对。`);
    $('manuscript-warning').textContent=warnings.join(' ');
  }
  async function downloadManuscript(format) {
    notice('');
    const revision=view.chapterLibrary.revision;
    const response=await fetch(`/works/${encodeURIComponent(work.id)}/manuscript?revision=${revision}&format=${format}`,{cache:'no-store'});
    if(response.status===409) {
      await refresh();
      notice('正文已更新，请核对正式全文后重新下载。');
      return;
    }
    if(!response.ok)throw new Error('下载失败，请刷新作品后再试。');
    const url=URL.createObjectURL(await response.blob());
    const link=document.createElement('a');
    link.href=url;
    const name=work.idea.slice(0,24).replace(/[\\/:*?"<>|\x00-\x1f]/g,'_').trim();
    link.download=`${name || '拾念'}-正式全文-r${revision}.${format}`;
    link.click();
    setTimeout(()=>URL.revokeObjectURL(url),30000);
  }
  async function selectConversation(item) {
    conversation=item;view=null;displayed=null;chapterShown=null;pending=null;notice('');
    if(item){
      try{pending=JSON.parse(sessionStorage.getItem(storageKey()) || 'null');}catch{notice('无法恢复本地发送记录，请先检查对话历史。');}
      locate();await refresh();
    } else {locate();render();}
    renderSidebar();
    if(matchMedia('(max-width:580px)').matches)document.body.classList.remove('sidebar-open');
  }
  async function selectWork(item,preferredConversation) {
    work=item;conversations=await api(`/works/${encodeURIComponent(item.id)}/conversations`);
    await selectConversation(conversations.find(c=>c.id===preferredConversation) || conversations.at(-1) || null);
  }
  async function refreshWorks() {
    works=await api('/works');
    if(work){const current=works.find(w=>w.id===work.id);if(current)await selectWork(current,conversation?.id);else reset();}
    renderSidebar();
  }
  function reset() {
    work=null;conversations=[];conversation=null;view=null;displayed=null;chapterShown=null;pending=null;notice('');locate();renderSidebar();render();$('message').focus();
  }
  function consume(result) {
    if(result.outcome==='RUNNING'){notice('拾念仍在处理这条消息。稍后再核对，不会重复发送。');view=result;render();return;}
    if(result.operationId!==pending?.request.operationId)throw new Error('尚未收到能与这次发送对应的结果，请继续核对。');
    const changedChapter=result.chapterLibrary && result.chapterLibrary.revision!==view?.chapterLibrary?.revision;
    const changedDocument=changedChapter?result.chapterLibrary.chapters.find(doc=>{
      const before=view?.chapterLibrary?.chapters.find(old=>old.id===doc.id);
      return !before || before.versions.length!==doc.versions.length || before.acceptedVersion!==doc.acceptedVersion || before.pendingVersion!==doc.pendingVersion;
    }):null;
    forget();view=result;displayed=null;
    if(changedChapter){chapterShown=changedDocument?{chapterId:changedDocument.id}:null;tab('chapter');}
    if(result.focus==='manuscript') {
      tab('manuscript',false);
      if(matchMedia('(max-width:850px)').matches)document.body.classList.add('document-open');
      else document.body.classList.remove('document-closed');
      $('manuscript-view').scrollTop=0;
    }
    render();
    notice(result.error?.message || '');
  }
  async function sendPending() {
    const saved=pending;
    try {
      const result=await api(base()+saved.route,'POST',saved.requestBody || saved.request);consume(result);
    } catch(error) {
      if(pending && [400,403,404,409].includes(error.status)) {
        try{consume(await api(base()+'/turns/'+encodeURIComponent(pending.request.operationId)));}
        catch(checkError){if(checkError.status===404){forget();await refresh();notice(error.message);}else notice('原请求状态暂未确认，请继续核对。');}
      }
      else if(pending)notice('本次发送结果尚未确认，已保留原请求。请核对发送结果，避免重复。');
      else throw error;
    }
  }
  async function ensureConversation(content) {
    if(!work) {
      try {work=await api('/works','POST',{idea:content});}
      catch(error){await refreshWorks();throw new Error('作品创建结果未确认，请先检查左侧作品列表，避免重复创建。');}
      works=await api('/works');renderSidebar();locate();
    }
    if(!conversation) {
      try{conversation=await api(`/works/${encodeURIComponent(work.id)}/conversations`,'POST');}
      catch(error){conversations=await api(`/works/${encodeURIComponent(work.id)}/conversations`);renderSidebar();throw new Error('会话创建结果未确认，请先从左侧选择已有会话。');}
      conversations=await api(`/works/${encodeURIComponent(work.id)}/conversations`);renderSidebar();locate();await refresh();
    }
  }
  $('message-form').addEventListener('submit',event=>{
    event.preventDefault();if($('send-message').disabled)return;
    const content=$('message').value.trim();if(!content)return;
    run(async()=>{
      notice('');await ensureConversation(content);
      const request={operationId:crypto.randomUUID(),content,expectedMessageCount:view.messages.length,displayedOutlineVersion:displayed?.version || null,
        displayedChapter:view.chapterLibrary?{chapterId:activeTab==='chapter'?chapterShown?.chapterId || null:null,version:activeTab==='chapter'?chapterShown?.version || null:null,revision:view.chapterLibrary.revision}:null};
      remember({route:'/turns',request}); // Preserve before send; never append the same author utterance twice.
      $('message').value='';$('message').style.height='';render();
      await sendPending();
    });
  });
  $('recover-operation').addEventListener('click',()=>run(async()=>{
    if(!pending)return;
    if(pending.allowResend){await sendPending();return;}
    try{consume(await api(base()+'/turns/'+encodeURIComponent(pending.request.operationId)));}
    catch(error){
      if(error.status===404){await refresh();notice('当前运行中没有原记录，先保留原请求；点击再次核对可重新提交同一请求。');$('recovery-text').textContent='未查询到原操作，可使用原请求重新核对。';pending.allowResend=true;remember(pending);}
      else throw error;
    }
  }));
  $('retry-continuation').addEventListener('click',()=>run(async()=>{
    const operationId=crypto.randomUUID();remember({route:'/turns/'+operationId+'/continue',request:{operationId},requestBody:undefined});
    await sendPending();
  }));
  $('message').addEventListener('input',()=>{ $('message').style.height='auto';$('message').style.height=Math.min($('message').scrollHeight,160)+'px';controls(); });
  $('message').addEventListener('keydown',event=>{if(event.key==='Enter' && !event.shiftKey && !event.isComposing && event.keyCode!==229){event.preventDefault();if(!$('send-message').disabled)$('message-form').requestSubmit();}});
  $('new-story').addEventListener('click',()=>{if(!busy)reset();});
  $('new-conversation').addEventListener('click',()=>run(async()=>{
    const item=await api(`/works/${encodeURIComponent(work.id)}/conversations`,'POST');
    conversations=await api(`/works/${encodeURIComponent(work.id)}/conversations`);await selectConversation(item);
  }));
  $('refresh-works').addEventListener('click',()=>run(refreshWorks));
  $('refresh-context').addEventListener('click',()=>run(refresh));
  $('outline-version').addEventListener('change',()=>{displayed=view.outlines.find(o=>String(o.version)===$('outline-version').value);renderDocument();});
  function tab(name,draw=true) {
    activeTab=name;
    for(const key of ['outline','chapter','manuscript']) {
      const selected=key===name;
      $(key+'-view').hidden=!selected;
      $(key+'-tab').classList.toggle('active',selected);
      $(key+'-tab').setAttribute('aria-selected',String(selected));
    }
    $('outline-version').hidden=name!=='outline';
    $('document-name').textContent=({outline:'故事大纲',chapter:'故事正文',manuscript:'正式全文'})[name];
    if(draw && name==='manuscript')renderManuscript();
    updateHint();
  }
  $('chapter-id').addEventListener('change',()=>{chapterShown={chapterId:$('chapter-id').value};renderChapters();controls();});
  $('chapter-version').addEventListener('change',()=>{if(chapterShown){chapterShown.version=Number($('chapter-version').value);renderChapters();controls();}});
  for(const name of ['outline','chapter','manuscript'])$(name+'-tab').addEventListener('click',()=>tab(name));
  for(const format of ['md','txt'])$('export-'+format).addEventListener('click',()=>run(()=>downloadManuscript(format)));
  $('toggle-sidebar').addEventListener('click',()=>{
    const mobile=matchMedia('(max-width:580px)').matches;
    document.body.classList.toggle(mobile?'sidebar-open':'sidebar-closed');
    $('toggle-sidebar').setAttribute('aria-expanded',String(mobile?document.body.classList.contains('sidebar-open'):!document.body.classList.contains('sidebar-closed')));
  });
  $('toggle-document').addEventListener('click',()=>{
    const narrow=matchMedia('(max-width:850px)').matches;document.body.classList.toggle(narrow?'document-open':'document-closed');
    $('toggle-document').setAttribute('aria-expanded',String(narrow?document.body.classList.contains('document-open'):!document.body.classList.contains('document-closed')));
  });
  if(!backend){loading=false;notice('请通过后端打开拾念对话工作台。');$('connection-help').hidden=false;controls();document.body.dataset.ready='true';return;}
  run(async()=>{
    await refreshWorks();
    const selected=works.find(w=>w.id===params.get('workId'));
    if(selected)await selectWork(selected,params.get('conversationId'));
    else if(params.has('workId'))notice('这部作品不在当前后端运行中，可从左侧选择作品或开始新的创作。');
    else render();
  }).finally(()=>{loading=false;controls();document.body.dataset.ready='true';});
})();
