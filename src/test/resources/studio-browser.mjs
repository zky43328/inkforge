// Real browser + Spring. Model ports are replaced by test doubles in StudioBrowserIT.
import fs from 'node:fs';
import path from 'node:path';
import {spawn} from 'node:child_process';
import {createServer} from 'node:http';
import {setTimeout as delay} from 'node:timers/promises';
import assert from 'node:assert/strict';
const [port, output] = process.argv.slice(2);
assert.match(port || '', /^\d+$/);
const origin = `http://127.0.0.1:${port}`;
fs.mkdirSync(output, {recursive:true});
async function api(route, method='GET', body) {
  const response = await fetch(origin + route, {method, headers:body===undefined?{}:{'Content-Type':'application/json'},
    body:body===undefined?undefined:JSON.stringify(body)});
  assert.ok(response.ok, `${method} ${route} => ${response.status}`);
  return {data:await response.json(), response};
}
assert.deepEqual((await api('/works')).data, []);
const chrome = process.env.PROGRAMFILES ? path.join(process.env.PROGRAMFILES,'Google/Chrome/Application/chrome.exe') : '';
assert.ok(fs.existsSync(chrome),'This opt-in test requires Chrome and Node on Windows.');
const userData = path.join(output,'chrome-profile-'+Date.now());
const browser = spawn(chrome,['--headless=new','--no-first-run','--no-default-browser-check',
  '--disable-background-networking','--remote-debugging-port=0','--remote-allow-origins=*',
  '--user-data-dir='+userData,'about:blank'],{windowsHide:true,stdio:'ignore'});
