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
  let chapterShown=null,activeTab='outline',reference=null,newOptions=null;
  let receipts={};
  const unsavedWorkOptions=new Map();
  const narrow=matchMedia('(max-width:959px)');
  const phone=matchMedia('(max-width:640px)');
  const panes=document.querySelector('.panes');
  const notice=text=>{ $('notice').textContent=text || ''; };
  const base=()=>`/works/${encodeURIComponent(work.id)}/conversations/${encodeURIComponent(conversation.id)}`;
  const storageKey=()=>`shinian.dialogue.pending:${work.id}:${conversation.id}`;
  const receiptKey=()=>`shinian.dialogue.receipts:${work.id}:${conversation.id}`;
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
  window.bindStudioCapabilities?.({
    api,getWork:()=>work,getNewOptions:()=>newOptions || {skills:[],tools:[]},
    setNewOptions:options=>{newOptions=options;},
    getUnsavedOptions:id=>unsavedWorkOptions.get(id),
    clearUnsavedOptions:id=>unsavedWorkOptions.delete(id)
  });
  function references() {
    return [
      ...(view?.outlines || []).map(outline=>({
        id:{kind:'OUTLINE',chapterId:null,version:outline.version},label:`大纲 · 第 ${outline.version} 版`
      })),
      ...(view?.chapterLibrary?.chapters || []).flatMap(chapter=>chapter.versions.map(version=>({
        id:{kind:'CHAPTER',chapterId:chapter.id,version:version.version},
        label:`第 ${chapter.position} 章 · 第 ${version.version} 版 · ${version.title}`
      })))
    ];
  }
  function setReference(value) {
    reference=value;
    $('reference-chip').hidden=!value;
    $('reference-label').textContent=value?`本轮引用 · ${value.label}`:'';
  }
  function controls() {
    document.body.dataset.busy=String(busy);
    const blocked=!backend || busy || loading || !!pending || view?.canContinue || view?.outcome==='RUNNING';
    $('message').disabled=!!blocked;$('send-message').disabled=!!blocked || !$('message').value.trim();
    $('pick-reference').disabled=!!blocked || !(view?.outlines?.length || view?.chapterLibrary?.chapters?.length);
    $('clear-reference').disabled=!!blocked;
    $('open-capabilities').disabled=!window.bindStudioCapabilities || !backend || busy || loading || !!pending || view?.outcome==='RUNNING';
    document.querySelectorAll('.turn-activity button').forEach(button=>button.disabled=busy || !!pending);
    ['new-story','new-conversation','refresh-works','refresh-context'].forEach(id=>$(id).disabled=!backend || busy || loading);
    $('new-conversation').disabled=!work || busy || loading || !!pending;
    document.querySelectorAll('.work-item,.conversation-item').forEach(b=>b.disabled=busy || loading);
    $('outline-version').disabled=!view?.outlines?.length || busy || !!pending;
    const outlineAdoption=$('adopt-outline');
    outlineAdoption.hidden=activeTab!=='outline' || displayed?.status!=='PENDING_REVIEW' ||
      displayed.version!==view?.publication?.basis?.pendingOutlineVersion;
    outlineAdoption.disabled=!!blocked || !conversation || outlineAdoption.hidden;
    $('chapter-id').disabled=!view?.chapterLibrary?.chapters?.length || busy || !!pending;
    $('chapter-version').disabled=!chapterShown || busy || !!pending;
    $('adopt-chapter').disabled=!!blocked || !conversation || activeTab!=='chapter' || $('adopt-chapter').hidden;
    const canExport=view?.chapterLibrary?.chapters.some(doc=>doc.acceptedVersion!=null);
    $('export-md').disabled=$('export-txt').disabled=!canExport || busy || loading || !!pending;
    $('open-export').disabled=$('export-md').disabled;
    const versionSelect=activeTab==='outline'?$('outline-version'):$('chapter-version');
    $('open-history').disabled=activeTab==='manuscript' || versionSelect.disabled;
    $('start-discussion').disabled=!backend || loading;
    $('file-tree').querySelectorAll('button').forEach(button=>button.disabled=busy || !!pending);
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
      button.textContent=item.idea;button.title=item.idea;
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
    $('work-title').title=work?.idea || '';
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
  function receiptFor(messages, index){
    if(messages[index]?.role==='user' && messages[index+1]?.role!=='assistant')return receipts[index];
    if(messages[index]?.role!=='assistant' || messages[index-1]?.role!=='user')return null;
    return receipts[index-1];
  }
  function activityCard(activity) {
    const card=document.createElement('div');card.className='turn-activity';
    const addLine=text=>{
      const line=document.createElement('p');line.textContent=text;card.append(line);
    };
    const {usage,draft}=activity;
    if(usage?.reference){
      const ref=usage.reference;
      addLine(`${ref.used?'已提供给模型':'本轮未读取'} · ${ref.label}`);
    }
    for(const skill of usage?.skillUses || [])addLine(`Skill · ${skill.id} · ${skill.version}`);
    if(!usage?.skillUses && usage?.outlineSkill)addLine(`大纲 Skill · ${usage.outlineSkill.id} · ${usage.outlineSkill.version}`);
    const toolStatus={OK:'完成',ALREADY_READ:'已读',TOOL_FAILED:'执行失败',MCP_ERROR:'服务调用失败',MCP_CHANGED:'服务工具已变化'};
    for(const call of usage?.tools || [])addLine(`MCP · ${call.name} · ${toolStatus[call.status] || call.status}`);
    if(draft){
      const button=document.createElement('button');button.type='button';button.textContent=draft.label;
      button.addEventListener('click',()=>{
        const {kind,chapterId,version}=draft.id;
        if(kind==='OUTLINE'){
          const outline=view.outlines.find(item=>item.version===version);
          if(!outline){notice('此大纲版本目前不可查看。');return;}
          displayed=outline;$('outline-version').value=String(version);
          renderDocument();tab('outline');
        }else if(kind==='CHAPTER'){
          const chapter=view.chapterLibrary?.chapters.find(item=>item.id===chapterId);
          if(!chapter?.versions.some(item=>item.version===version)){notice('此章节版本目前不可查看。');return;}
          chapterShown={chapterId,version};renderChapters();tab('chapter');
        }
        showDocument();$(activeTab+'-view').scrollTop=0;$(activeTab+'-tab').focus();
      });
      card.append(button);
    }
    return card;
  }
  function render() {
    const messages=[...(view?.messages || [])];
    if(pending?.request.content && messages.length===pending.request.expectedMessageCount)
      messages.push({role:'user',content:pending.request.content});
    $('welcome').hidden=messages.length>0;$('messages').replaceChildren();
    for(const [index,message] of messages.entries()) {
      const article=document.createElement('article');article.className='message '+(message.role==='user'?'user':'assistant');
      if(message.role!=='user'){const avatar=document.createElement('span');avatar.className='assistant-avatar';avatar.textContent='拾';article.append(avatar);}
      const bubble=document.createElement('div');bubble.className='bubble';bubble.textContent=message.content;article.append(bubble);
      const activity=receiptFor(messages,index);
      if(activity){article.classList.add('has-activity');article.append(activityCard(activity));}
      $('messages').append(article);
    }
    const outlines=view?.outlines || [];displayed=outlines.find(o=>o.version===displayed?.version) || outlines.at(-1) || null;
    $('outline-version').replaceChildren();
    if(!outlines.length)$('outline-version').add(new Option('暂无版本',''));
    for(const o of outlines)$('outline-version').add(new Option(`第 ${o.version} 版 · ${outlineStatus(o)}`,o.version));
    $('outline-version').value=displayed?.version || '';
    renderDocument();
    renderChapters();
    renderManuscript();
    renderFileTree();
    updateStatusbar();
    $('stage').textContent=({DISCUSS_IDEA:'灵感讨论',CONFIRM_REQUIREMENT:'确认新想法',CLARIFY_OUTLINE:'等待你补充',REVIEW_OUTLINE:'大纲审阅',
      SELECT_PLATFORM:'确认平台',RECONFIRM_SKILL:'确认写作规范',READY_FOR_CHAPTER_SETUP:'正文准备',REVIEW_CHAPTER:'章节审阅',CONTINUE_CHAPTER:'可续写或导出'})[view?.stage] || '灵感讨论';
    const profile=view?.publication?.selection?.profileId;
    $('platform-status').textContent=view?.publication?.options?.find(o=>o.profileId===profile)?.label || '';
    updateHint();
    $('message-scroll').scrollTop=$('message-scroll').scrollHeight;
    controls();
  }
  function renderDocument() {
    const feedback=$('outline-adopt-feedback');
    const version=String(displayed?.version ?? '');
    if(feedback.dataset.selection!==version)feedback.textContent='';
    feedback.dataset.selection=version;
    $('document-empty').hidden=!!displayed;$('outline-content').hidden=!displayed;
    if(displayed)markdown($('outline-content'),displayed.content);else $('outline-content').replaceChildren();
    renderProgress();
    $('outline-status').textContent=displayed?`第 ${displayed.version} 版 · ${outlineStatus(displayed)}`:'尚未生成大纲';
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
    if(outline.status==='PENDING_REVIEW' && outline.version!==view?.publication?.basis?.pendingOutlineVersion)return '历史稿';
    return {PENDING_REVIEW:'待审阅',ACCEPTED:'已采用',SUPERSEDED:'历史稿'}[outline.status] || outline.status;
  }
  async function refresh() {
    if(!conversation)return;
    view=await api(base()+'/dialogue');render();
  }
  async function adoptDraft(kind, submit) {
    const button=$('adopt-'+kind);
    if(button.disabled)return;
    const documentLabel=kind==='outline'?'大纲':'正文';
    await run(async()=>{
      const feedback=$(kind+'-adopt-feedback');
      feedback.dataset.state='pending';
      feedback.textContent=`正在采用${documentLabel}…`;
      let message, failure;
      try {
        message=await submit();
        render();
      } catch(error) {
        failure=error;
        message=error.message || '未确认采用结果。';
      }
      try {
        await refresh();
        if(failure?.status===404 || failure?.status===409) {
          message+=` 已刷新${documentLabel}，请核对当前待审稿后再试。`;
        } else if(!failure && kind==='outline' && view.stage==='SELECT_PLATFORM') {
          message+=` ${view.publication.question}。`;
        }
      } catch {
        message+=` ${documentLabel}同步失败，请刷新后核对采用状态。`;
      }
      feedback.dataset.state=failure?'error':'success';
      feedback.textContent=message;
    });
    if(button.hidden && activeTab===kind && document.activeElement===document.body)$(kind+'-version').focus();
  }
  function adoptOutline() {
    return adoptDraft('outline',async()=>{
      const version=displayed.version;
      const accepted=await api(`/works/${encodeURIComponent(work.id)}/outlines/${version}/accept`,'POST');
      if(accepted?.version!==version || accepted.status!=='ACCEPTED')throw new Error('未确认大纲采用结果。');
      const outlines=view.outlines.map(item=>{
        if(item.version===version)return accepted;
        return item.status==='ACCEPTED'?{...item,status:'SUPERSEDED'}:item;
      });
      view={...view,outlines};
      return `已采用第 ${version} 版大纲。`;
    });
  }
  function adoptChapter() {
    return adoptDraft('chapter',async()=>{
      const {chapterId,version}=chapterShown;
      const result=await api(`/works/${encodeURIComponent(work.id)}/chapters/adopt`,'POST',
        {conversationId:conversation.id,chapterId,version});
      if(result.outcome!=='COMPLETED' || !result.library)throw new Error(result.reply || '未确认采用结果。');
      view={...view,chapterLibrary:result.library};
      return result.reply || '已采用此稿。';
    });
  }
  // Codex writes through the host API. Keep the viewed conversation current without sending model requests.
  let syncingHost=false;
  const documentKey=value=>JSON.stringify([value?.messages,value?.outlines,value?.publication,value?.chapterLibrary]);
  async function syncHostChanges(){
    if(syncingHost || busy || pending || !conversation || document.hidden)return;
    syncingHost=true;
    const activeWork=work.id,activeConversation=conversation.id;
    const previousView=view;
    try {
      const incoming=await api(base()+'/dialogue');
      if(busy || pending || view!==previousView || work?.id!==activeWork || conversation?.id!==activeConversation)return;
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
      displayed?`大纲第 ${displayed.version} 版 · ${outlineStatus(displayed)}`:'文稿由你审阅后采用';
  }
  function renderChapters(){
    const docs=view?.chapterLibrary?.chapters || [];
    const doc=docs.find(d=>d.id===chapterShown?.chapterId) || docs.at(-1);
    const selected=doc?.versions.find(v=>v.version===chapterShown?.version) || doc?.versions.find(v=>v.version===(doc.pendingVersion || doc.acceptedVersion)) || doc?.versions.at(-1);
    chapterShown=selected?{chapterId:doc.id,version:selected.version,position:doc.position}:null;
    $('adopt-chapter').hidden=!selected || selected.version!==doc.pendingVersion;
    const feedback=$('chapter-adopt-feedback');
    const selection=selected?`${doc.id}/${selected.version}`:'';
    if(feedback.dataset.selection!==selection)feedback.textContent='';
    feedback.dataset.selection=selection;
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
      '采用大纲并选好平台后，直接告诉我“开始写第一章”。审阅正文后可点击“采用此稿”。';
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
  function renderFileTree(){
    const tree=$('file-tree');
    const query=$('file-search').value.trim().toLocaleLowerCase();
    tree.replaceChildren();
    const chapters=view?.chapterLibrary?.chapters||[];
    const outlines=view?.outlines||[];
    function group(title,items){
      const matches=items.filter(item=>`${item.label} ${item.status||''}`.toLocaleLowerCase().includes(query));
      if(!matches.length)return;
      const section=document.createElement('div');section.className='ft-group';
      const heading=document.createElement('p');heading.className='ft-group-title';heading.textContent=title;section.append(heading);
      for(const item of matches){
        const row=document.createElement('button');row.type='button';row.className='ft-row';row.title=item.label;
        row.setAttribute('aria-current',String(item.active));row.disabled=busy || !!pending;
        const icon=document.createElement('span');icon.className='ft-ico';icon.setAttribute('aria-hidden','true');
        const label=document.createElement('span');label.className='ft-name';label.textContent=item.label;row.append(icon,label);
        if(item.status){
          const status=document.createElement('span');status.className=item.status==='待审阅'?'ft-mark pending':'ft-mark';
          status.textContent=item.status;row.append(status);
        }
        row.addEventListener('click',()=>{
          item.open();
          showDocument();
          const focus=phone.matches?$(activeTab+'-tab'):tree.querySelector('[aria-current="true"]');
          focus?.focus({preventScroll:true});
        });
        section.append(row);
      }
      tree.append(section);
    }
    group('大纲',outlines.map(outline=>({
      label:`大纲 · 第 ${outline.version} 版`,status:outlineStatus(outline),
      active:activeTab==='outline' && displayed?.version===outline.version,
      open:()=>{
        displayed=outline;$('outline-version').value=String(outline.version);
        renderDocument();tab('outline');$('outline-view').scrollTop=0;
      }
    })));
    group('正文',chapters.map(chapter=>{
      const version=chapter.versions.find(v=>v.version===(chapter.pendingVersion ?? chapter.acceptedVersion)) || chapter.versions.at(-1);
      return {
        label:`第 ${chapter.position} 章${version?.title?' · '+version.title:''}`,
        status:chapter.pendingVersion!=null?'待审阅':chapter.acceptedVersion!=null?'已采用':'',
        active:activeTab==='chapter' && chapterShown?.chapterId===chapter.id,
        open:()=>{
          chapterShown={chapterId:chapter.id,version:version?.version};
          renderChapters();tab('chapter');$('chapter-view').scrollTop=0;
        }
      };
    }));
    if(chapters.some(chapter=>chapter.acceptedVersion!=null)){
      group('汇编',[{label:'正式全文',active:activeTab==='manuscript',open:()=>tab('manuscript')}]);
    }
    if(!tree.firstChild){
      const empty=document.createElement('p');empty.className='ft-empty';empty.setAttribute('role','status');
      empty.textContent=query?'没有匹配的文稿':'还没有大纲或正文';
      tree.append(empty);
    }
  }
  function updateStatusbar(){
    const chapters=view?.chapterLibrary?.chapters || [];
    const adopted=chapters.filter(chapter=>chapter.acceptedVersion!=null).length;
    $('chapter-count').textContent=chapters.length?`${adopted} / ${chapters.length} 章已采用`:'';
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
    conversation=item;view=null;displayed=null;chapterShown=null;pending=null;receipts={};setReference(null);notice('');
    $('outline-adopt-feedback').textContent='';
    $('chapter-adopt-feedback').textContent='';
    if(item){
      try{pending=JSON.parse(sessionStorage.getItem(storageKey()) || 'null');}catch{notice('无法恢复本地发送记录，请先检查对话历史。');}
      try{receipts=JSON.parse(sessionStorage.getItem(receiptKey()) || '{}') || {};}catch{receipts={};}
      locate();await refresh();
    } else {locate();render();}
    renderSidebar();
    if(phone.matches && document.body.classList.contains('sidebar-open')){
      setSidebar(false);
      $('toggle-sidebar').focus();
    }
  }
  async function selectWork(item,preferredConversation) {
    if(work?.id!==item.id){$('file-search').value='';newOptions=null;}
    work=item;conversations=await api(`/works/${encodeURIComponent(item.id)}/conversations`);
    await selectConversation(conversations.find(c=>c.id===preferredConversation) || conversations.at(-1) || null);
  }
  async function refreshWorks() {
    works=await api('/works');
    if(work){const current=works.find(w=>w.id===work.id);if(current)await selectWork(current,conversation?.id);else reset();}
    renderSidebar();
  }
  function reset() {
    work=null;conversations=[];conversation=null;view=null;displayed=null;chapterShown=null;pending=null;
    receipts={};newOptions=null;setReference(null);
    $('outline-adopt-feedback').textContent='';
    $('chapter-adopt-feedback').textContent='';
    $('file-search').value='';notice('');locate();renderSidebar();tab('outline');render();focusChat();
  }
  function consume(result) {
    if(result.outcome==='RUNNING'){notice('拾念仍在处理这条消息。稍后再核对，不会重复发送。');view=result;render();return;}
    if(result.operationId!==pending?.request.operationId)throw new Error('尚未收到能与这次发送对应的结果，请继续核对。');
    const changedChapter=result.chapterLibrary && result.chapterLibrary.revision!==view?.chapterLibrary?.revision;
    const changedDocument=changedChapter?result.chapterLibrary.chapters.find(doc=>{
      const before=view?.chapterLibrary?.chapters.find(old=>old.id===doc.id);
      return !before || before.versions.length!==doc.versions.length || before.acceptedVersion!==doc.acceptedVersion || before.pendingVersion!==doc.pendingVersion;
    }):null;
    if(result.activity){
      receipts[result.activity.sourceIndex]=result.activity;
      try{sessionStorage.setItem(receiptKey(),JSON.stringify(receipts));}catch(_){/* The current view retains the receipt. */}
    }
    forget();view=result;displayed=null;
    if(changedChapter){chapterShown=changedDocument?{chapterId:changedDocument.id}:null;tab('chapter');}
    if(result.focus==='manuscript') {
      tab('manuscript',false);
      showDocument();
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
      if(newOptions){unsavedWorkOptions.set(work.id,newOptions);newOptions=null;}
      works=await api('/works');renderSidebar();locate();
    }
    const staged=unsavedWorkOptions.get(work.id);
    if(staged){
      await api(`/works/${encodeURIComponent(work.id)}/capabilities`,'PUT',staged);
      unsavedWorkOptions.delete(work.id);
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
      if(reference)request.reference=reference.id;
      remember({route:'/turns',request}); // Preserve before send; never append the same author utterance twice.
      setReference(null);$('message').value='';$('message').style.height='';render();
      await sendPending();
    });
  });
  let referenceChoices=[];
  $('pick-reference').addEventListener('click',()=>{
    referenceChoices=references();
    const select=$('reference-select');
    select.replaceChildren(...referenceChoices.map((item,i)=>new Option(item.label,i)));
    const current=referenceChoices.findIndex(item=>reference && item.id.kind===reference.id.kind &&
      item.id.chapterId===reference.id.chapterId && item.id.version===reference.id.version);
    select.selectedIndex=Math.max(0,current);
    $('reference-dialog').showModal();
  });
  $('reference-form').addEventListener('submit',event=>{
    event.preventDefault();
    if(event.submitter?.value==='attach')setReference(referenceChoices[$('reference-select').selectedIndex] || null);
    $('reference-dialog').close();
  });
  $('clear-reference').addEventListener('click',()=>{setReference(null);$('message').focus();});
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
  $('outline-version').addEventListener('change',()=>{
    displayed=view.outlines.find(o=>String(o.version)===$('outline-version').value);
    renderDocument();updateHint();renderFileTree();controls();
  });
  const tabs=['outline','chapter','manuscript'];
  function tab(name,draw=true) {
    activeTab=name;
    for(const key of tabs) {
      const selected=key===name;
      $(key+'-view').hidden=!selected;
      $(key+'-tab').classList.toggle('active',selected);
      $(key+'-tab').setAttribute('aria-selected',String(selected));
      $(key+'-tab').tabIndex=selected?0:-1;
    }
    $('outline-version').hidden=name!=='outline';
    $('document-name').textContent=({outline:'故事大纲',chapter:'故事正文',manuscript:'正式全文'})[name];
    if(draw && name==='manuscript')renderManuscript();
    updateHint();
    if(draw){renderFileTree();controls();}
  }
  $('chapter-id').addEventListener('change',()=>{chapterShown={chapterId:$('chapter-id').value};renderChapters();renderFileTree();controls();});
  $('chapter-version').addEventListener('change',()=>{if(chapterShown){chapterShown.version=Number($('chapter-version').value);renderChapters();controls();}});
  $('adopt-outline').addEventListener('click',adoptOutline);
  $('adopt-chapter').addEventListener('click',adoptChapter);
  for(const name of tabs)$(name+'-tab').addEventListener('click',()=>tab(name));
  document.querySelector('.document-tabs').addEventListener('keydown',event=>{
    const visible=tabs.filter(name=>!$(name+'-tab').hidden);
    const index=visible.indexOf(activeTab);
    const next={ArrowLeft:(index+visible.length-1)%visible.length,ArrowRight:(index+1)%visible.length,Home:0,End:visible.length-1}[event.key];
    if(next===undefined)return;
    event.preventDefault();
    tab(visible[next]);$(visible[next]+'-tab').focus();
  });
  for(const format of ['md','txt'])$('export-'+format).addEventListener('click',()=>run(()=>downloadManuscript(format)));
  $('open-export').addEventListener('click',()=>{
    tab('manuscript');showDocument();$('manuscript-view').scrollTop=0;$('export-md').focus();
  });
  $('open-history').addEventListener('click',()=>{
    const versions=$(activeTab==='outline'?'outline-version':'chapter-version');
    versions.focus();
    try{versions.showPicker?.();}catch(_){/* The focused native select also works with the keyboard. */}
  });
  $('start-discussion').addEventListener('click',focusChat);
  $('file-search').addEventListener('input',renderFileTree);
  $('file-search').addEventListener('keydown',event=>{
    if(event.key==='Enter'){
      const first=$('file-tree').querySelector('button:not(:disabled)');
      if(first){event.preventDefault();first.click();}
    }
  });

  function setSidebar(open){
    document.body.classList.toggle('sidebar-closed',!phone.matches && !open);
    document.body.classList.toggle('sidebar-open',phone.matches && open);
    updateLayout();
  }
  function updateLayout(){
    const drawer=phone.matches && document.body.classList.contains('sidebar-open');
    $('sidebar-backdrop').hidden=!drawer;
    $('document-panel').inert=$('chat-panel').inert=drawer;
    $('toggle-sidebar').setAttribute('aria-expanded',String(phone.matches?drawer:!document.body.classList.contains('sidebar-closed')));
    const documentOpen=narrow.matches && panes.classList.contains('document-open');
    $('toggle-document').textContent=documentOpen?'对话':'文稿';
    $('toggle-document').setAttribute('aria-expanded',String(documentOpen));
    applyPaneWidths();
  }
  function showDocument(){
    if(!narrow.matches)return;
    panes.classList.add('document-open');
    if(phone.matches)setSidebar(false);else updateLayout();
  }
  function focusChat(){
    panes.classList.remove('document-open');
    if(phone.matches)setSidebar(false);else updateLayout();
    const scroll=$('message-scroll');
    scroll.scrollTop=scroll.scrollHeight;
    const message=$('message');
    if(!message.disabled)message.focus();
    else if(narrow.matches)$('toggle-document').focus();
  }
  $('toggle-sidebar').addEventListener('click',()=>{
    const open=$('toggle-sidebar').getAttribute('aria-expanded')!=='true';
    setSidebar(open);
    if(open && phone.matches)$('new-story').focus();
  });
  $('toggle-document').addEventListener('click',()=>{
    if(panes.classList.contains('document-open'))focusChat();else showDocument();
  });
  function closeDrawer(){
    setSidebar(false);$('toggle-sidebar').focus();
  }
  $('sidebar-backdrop').addEventListener('click',closeDrawer);
  document.addEventListener('keydown',event=>{
    if(document.querySelector('dialog[open]'))return;
    if((event.ctrlKey || event.metaKey) && !event.altKey && event.key.toLowerCase()==='k'){
      event.preventDefault();setSidebar(true);$('file-search').focus();$('file-search').select();
    }else if(event.key==='Escape' && !$('sidebar-backdrop').hidden){
      if(document.activeElement===$('file-search') && $('file-search').value){
        $('file-search').value='';renderFileTree();event.preventDefault();
      }else closeDrawer();
    }
  });
  phone.addEventListener('change',()=>{
    document.body.classList.remove('sidebar-open');
    updateLayout();
  });
  narrow.addEventListener('change',updateLayout);

  const paneWidths={side:readWidth('sideW',250),chat:readWidth('chatW',364)};
  const paneLimits={side:{min:190,max:360},chat:{min:300,max:580}};
  const handles={side:$('resizer-left'),chat:$('resizer-right')};
  function readWidth(key,fallback){
    try{return Number(localStorage.getItem('shinian.'+key)) || fallback;}catch(_){return fallback;}
  }
  function bounded(width,min,max){return Math.max(min,Math.min(width,max));}
  function applyPaneWidths(){
    const width=panes.clientWidth;
    const sideVisible=!document.body.classList.contains('sidebar-closed');
    const minSide=sideVisible?paneLimits.side.min:0;
    const minReading=narrow.matches?330:350;
    const chatMax=Math.min(paneLimits.chat.max,width-minReading-minSide);
    const chat=bounded(paneWidths.chat,paneLimits.chat.min,chatMax);
    const sideMax=Math.min(paneLimits.side.max,width-minReading-(narrow.matches?0:chat));
    const side=bounded(paneWidths.side,paneLimits.side.min,sideMax);
    const max={side:sideMax,chat:Math.min(paneLimits.chat.max,width-minReading-(sideVisible?side:0))};
    for(const [pane,actual] of Object.entries({side,chat})){
      panes.style.setProperty(`--${pane}-w`,`${actual}px`);
      const handle=handles[pane];
      handle.setAttribute('aria-valuemin',paneLimits[pane].min);
      handle.setAttribute('aria-valuemax',Math.max(paneLimits[pane].min,max[pane]));
      handle.setAttribute('aria-valuenow',actual);
      handle.setAttribute('aria-valuetext',`${actual} 像素`);
    }
  }
  for(const [pane,handle] of Object.entries(handles)){
    const direction=pane==='side'?1:-1;
    const current=()=>Number(handle.getAttribute('aria-valuenow'));
    const resize=value=>{
      paneWidths[pane]=bounded(value,paneLimits[pane].min,Number(handle.getAttribute('aria-valuemax')));
      applyPaneWidths();
    };
    const save=()=>{
      try{localStorage.setItem(`shinian.${pane}W`,paneWidths[pane]);}catch(_){/* The current size still applies. */}
    };
    let drag=null;
    handle.addEventListener('pointerdown',event=>{
      if(event.button!==0 || drag)return;
      handle.setPointerCapture(event.pointerId);
      drag={id:event.pointerId,x:event.clientX,width:current()};
      document.body.classList.add('resizing');
    });
    handle.addEventListener('pointermove',event=>{
      if(drag?.id===event.pointerId)resize(drag.width+direction*(event.clientX-drag.x));
    });
    handle.addEventListener('lostpointercapture',()=>{
      drag=null;document.body.classList.remove('resizing');save();
    });
    handle.addEventListener('keydown',event=>{
      const width={ArrowLeft:current()-direction*16,ArrowRight:current()+direction*16,
        Home:paneLimits[pane].min,End:Number(handle.getAttribute('aria-valuemax'))}[event.key];
      if(width===undefined)return;
      event.preventDefault();resize(width);save();
    });
  }
  window.addEventListener('resize',applyPaneWidths);
  updateLayout();
  if(!backend){loading=false;notice('请通过后端打开拾念对话工作台。');$('connection-help').hidden=false;controls();document.body.dataset.ready='true';return;}
  run(async()=>{
    await refreshWorks();
    const selected=works.find(w=>w.id===params.get('workId'));
    if(selected)await selectWork(selected,params.get('conversationId'));
    else if(params.has('workId'))notice('这部作品不在当前后端运行中，可从左侧选择作品或开始新的创作。');
    else render();
  }).finally(()=>{loading=false;controls();document.body.dataset.ready='true';});
})();
