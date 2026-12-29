import {spawn} from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';
import {setTimeout as delay} from 'node:timers/promises';

const [origin,output]=process.argv.slice(2);
fs.mkdirSync(output,{recursive:true});
const chrome=path.join(process.env.ProgramFiles,'Google','Chrome','Application','chrome.exe');
assert.ok(fs.existsSync(chrome),'Chrome is required for this explicit MySQL browser acceptance.');
const profile=path.join(output,'chrome-'+Date.now());
const browser=spawn(chrome,['--headless=new','--no-first-run','--no-default-browser-check','--disable-background-networking',
  '--remote-debugging-port=0','--remote-allow-origins=*','--user-data-dir='+profile,'about:blank'],{windowsHide:true,stdio:'ignore'});
let socket;
const turns=[];
try{
  const active=path.join(profile,'DevToolsActivePort');
  for(let i=0;i<150&&!fs.existsSync(active);i++)await delay(50);
  const [port,url]=fs.readFileSync(active,'utf8').trim().split(/\r?\n/);
  socket=new WebSocket(`ws://127.0.0.1:${port}${url}`);
  await new Promise((resolve,reject)=>{socket.onopen=resolve;socket.onerror=reject;});
  let serial=0, onAdoptRequest;const pending=new Map(),errors=[];
  socket.onmessage=({data})=>{const message=JSON.parse(data);
    if(message.method==='Runtime.exceptionThrown')errors.push(message.params.exceptionDetails.text);
    if(message.method==='Fetch.requestPaused' && onAdoptRequest)onAdoptRequest(message.params);
    if(message.id){const listener=pending.get(message.id);pending.delete(message.id);message.error?listener.reject(new Error(JSON.stringify(message.error))):listener.resolve(message.result);}
  };
  const cdp=(method,params={},sessionId)=>new Promise((resolve,reject)=>{const id=++serial;pending.set(id,{resolve,reject});socket.send(JSON.stringify({id,method,params,sessionId}));});
  const {targetId}=await cdp('Target.createTarget',{url:'about:blank'});
  const {sessionId}=await cdp('Target.attachToTarget',{targetId,flatten:true});
  await cdp('Runtime.enable',{},sessionId);await cdp('Page.enable',{},sessionId);
  const evaluate=async expression=>{const r=await cdp('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true},sessionId);assert.equal(r.exceptionDetails,undefined,JSON.stringify(r.exceptionDetails));return r.result.value;};
  const wait=async expression=>{for(let i=0;i<200;i++){if(await evaluate(`Boolean(document.body && (${expression}))`))return;await delay(40);}throw new Error('Browser timed out: '+expression+' '+await evaluate('document.body.innerText'));};
  const send=async text=>{
    await evaluate(`document.querySelector('#message').value=${JSON.stringify(text)};document.querySelector('#message').dispatchEvent(new Event('input'));document.querySelector('#message-form').requestSubmit()`);
    await wait("document.body.dataset.busy==='false' && document.querySelector('#recovery').hidden");
    assert.equal(await evaluate("document.querySelector('#notice').textContent"),'');
    turns.push({author:text,reply:await evaluate("document.querySelector('#messages').lastElementChild.textContent")});
  };
  await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:960,deviceScaleFactor:1,mobile:false},sessionId);
  await cdp('Page.navigate',{url:`${origin}/studio.html?host=codex`},sessionId);
  await wait("document.body.dataset.ready==='true'");
  assert.equal(await evaluate("new URL(location.href).searchParams.get('host')"),null);
  assert.equal(await evaluate("!document.querySelector('#message-form').hidden && !document.querySelector('#model-settings').hidden && !document.querySelector('#message').disabled"),true);
  await send('一个邮递员收到来自未来的信');
  assert.match(await evaluate("document.querySelector('#messages').textContent"),/他们在哪里重逢/);
  await send('在码头重逢，写两章，请给我大纲');
  assert.match(await evaluate("document.querySelector('#outline-content').textContent"),/码头/);
  await send('把重逢改在车站');
  assert.match(turns.at(-1).reply,/码头改为车站/);
  assert.match(turns.at(-1).reply,/第 2 版待审/);
  assert.match(await evaluate("document.querySelector('#outline-content').textContent"),/车站/);
  const outlineMessages=await evaluate("document.querySelector('#messages').children.length");
  assert.equal(await evaluate("document.querySelector('#adopt-outline').hidden"),false);
  assert.equal(await evaluate("document.querySelector('#adopt-outline').click();document.querySelector('#adopt-outline').disabled"),true);
  await wait("document.body.dataset.busy==='false'");
  assert.match(await evaluate("document.querySelector('#outline-adopt-feedback').textContent"),/已采用第 2 版大纲.*知乎盐选/);
  assert.equal(await evaluate("document.querySelector('#adopt-outline').hidden"),true);
  assert.equal(await evaluate("document.querySelector('#messages').children.length"),outlineMessages);
  assert.equal(await evaluate("document.querySelector('#stage').textContent"),'确认平台');
  assert.match(await evaluate("document.querySelector('#outline-status').textContent"),/已采用/);
  await send('知乎女频');
  assert.match(await evaluate("document.querySelector('#platform-status').textContent"),/女频/);
  await send('开始写第一章');
  await wait("document.querySelector('#chapter-version').options.length===1 && !document.querySelector('#chapter-view').hidden");
  assert.match(await evaluate("document.querySelector('#chapter-content').textContent"),/第1次完整正文/);
  const work=await evaluate("new URL(location.href).searchParams.get('workId')");
  const manuscriptUrl=`${origin}/works/${work}/manuscript`;
  assert.equal((await fetch(`${manuscriptUrl}?revision=1&format=md`)).status,409);
  assert.equal((await fetch(`${manuscriptUrl}?revision=1&format=pdf`)).status,400);
  assert.match(await evaluate("document.querySelector('#plot-summary').textContent"),/0 \/ 3/);
  assert.match(await evaluate("document.querySelector('#check-list').textContent"),/发现信封上的日期/);
  await send('修改开场');
  assert.equal(await evaluate("document.querySelector('#chapter-version').options.length"),2);
  assert.match(await evaluate("document.querySelector('#chapter-status').textContent"),/待审阅/);
  const selectChapterVersion=version=>evaluate(`document.querySelector('#chapter-version').value='${version}';document.querySelector('#chapter-version').dispatchEvent(new Event('change'))`);
  const adoptButton="document.querySelector('#adopt-chapter')";
  const adoptedFeedback="document.querySelector('#chapter-adopt-feedback')";
  const clickAdopt=()=>evaluate(`${adoptButton}.click();${adoptButton}.click();${adoptButton}.disabled`);
  await selectChapterVersion(1);
  assert.equal(await evaluate(`${adoptButton}.hidden`),true);
  await selectChapterVersion(2);
  assert.equal(await evaluate(`${adoptButton}.hidden`),false);
  const messagesBeforeAdopt=await evaluate("document.querySelector('#messages').children.length");
  assert.equal(await clickAdopt(),true);
  await wait("document.body.dataset.busy==='false'");
  assert.equal(await evaluate("document.querySelector('#messages').children.length"),messagesBeforeAdopt+2);
  assert.match(await evaluate(`${adoptedFeedback}.textContent`),/已采用第 1 章第 2 版/);
  assert.match(await evaluate("document.querySelector('#messages').lastElementChild.textContent"),/已采用第 1 章第 2 版/);
  assert.equal(await evaluate(`${adoptButton}.hidden`),true);
  assert.match(await evaluate("document.querySelector('#chapter-status').textContent"),/当前采用稿/);
  assert.equal(await evaluate("document.querySelector('#manuscript-tab').hidden"),false);
  assert.match(await evaluate("document.querySelector('#plot-summary').textContent"),/1 \/ 3/);
  assert.doesNotMatch(await evaluate("document.querySelector('#check-list').textContent"),/发现信封上的日期/);
  const attachFirstChapterVersion=async()=>{
    await evaluate(`(()=>{
      document.querySelector('#pick-reference').click();
      const select=document.querySelector('#reference-select');
      select.selectedIndex=Array.from(select.options).findIndex(option=>option.textContent.startsWith('第 1 章 · 第 1 版'));
      document.querySelector('#reference-form button[value=attach]').click();
    })()`);
    assert.match(await evaluate("document.querySelector('#reference-chip').textContent"),/第 1 章 · 第 1 版/);
    assert.equal(await evaluate("document.querySelector('#chapter-version').value"),'2');
  };
  await attachFirstChapterVersion();
  await send('只聊引用版本的开场');
  assert.match(turns.at(-1).reply,/所引用的是第一版/);
  assert.equal(await evaluate("document.querySelector('#chapter-version').options.length"),2);
  await attachFirstChapterVersion();
  await send('续写下一章');
  assert.match(turns.at(-1).reply,/已提供给模型.*第 1 章 · 第 1 版/);
  assert.match(turns.at(-1).reply,/第 2 章 · 第 1 版待审稿/);
  assert.equal(await evaluate("document.querySelector('#chapter-id').options.length"),2);
  await evaluate("document.querySelector('#file-search').value='第 1 章';document.querySelector('#file-search').dispatchEvent(new Event('input'))");
  assert.equal(await evaluate("document.querySelectorAll('#file-tree button').length"),1);
  await evaluate("document.querySelector('#file-tree button').click()");
  assert.match(await evaluate("document.querySelector('#chapter-status').textContent"),/第 1 章第 2 版/);
  await evaluate("document.querySelector('#file-search').value='';document.querySelector('#file-search').dispatchEvent(new Event('input'));document.querySelector('#open-export').click()");
  assert.match(await evaluate("document.querySelector('#manuscript-warning').textContent"),/待审稿/);
  assert.doesNotMatch(await evaluate("document.querySelector('#manuscript-content').textContent"),/第3次/);
  await evaluate("Array.from(document.querySelectorAll('#file-tree button')).find(button=>button.title.startsWith('第 2 章')).click()");
  assert.match(await evaluate("document.querySelector('#chapter-status').textContent"),/第 2 章第 1 版/);
  const secondAdopt=await evaluate(`({
    conversationId:new URL(location.href).searchParams.get('conversationId'),
    chapterId:document.querySelector('#chapter-id').value,
    version:Number(document.querySelector('#chapter-version').value)
  })`);
  const adoptUrl=`${origin}/works/${work}/chapters/adopt`;
  // Adopt the draft externally after the browser clicks, before its request reaches Spring.
  const externalAdoption=new Promise((resolve,reject)=>{
    onAdoptRequest=async({requestId,request})=>{
      try {
        assert.deepEqual(JSON.parse(request.postData),secondAdopt);
        const response=await fetch(adoptUrl,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(secondAdopt)});
        assert.equal(response.status,200,await response.text());
        resolve();
      } catch(error) { reject(error); }
      finally { await cdp('Fetch.continueRequest',{requestId},sessionId); }
    };
  });
  await cdp('Fetch.enable',{patterns:[{urlPattern:adoptUrl,requestStage:'Request'}]},sessionId);
  assert.equal(await clickAdopt(),true);
  await externalAdoption;
  await wait("document.body.dataset.busy==='false'");
  await cdp('Fetch.disable',{},sessionId);
  assert.match(await evaluate(`${adoptedFeedback}.textContent`),/没有可采用的当前待审稿.*已刷新正文/);
  assert.match(await evaluate("document.querySelector('#chapter-status').textContent"),/当前采用稿/);
  assert.equal(await evaluate(`${adoptButton}.hidden`),true);
  await evaluate("document.querySelector('#outline-tab').click();document.querySelector('#plot-progress').open=true");
  assert.match(await evaluate("document.querySelector('#plot-summary').textContent"),/2 \/ 3/);
  assert.match(await evaluate("document.querySelector('#plot-list li:nth-child(2)').textContent"),/待写或核对/);
  assert.equal(await evaluate("document.querySelectorAll('#plot-list button').length"),2);
  await evaluate("document.querySelector('#plot-list button').click()");
  assert.match(await evaluate("document.querySelector('#chapter-status').textContent"),/第 1 章第 2 版/);
  await send('查看正式全文');
  assert.equal(await evaluate("document.querySelector('#manuscript-view').hidden"),false);
  const manuscript=await evaluate("document.querySelector('#manuscript-content').textContent");
  assert.match(manuscript,/第2次.*第3次/);
  assert.doesNotMatch(manuscript,/第1次/);
  await cdp('Browser.setDownloadBehavior',{behavior:'allow',downloadPath:output});
  for(const format of ['md','txt']) {
    const filename=path.join(output,`一个邮递员收到来自未来的信-正式全文-r5.${format}`);
    const start=Date.now();
    await evaluate(`document.querySelector('#export-${format}').click()`);
    for(let i=0;i<120;i++) {
      if(fs.existsSync(filename) && fs.statSync(filename).mtimeMs>=start-100)break;
      await delay(50);
    }
    const data=fs.readFileSync(filename,'utf8');
    assert.match(data,/第2次[\s\S]*第3次/);
    assert.doesNotMatch(data,/第1次/);
    assert.equal(data.startsWith('# '),format==='md');
  }
  await cdp('Page.reload',{},sessionId);
  await wait("document.body.dataset.ready==='true' && !document.querySelector('#manuscript-tab').hidden");
  await evaluate("document.querySelector('#manuscript-tab').click()");
  assert.equal(await evaluate("document.querySelector('#manuscript-content').textContent"),manuscript);
  await evaluate("document.querySelector('#chapter-tab').click()");
  await evaluate("document.querySelector('#chapter-id').selectedIndex=0;document.querySelector('#chapter-id').dispatchEvent(new Event('change'));document.querySelector('#chapter-version').value='1';document.querySelector('#chapter-version').dispatchEvent(new Event('change'))");
  assert.match(await evaluate("document.querySelector('#chapter-status').textContent"),/历史稿/);
  await send('恢复第一版');
  // The restored draft is the first chapter, even though a second chapter also exists.
  assert.equal(await evaluate("document.querySelector('#chapter-id').selectedIndex"),0,'Restoring a historical chapter should show its new draft');
  assert.equal(await evaluate("document.querySelector('#chapter-version').options.length"),3);
  assert.match(await evaluate("document.querySelector('#chapter-status').textContent"),/待审阅/);
  assert.match(await evaluate("document.querySelector('#chapter-content').textContent"),/第1次完整正文/);
  assert.equal((await fetch(`${manuscriptUrl}?revision=5&format=md`)).status,409);
  const afterRestore=await (await fetch(`${manuscriptUrl}?revision=6&format=txt`)).text();
  assert.match(afterRestore,/第2次[\s\S]*第3次/);
  assert.doesNotMatch(afterRestore,/第1次/);
  const chapterId=await evaluate("document.querySelector('#chapter-id').value");
  const post=async(route,body)=>fetch(origin+route,{
    method:'POST',headers:body===undefined?{}:{'Content-Type':'application/json'},
    body:body===undefined?undefined:JSON.stringify(body)
  });
  const other=await (await post('/works',{idea:'隔离作品，用于排除跨作品引用'})).json();
  const otherChat=await (await post(`/works/${other.id}/conversations`)).json();
  const otherBase=`/works/${other.id}/conversations/${otherChat.id}`;
  const foreign=await post(otherBase+'/turns',{
    operationId:crypto.randomUUID(),content:'聊聊这个版本',expectedMessageCount:0,displayedOutlineVersion:null,
    reference:{kind:'CHAPTER',chapterId,version:1}
  });
  assert.equal(foreign.status,409);
  assert.deepEqual(await (await fetch(origin+otherBase+'/messages')).json(),[]);
  assert.deepEqual(errors,[]);
  await evaluate("document.querySelector('#outline-tab').click();document.querySelector('#plot-progress').open=true");
  assert.match(await evaluate("document.querySelector('#plot-summary').textContent"),/2 \/ 3/);
  assert.match(await evaluate("document.querySelector('#plot-list button').textContent"),/第 2 版/);
  const screenshot=await cdp('Page.captureScreenshot',{format:'png'},sessionId);
  fs.writeFileSync(path.join(output,'chapter-workflow.png'),Buffer.from(screenshot.data,'base64'));
  fs.writeFileSync(path.join(output,'acceptance.json'),JSON.stringify({mode:'SCRIPTED_OFFLINE_MODEL',paidCalls:0,workId:work,turns,passed:true,downloadFormats:['md','txt'],browserErrors:errors},null,2));
  console.log('PASS Chrome: outline adoption and platform selection, pending chapter adoption, stale adoption refresh, manuscript downloads, reload, restore, plot links and draft checks.');
}finally{if(socket)socket.close();browser.kill();}