let socket;
const mcpCalls=[];
const mcp=createServer(async(request,response)=>{
  try {
    if(request.method==='DELETE'){
      assert.equal(request.headers['mcp-session-id'],'browser-fixture');
      response.writeHead(204).end();return;
    }
    let body='';
    for await(const chunk of request)body+=chunk;
    const {id,method,params}=JSON.parse(body);
    if(method!=='initialize'){
      assert.equal(request.headers['mcp-session-id'],'browser-fixture');
      assert.equal(request.headers['mcp-protocol-version'],'2025-06-18');
    }
    if(method==='notifications/initialized'){response.writeHead(202).end();return;}
    const schema={type:'object',properties:{q:{type:'string'}}};
    let result;
    if(method==='initialize'){
      response.setHeader('Mcp-Session-Id','browser-fixture');
      result={protocolVersion:'2025-06-18',capabilities:{tools:{}},serverInfo:{name:'fixture',version:'1'}};
    }else if(method==='tools/list'){
      result={tools:[
        {name:'lookup',description:'查询虚构旧城档案',inputSchema:schema,annotations:{readOnlyHint:true}},
        {name:'overwrite',inputSchema:schema,annotations:{readOnlyHint:false}}
      ]};
    }else{
      assert.equal(method,'tools/call');
      mcpCalls.push(params);
      result={content:[{type:'text',text:'旧城档案只在周一开放。'}],isError:false};
    }
    const payload=JSON.stringify({jsonrpc:'2.0',id,result});
    if(method==='tools/call')response.writeHead(200,{'Content-Type':'text/event-stream'}).end(`event: message\r\ndata: ${payload}\r\n\r\n`);
    else response.writeHead(200,{'Content-Type':'application/json'}).end(payload);
  }catch(error){
    response.writeHead(500).end();
    console.error(error);
  }
});
await new Promise(resolve=>mcp.listen(0,'127.0.0.1',resolve));
const mcpEndpoint=`http://127.0.0.1:${mcp.address().port}/mcp`;
try {
  const active = path.join(userData,'DevToolsActivePort');
  for(let i=0;i<150&&!fs.existsSync(active);i++)await delay(50);
  const [debugPort,wsPath] = fs.readFileSync(active,'utf8').trim().split(/\r?\n/);
  socket = new WebSocket(`ws://127.0.0.1:${debugPort}${wsPath}`);
  await new Promise((resolve,reject)=>{socket.onopen=resolve;socket.onerror=reject;});
  let serial=0, intercept=null; const waiting=new Map(), errors=[];
  socket.onmessage=({data})=>{
    const message=JSON.parse(data);
    if(message.method==='Runtime.exceptionThrown')errors.push(message.params.exceptionDetails.text);
    if(message.method==='Fetch.requestPaused' && intercept) intercept(message.params,message.sessionId);
    if(message.id){const receiver=waiting.get(message.id);waiting.delete(message.id);
      message.error?receiver.reject(new Error(JSON.stringify(message.error))):receiver.resolve(message.result);}
  };
  const cdp=(method,params={},sessionId)=>new Promise((resolve,reject)=>{
    const id=++serial;waiting.set(id,{resolve,reject});socket.send(JSON.stringify({id,method,params,sessionId}));
  });
  const {targetId}=await cdp('Target.createTarget',{url:'about:blank'});
  const {sessionId}=await cdp('Target.attachToTarget',{targetId,flatten:true});
  await cdp('Page.enable',{},sessionId);await cdp('Runtime.enable',{},sessionId);
  const evaluate=async expression=>{
    const result=await cdp('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true},sessionId);
    assert.equal(result.exceptionDetails,undefined,JSON.stringify(result.exceptionDetails));return result.result.value;
  };
  const wait=async expression=>{for(let i=0;i<160;i++){if(await evaluate(`Boolean(document.body && (${expression}))`))return;await delay(30);}throw new Error('Timeout '+expression+' '+await evaluate('document.body?.innerText'));};
  const results=[];
  const pass=name=>{results.push(name);console.log('PASS '+name);};
  const send=async text=>{
    await evaluate(`document.querySelector('#message').value=${JSON.stringify(text)};document.querySelector('#message').dispatchEvent(new Event('input'));document.querySelector('#message-form').requestSubmit()`);
    await wait("document.body.dataset.busy==='false' && document.querySelector('#recovery').hidden");
  };
  await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:960,deviceScaleFactor:1,mobile:false},sessionId);
  await cdp('Page.navigate',{url:origin+'/'},sessionId);
  await wait("document.body.dataset.ready==='true'");
  assert.equal(await evaluate("document.querySelector('#message').disabled"),false);
  assert.equal(await evaluate("document.querySelector('#interaction-mode')"),null);
  assert.equal(await evaluate("document.querySelector('#adopt-outline').hidden"),true);
  assert.equal(await evaluate("document.querySelector('#platform-link')"),null);
  pass('首页只有对话输入和文稿预览，无操作模式、采用按钮或平台跳转');
  const empty=await cdp('Page.captureScreenshot',{format:'png'},sessionId);
  fs.writeFileSync(path.join(output,'dialogue-empty.png'),Buffer.from(empty.data,'base64'));
  const sideWidth=await evaluate("document.querySelector('#sidebar').offsetWidth");
  const chatWidth=await evaluate("document.querySelector('#chat-panel').offsetWidth");
  await evaluate("document.querySelector('#resizer-left').dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowRight'}))");
  assert.equal(await evaluate("document.querySelector('#sidebar').offsetWidth"),sideWidth+16);
  const edge=await evaluate("document.querySelector('#resizer-right').getBoundingClientRect().left+5");
  await cdp('Input.dispatchMouseEvent',{type:'mousePressed',x:edge,y:160,button:'left',buttons:1,clickCount:1},sessionId);
  await cdp('Input.dispatchMouseEvent',{type:'mouseMoved',x:edge-24,y:160,button:'left',buttons:1},sessionId);
  await cdp('Input.dispatchMouseEvent',{type:'mouseReleased',x:edge-24,y:160,button:'left',buttons:0,clickCount:1},sessionId);
  assert.equal(await evaluate("document.querySelector('#chat-panel').offsetWidth"),chatWidth+24);
  await cdp('Page.reload',{},sessionId);
  await wait("document.body.dataset.ready==='true'");
  assert.equal(await evaluate("document.querySelector('#sidebar').offsetWidth"),sideWidth+16);
  assert.equal(await evaluate("document.querySelector('#chat-panel').offsetWidth"),chatWidth+24);
  await evaluate("document.querySelector('#toggle-sidebar').click()");
  assert.equal(await evaluate("document.querySelector('#sidebar').offsetWidth"),0);
  await evaluate("document.dispatchEvent(new KeyboardEvent('keydown',{key:'k',ctrlKey:true,bubbles:true}))");
  assert.equal(await evaluate("document.activeElement.id"),'file-search');
  pass('三栏可拖拽及按键调宽，刷新后保留；搜索快捷键可以打开已收起的侧栏');
  const openCapabilities=async()=>{
    await evaluate("document.querySelector('#open-capabilities').click()");
    await wait("document.querySelector('#capability-dialog').open && !document.querySelector('#close-capabilities').disabled");
  };
  const closeCapabilities=()=>evaluate("document.querySelector('#close-capabilities').click()");
  await openCapabilities();
  assert.equal(await evaluate("document.querySelector('#work-length-mode').value"),'short');
  const skillSource='---\nname: browser-emotion\ndescription: 测试大纲编排\nmetadata:\n  version: "1"\n---\n\n先列出每幕情绪落点。';
  await evaluate(`document.querySelector('[data-capability-tab="skills"]').click();
    const input=document.querySelector('#custom-skill-file');
    const transfer=new DataTransfer();transfer.items.add(new File([${JSON.stringify(skillSource)}],'SKILL.md'));
    input.files=transfer.files;input.dispatchEvent(new Event('change'));`);
  await wait("document.querySelector('#custom-skill-id').value==='browser-emotion'");
  await evaluate("document.querySelector('#custom-skill-form').requestSubmit()");
  await wait("document.querySelector('#capability-status').textContent.startsWith('Skill 已保存')");
  for(const markdown of [skillSource.replace('metadata:','metadata: ['),skillSource+'\n临时改动']){
    const response=await fetch(origin+'/api/studio/skills',{method:'PUT',headers:{'Content-Type':'application/json'},
      body:JSON.stringify({id:'browser-emotion',markdown})});
    assert.ok([400,409].includes(response.status));
  }
  const selectedSkills=['browser-emotion','browser-hook','browser-opening'];
  for(const [id,applies] of [['browser-hook',['hook','style']],['browser-opening',['outline','opening','chapter']]]) {
    await api('/api/studio/skills','PUT',{id,markdown:`---\nname: ${id}\ndescription: 测试适用环节\nmetadata:\n  version: "1"\n  applies: [${applies.join(', ')}]\n---\n\n测试编排规则。`});
  }
  await closeCapabilities();
  await openCapabilities();
  const skillTags=await evaluate(`Object.fromEntries(Array.from(document.querySelectorAll('#available-skills .skill-option'),label=>
    [label.querySelector('input').value,Array.from(label.querySelectorAll('.skill-stage-tag'),tag=>tag.textContent)]))`);
  assert.deepEqual(skillTags['browser-emotion'],['通用']);
  assert.deepEqual(skillTags['browser-hook'],['钩子','文风']);
  assert.deepEqual(skillTags['browser-opening'],['大纲','黄金前三章','章节']);
  await evaluate(`document.querySelector('[data-capability-tab="work"]').click();
    document.querySelectorAll('#available-skills input').forEach(input=>input.checked=${JSON.stringify(selectedSkills)}.includes(input.value));
    document.querySelector('#work-length-mode').value='long';
    document.querySelector('#work-capability-form').requestSubmit()`);
  await wait("document.querySelector('#capability-status').textContent==='已保存作品设置。'");
  await closeCapabilities();
  await openCapabilities();
  assert.deepEqual(await evaluate("Array.from(document.querySelectorAll('#available-skills input:checked'),input=>input.value)"),selectedSkills);
  await closeCapabilities();
  assert.deepEqual((await api('/works')).data,[]);
  pass('新作品默认短篇，可预选长篇及多个 Skill，发送首条消息时保存');
  // Commit the first chat turn, then drop its response. A reload must recover the same turn through GET.
  intercept=async(p,s)=>{await cdp(p.request.method==='POST'?'Fetch.failRequest':'Fetch.continueRequest',
    p.request.method==='POST'?{requestId:p.requestId,errorReason:'Aborted'}:{requestId:p.requestId},s);};
  await cdp('Fetch.enable',{patterns:[{urlPattern:'*/turns',requestStage:'Response'}]},sessionId);
  await evaluate("document.querySelector('#message').value='我想写一个邮递员收到未来来信、寻找亲人的故事';document.querySelector('#message').dispatchEvent(new Event('input'));document.querySelector('#message-form').requestSubmit()");
  await wait("document.body.dataset.busy==='false' && !document.querySelector('#recovery').hidden");
  const works=(await api('/works')).data;assert.equal(works.length,1);const work=works[0];
  const conversation=(await api(`/works/${work.id}/conversations`)).data[0];const base=`/works/${work.id}/conversations/${conversation.id}`;
  const capabilities=`/works/${work.id}/capabilities`;
  assert.deepEqual((await api(capabilities)).data,{skills:selectedSkills,tools:[],lengthMode:'long'});
  assert.equal((await api(base+'/messages')).data.length,2);
  await cdp('Fetch.disable',{},sessionId);intercept=null;
  pass('直接发送第一条灵感即创建作品会话，响应丢失也只保存一次消息');
  await cdp('Page.reload',{},sessionId);
  await wait("document.body.dataset.ready==='true' && !document.querySelector('#recovery').hidden");
  await evaluate("document.querySelector('#recover-operation').click()");
  await wait("document.body.dataset.busy==='false' && document.querySelector('#recovery').hidden");
  assert.match(await evaluate("document.querySelector('#messages').textContent"),/怎样结尾/);
  assert.equal((await api(base+'/messages')).data.length,2);
  pass('刷新后查询原回执恢复助手追问，不重复执行模型');
  await send('先讨论结局，不要生成');
  assert.equal((await api(base+'/messages')).data.length,4);
  assert.equal(await evaluate("document.querySelector('#message').disabled"),false);
  assert.match(await evaluate("document.querySelector('#messages').lastElementChild.textContent"),/先讨论兄妹重逢时的情绪/);
  assert.equal(await evaluate("document.querySelector('#recovery').hidden"),true);
  assert.match(await evaluate("document.querySelector('#notice').textContent"),/长度上限/);
  assert.doesNotMatch(await evaluate("document.querySelector('#notice').textContent"),/PRIVATE_PROVIDER_TEXT/);
  pass('第二轮判断截断后继续自然回复，显示原因并保持输入框可用');
  await send('温暖重逢，其他细节你定，先给我一版大纲');
  assert.equal((await api(`/works/${work.id}/outlines`)).data.length,1);
  assert.equal((await api(`/works/${work.id}/outlines`)).data[0].status,'PENDING_REVIEW');
  assert.match(await evaluate("document.querySelector('#outline-content').textContent"),/老车站/);
  assert.equal(await evaluate("document.querySelectorAll('#outline-content h2').length"),3);
  await evaluate("document.querySelector('#chapter-tab').click()");
  assert.equal(await evaluate("document.querySelector('#adopt-chapter').hidden"),true);
  await evaluate("document.querySelector('#outline-tab').click()");
  assert.match(await evaluate("document.querySelector('#messages .turn-activity').textContent"),/browser-emotion.*第 1 版待审稿/);
  assert.match(await evaluate("document.querySelector('#messages .turn-activity').textContent"),/browser-opening/);
  assert.doesNotMatch(await evaluate("document.querySelector('#messages .turn-activity').textContent"),/browser-hook/);
  await evaluate("document.querySelector('#messages .turn-activity button').click()");
  assert.equal(await evaluate("document.querySelector('#outline-version').value"),'1');
  pass('对话生成待审大纲并更新文稿面板，安全排版 Markdown');
  await send('为什么要在旧城寻找？');
  assert.match(await evaluate("document.querySelector('#messages').textContent"),/共有的记忆/);
  assert.equal((await api(`/works/${work.id}/outlines`)).data.length,1);
  pass('自然语言问题进入既有V2讨论解释，不修改大纲');
  await send('第二幕增加一次误会，保留温暖结局');
  assert.equal((await api(`/works/${work.id}/outlines`)).data.length,2);
  assert.match(await evaluate("document.querySelector('#outline-content').textContent"),/误会/);
  assert.equal(await evaluate('window.injected'),undefined);
  assert.equal(await evaluate("document.querySelector('#outline-content script')"),null);
  pass('自然语言改稿产生第二版，模型HTML按文本显示不执行');
  await send('再调整一下');
  assert.equal((await api(base+'/dialogue')).data.stage,'CLARIFY_OUTLINE');
  assert.equal((await api(`/works/${work.id}/outlines`)).data.length,2);
  pass('含糊改稿在同一对话追问，不猜测或自动采用');
  await send('保留主线，把第二幕的误会写得更自然');
  assert.equal((await api(`/works/${work.id}/outlines`)).data.length,3);
  pass('直接回答追问即可继续修订，澄清问题与消息窗口匹配');
  await send('这版可以，就采用这版');
  assert.equal((await api(`/works/${work.id}/outlines/current`)).data.version,3);
  assert.match(await evaluate("document.querySelector('#messages').lastElementChild.textContent"),/知乎/);
  assert.equal((await api(base+'/dialogue')).data.stage,'SELECT_PLATFORM');
  pass('对话确认采用第三版，助手紧接着在同一会话询问平台');
  await send('知乎');
  assert.equal((await api(base+'/dialogue')).data.publication.selection,null);
  assert.match(await evaluate("document.querySelector('#messages').lastElementChild.textContent"),/女频/);
  pass('平台回答不完整继续追问，不默认频道');
  await send('知乎女频');
  assert.equal((await api(base+'/dialogue')).data.publication.selection.profileId,'zhihu_yanxuan_female');
  assert.match(await evaluate("document.querySelector('#platform-status').textContent"),/女频/);
  assert.equal(await evaluate('location.pathname'),'/studio.html');
  const prepared=(await api(base+'/writing-context')).data;assert.equal(prepared.stage,'PREPARED');assert.equal(prepared.outline.version,3);
  assert.equal(prepared.skill.skillId,'zhihu-yanxuan-female');
  pass('自然语言保存知乎女频并可准备对应Skill，全程不离开对话页');
  await openCapabilities();
  await evaluate(`document.querySelector('[data-capability-tab="mcp"]').click();
    document.querySelector('#mcp-service-name').value='旧城服务';
    document.querySelector('#mcp-service-endpoint').value=${JSON.stringify(mcpEndpoint)};
    document.querySelector('#probe-mcp').click()`);
  await wait("document.querySelector('#capability-status').textContent.startsWith('已连接')");
  assert.match(await evaluate("document.querySelector('#mcp-tool-preview').textContent"),/lookup/);
  assert.doesNotMatch(await evaluate("document.querySelector('#mcp-tool-preview').textContent"),/overwrite/);
  await evaluate("document.querySelector('#mcp-service-form').requestSubmit()");
  await wait("document.querySelector('#capability-status').textContent.startsWith('服务已保存')");
  await closeCapabilities();
  const [server]=(await api('/api/studio/capabilities')).data.servers;
  assert.deepEqual(server.tools.map(tool=>tool.name),['lookup']);
  const denied=await fetch(origin+capabilities,{method:'PUT',headers:{'Content-Type':'application/json'},body:JSON.stringify({
    skills:selectedSkills,tools:[{serverId:server.id,toolName:'overwrite'}]
  })});
  assert.equal(denied.status,400);
  await send('先参考已采用稿，聊聊还有什么走向');
  assert.match(await evaluate("document.querySelector('#messages').lastElementChild.textContent"),/参考已采用的第 3 版/);
  assert.equal((await api(`/works/${work.id}/outlines`)).data.length,3);
  assert.deepEqual(mcpCalls,[]);
  pass('平台选择后可基于已采用大纲继续讨论，讨论不改变版本');
  await openCapabilities();
  assert.deepEqual(await evaluate("Array.from(document.querySelectorAll('#available-skills input:checked'),input=>input.value)"),selectedSkills);
  assert.equal(await evaluate("document.querySelector('#work-length-mode').value"),'long');
  await evaluate("document.querySelector('#available-tools input').checked=true;document.querySelector('#work-capability-form').requestSubmit()");
  await wait("document.querySelector('#capability-status').textContent==='已保存作品设置。'");
  await closeCapabilities();
  const enabledTools=[{serverId:server.id,toolName:'lookup'}];
  assert.deepEqual((await api(capabilities)).data,{skills:selectedSkills,tools:enabledTools,lengthMode:'long'});
  await openCapabilities();
  await evaluate("document.querySelector('#work-length-mode').value='short';document.querySelector('#work-capability-form').requestSubmit()");
  await wait("document.querySelector('#capability-status').textContent==='已保存作品设置。'");
  await closeCapabilities();
  assert.deepEqual((await api(capabilities)).data,{skills:selectedSkills,tools:enabledTools,lengthMode:'short'});
  pass('已有作品读回长篇，切换短篇后保留已授权的 Skill 和工具');
  const referenceOptions=await evaluate("document.querySelector('#pick-reference').click();Array.from(document.querySelector('#reference-select').options, option=>option.textContent)");
  assert.match(referenceOptions[0],/第 1 版/);
  await evaluate("document.querySelector('#reference-select').selectedIndex=0;document.querySelector('#reference-form button[value=attach]').click()");
  assert.match(await evaluate("document.querySelector('#reference-chip').textContent"),/第 1 版/);
  assert.equal(await evaluate("document.querySelector('#outline-version').value"),'3');
  await send('参考所引旧版，查一下旧城档案，只讨论');
  assert.equal(await evaluate("document.querySelector('#reference-chip').hidden"),true);
  assert.deepEqual(mcpCalls,[{name:'lookup',arguments:{q:'旧城'}}]);
  const lastReceipt="document.querySelector('#messages .message:last-child .turn-activity')";
  assert.match(await evaluate(`${lastReceipt}.textContent`),/已提供给模型.*第 1 版.*旧城服务 \/ lookup.*完成/);
  assert.equal((await api(`/works/${work.id}/outlines`)).data.length,3);
  await cdp('Page.reload',{},sessionId);
  await wait("document.body.dataset.ready==='true'");
  assert.match(await evaluate(`${lastReceipt}.textContent`),/旧城服务 \/ lookup/);
  const messageCount=(await api(base+'/messages')).data.length;
  for(const reference of [{kind:'OUTLINE',chapterId:null,version:99},{kind:'CHAPTER',chapterId:'another-work-chapter',version:1}]){
    const response=await fetch(origin+base+'/turns',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({
      operationId:crypto.randomUUID(),content:'讨论引用',displayedOutlineVersion:3,expectedMessageCount:messageCount,reference
    })});
    assert.equal(response.status,409);
  }
  assert.equal((await api(base+'/messages')).data.length,messageCount);
  await openCapabilities();
  await evaluate("document.querySelector('#available-tools input').checked=false;document.querySelector('#work-capability-form').requestSubmit()");
  await wait("document.querySelector('#capability-status').textContent==='已保存作品设置。'");
  await closeCapabilities();
  await send('先参考已采用稿，聊聊还有什么走向');
  assert.equal(await evaluate(lastReceipt),null);
  assert.equal(mcpCalls.length,1);
  pass('只读 MCP 逐作品启用，一次真实协议调用；引用原版本、不会改稿，下轮不携带引用');
  await send('回头修改第二幕，加入更自然的误会');
  assert.equal((await api(`/works/${work.id}/outlines/current`)).data.version,3);
  assert.equal((await api(`/works/${work.id}/outlines`)).data.length,4);
  pass('选择平台后仍可对话改稿，第三版正式稿保留，第四版待审');
  await evaluate("document.querySelector('#outline-version').value='1';document.querySelector('#outline-version').dispatchEvent(new Event('change'))");
  assert.match(await evaluate("document.querySelector('#outline-content').textContent"),/沿着记忆寻找/);
  const before=(await api(base+'/messages')).data.length;
  await send('这版可以，就采用这版');
  assert.equal((await api(base+'/messages')).data.length,before);
  assert.match(await evaluate("document.querySelector('#notice').textContent"),/当前审阅目标/);
  pass('旧版预览可查看；发送时绑定版本，过期依据在追加前拒绝');
  await evaluate("document.querySelector('#outline-version').value='4';document.querySelector('#outline-version').dispatchEvent(new Event('change'))");
  await cdp('Page.reload',{},sessionId);await wait("document.body.dataset.ready==='true'");
  assert.equal((await api(base+'/messages')).data.length,before);
  pass('刷新只读取已有对话和文稿，不重复调用模型');
  await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:960,deviceScaleFactor:1,mobile:false},sessionId);
  assert.equal(await evaluate("document.querySelector('#send-message').getBoundingClientRect().bottom<=innerHeight"),true,'多轮消息后发送按钮必须保持在屏幕内');
  assert.equal(await evaluate("document.querySelector('#message').getBoundingClientRect().top>=0"),true);
  pass('长对话在消息区域内部滚动，输入框和发送按钮始终可见');
  await evaluate("document.querySelector('#message-scroll').style.scrollBehavior='auto';document.querySelector('#message-scroll').scrollTop=document.querySelector('#message-scroll').scrollHeight");
  await delay(100);
  const screenshot=await cdp('Page.captureScreenshot',{format:'png'},sessionId);
  fs.writeFileSync(path.join(output,'dialogue-studio.png'),Buffer.from(screenshot.data,'base64'));
  await evaluate("document.querySelector('#chapter-tab').click()");
  assert.equal(await evaluate("document.querySelector('#chapter-view').hidden"),false);
  assert.match(await evaluate("document.querySelector('#chapter-view').textContent"),/MySQL/);
  await evaluate("document.querySelector('#outline-tab').click()");
  await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true},sessionId);
  assert.equal(await evaluate('document.documentElement.scrollWidth<=innerWidth'),true);
  const mobileGeometry=await evaluate(`({
    viewport: visualViewport.width,
    sendRight: document.querySelector('#send-message').getBoundingClientRect().right,
    referenceRight: document.querySelector('#pick-reference').getBoundingClientRect().right,
    capabilitiesRight: document.querySelector('#open-capabilities').getBoundingClientRect().right,
    settingsRight: document.querySelector('#model-settings').getBoundingClientRect().right
  })`);
  assert.ok(mobileGeometry.viewport>=389 && Object.entries(mobileGeometry).every(([key,value])=>key==='viewport'||value<=390),JSON.stringify(mobileGeometry));
  assert.equal(await evaluate("document.querySelector('#message').getBoundingClientRect().width>0"),true);
  assert.equal(await evaluate("document.querySelector('#document-panel').offsetWidth"),0);
  await evaluate("document.querySelector('#toggle-document').click()");
  assert.equal(await evaluate("getComputedStyle(document.querySelector('#document-panel')).display"),'flex');
  await evaluate("document.querySelector('#toggle-sidebar').click()");
  assert.equal(await evaluate("document.querySelector('#document-panel').inert"),true);
  await evaluate("document.querySelector('#file-search').value='找不到的文稿';document.querySelector('#file-search').dispatchEvent(new Event('input'))");
  assert.match(await evaluate("document.querySelector('#file-tree').textContent"),/没有匹配/);
  await evaluate("document.querySelector('#file-search').value='第 4 版';document.querySelector('#file-search').dispatchEvent(new Event('input'))");
  assert.equal(await evaluate("document.querySelectorAll('#file-tree button').length"),1);
  await evaluate("document.querySelector('#file-tree button').click()");
  assert.equal(await evaluate("document.querySelector('#outline-version').value"),'4');
  assert.equal(await evaluate("document.querySelector('#sidebar').offsetWidth"),0);
  assert.equal(await evaluate("document.querySelector('#document-panel').inert"),false);
  await evaluate("document.querySelector('#open-history').click()");
  assert.equal(await evaluate("document.activeElement.id"),'outline-version');
  await evaluate("document.querySelector('#toggle-document').click()");
  assert.equal(await evaluate("document.activeElement.id"),'message');
  assert.equal(await evaluate("Math.abs(document.querySelector('#message-scroll').scrollHeight-document.querySelector('#message-scroll').clientHeight-document.querySelector('#message-scroll').scrollTop)<2"),true);
  const mobile=await cdp('Page.captureScreenshot',{format:'png'},sessionId);
  fs.writeFileSync(path.join(output,'dialogue-mobile.png'),Buffer.from(mobile.data,'base64'));
  pass('手机端可打开文稿、筛选大纲、查看历史版本并返回输入框');
  pass('旧模式正文标签说明MySQL入口；窄屏对话和文稿可切换且无横向溢出');
  await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:960,deviceScaleFactor:1,mobile:false},sessionId);
  const selectOutline=version=>evaluate(`document.querySelector('#outline-version').value='${version}';document.querySelector('#outline-version').dispatchEvent(new Event('change'))`);
  const adoptOutline="document.querySelector('#adopt-outline')";
  await selectOutline(1);
  assert.equal(await evaluate(`${adoptOutline}.hidden`),true);
  await selectOutline(3);
  assert.equal(await evaluate(`${adoptOutline}.hidden`),true);
  await selectOutline(4);
  assert.equal(await evaluate(`${adoptOutline}.hidden`),false);
  const adoptPath=`/works/${work.id}/outlines/4/accept`;
  // This request races another tab accepting the same outline.
  const externalOutlineAdopt=new Promise((resolve,reject)=>{
    intercept=async(event,session)=>{
      try {
        assert.equal(event.request.method,'POST');
        assert.equal((await api(adoptPath,'POST')).data.version,4);
        await cdp('Fetch.continueRequest',{requestId:event.requestId},session);
        resolve();
      } catch(error) { reject(error); }
    };
  });
  await cdp('Fetch.enable',{patterns:[{urlPattern:origin+adoptPath,requestStage:'Request'}]},sessionId);
  await evaluate(`${adoptOutline}.click()`);
  await externalOutlineAdopt;
  await wait("document.body.dataset.busy==='false'");
  await cdp('Fetch.disable',{},sessionId);intercept=null;
  assert.match(await evaluate("document.querySelector('#outline-adopt-feedback').textContent"),/只有待审大纲可以采用.*已刷新大纲/);
  assert.match(await evaluate("document.querySelector('#outline-status').textContent"),/第 4 版 · 已采用/);
  assert.equal(await evaluate(`${adoptOutline}.hidden`),true);
  assert.equal((await api(base+'/messages')).data.length,before);
  pass('文件模式可提交当前待审大纲，其他窗口先采用时显示冲突并刷新正式版');
  await evaluate("document.querySelector('#new-conversation').click()");
  await wait("document.body.dataset.busy==='false' && document.querySelectorAll('.conversation-item').length===2");
  assert.equal((await api(`/works/${work.id}/conversations`)).data.length,2);
  assert.equal(await evaluate("document.querySelector('#messages').children.length"),0);
  await evaluate(`document.querySelector('[data-conversation="${conversation.id}"]').click()`);
  await wait("document.body.dataset.busy==='false' && document.querySelector('#messages').children.length>0");
  pass('侧栏新建和切换对话，作品大纲共享、消息独立');
  await evaluate("document.querySelector('#new-story').click()");
  assert.equal(await evaluate("document.querySelector('#message').disabled"),false);
  assert.equal((await api('/works')).data.length,1);
  pass('新的创作直接进入空白对话，发出第一条消息前不创建空作品');
  await evaluate("document.querySelector('#model-settings').click()");
  await wait("document.querySelector('#model-dialog').open && !document.querySelector('#model-apply').disabled");
  assert.equal(await evaluate("document.querySelector('#model-key').value"),'');
  const modelBefore=(await api('/api/model-settings')).data;
  const messageCountBeforeSettings=(await api(base+'/messages')).data.length;
  await evaluate(`document.querySelector('#model-label').value='中转站测试';document.querySelector('#model-endpoint').value='http://127.0.0.1:1/v1/chat/completions';document.querySelector('#model-endpoint').dispatchEvent(new Event('input'));document.querySelector('#model-id').value='relay-gemini';document.querySelector('#model-key').value='browser-placeholder-key';document.querySelector('#model-form').requestSubmit()`);
  await wait("document.querySelector('#model-error').textContent.startsWith('已保存')");
  const modelAfter=(await api('/api/model-settings')).data;
  assert.equal(modelAfter.revision,modelBefore.revision+1);
  assert.equal(modelAfter.profile.model,'relay-gemini');
  assert.equal(modelAfter.profile.thinking,'OMIT');
  assert.equal(modelAfter.keyConfigured,true);
  assert.equal(JSON.stringify(modelAfter).includes('browser-placeholder-key'),false);
  assert.equal(await evaluate("document.querySelector('#model-key').value"),'');
  assert.match(await evaluate("document.querySelector('#model-quick-select option:checked').textContent"),/relay-gemini/);
  assert.equal((await api(base+'/messages')).data.length,messageCountBeforeSettings);
  pass('页面可修改模型、地址与密钥；切换不新增作者消息，密钥不回显');
  await evaluate("document.querySelector('#model-cancel').click()");
  await evaluate("document.querySelector('#model-settings').click()");
  await wait("document.querySelector('#model-dialog').open && !document.querySelector('#model-apply').disabled");
  assert.equal(await evaluate("document.querySelector('#model-key').value"),'');
  assert.equal(await evaluate("document.querySelector('#model-id').value"),'relay-gemini');
  await evaluate("document.querySelector('#model-dialog details').open=true");
  const settingsShot=await cdp('Page.captureScreenshot',{format:'png'},sessionId);
  fs.writeFileSync(path.join(output,'model-settings.png'),Buffer.from(settingsShot.data,'base64'));
  await evaluate("document.querySelector('#model-cancel').click()");
  pass('再次打开模型设置只读取脱敏配置，取消不修改模型');
  await api(capabilities,'PUT',{skills:selectedSkills,tools:enabledTools,lengthMode:'long'});
  const second=(await api('/works','POST',{idea:'独立虚构作品'})).data;
  assert.deepEqual((await api(`/works/${second.id}/capabilities`)).data,{skills:[],tools:[],lengthMode:'short'});
  pass('登记库可跨作品选择，授权不会继承到另一部作品');
  assert.deepEqual(errors,[]);
  fs.writeFileSync(path.join(output,'spring-browser-verification.json'),JSON.stringify({status:'PASS',
    backend:'actual Spring, isolated temporary data, random loopback port',mock_api:false,scenarios:results.length,results,
    browser_runtime_errors:errors,real_model_calls:0,model_ports:'fixed test doubles'},null,2));
  await cdp('Browser.close').catch(()=>{});
} finally {if(socket)socket.close();browser.kill();mcp.close();}
