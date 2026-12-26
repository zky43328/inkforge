// Opt-in acceptance against a temporary Spring test backend. Explicit options only; no model calls.
import fs from 'node:fs';
import path from 'node:path';
import {spawn} from 'node:child_process';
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
const {data:work} = await api('/works','POST',{idea:'浏览器验收：邮递员寻找失散亲人'});
const {data:conversation} = await api(`/works/${work.id}/conversations`,'POST');
const base = `/works/${work.id}/conversations/${conversation.id}`;
await api(base+'/messages','POST',{content:'大纲测试夹具，温暖重逢结局。'});
await api(`/works/${work.id}/outlines`,'POST',{content:'第一幕来信，第二幕寻找，第三幕重逢。',sourceMessageIndex:0});
const {response:accepted} = await api(`/works/${work.id}/outlines/1/accept`,'POST');
assert.match(accepted.headers.get('Link'), /publication-setup/);
const resource = await fetch(origin+'/publication-setup.js');
assert.ok(resource.ok); assert.match(resource.headers.get('Content-Type'), /javascript/);
const chrome = process.env.PROGRAMFILES ? path.join(process.env.PROGRAMFILES,'Google/Chrome/Application/chrome.exe') : '';
assert.ok(fs.existsSync(chrome),'This opt-in test requires Chrome and Node on Windows.');
const userData = path.join(output,'chrome-profile-'+Date.now());
const browser = spawn(chrome,['--headless=new','--no-first-run','--no-default-browser-check',
  '--disable-background-networking','--remote-debugging-port=0','--remote-allow-origins=*',
  '--user-data-dir='+userData,'about:blank'],{windowsHide:true,stdio:'ignore'});
let socket;
try {
  const active = path.join(userData,'DevToolsActivePort');
  for(let i=0;i<150&&!fs.existsSync(active);i++)await delay(50);
  const [debugPort,wsPath] = fs.readFileSync(active,'utf8').trim().split(/\r?\n/);
  socket = new WebSocket(`ws://127.0.0.1:${debugPort}${wsPath}`);
  await new Promise((resolve,reject)=>{socket.onopen=resolve;socket.onerror=reject;});
  let serial=0; const waiting=new Map(), errors=[];
  socket.onmessage=({data})=>{
    const message=JSON.parse(data);
    if(message.method==='Runtime.exceptionThrown')errors.push(message.params.exceptionDetails.text);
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
  const wait=async expression=>{for(let i=0;i<160;i++){if(await evaluate(expression))return;await delay(30);}throw new Error('Timeout '+expression+' '+await evaluate('document.body.innerText'));};
  const page=origin+`/publication-setup.html?workId=${work.id}&conversationId=${conversation.id}`;
  await cdp('Page.navigate',{url:page},sessionId);
  await wait("document.body.dataset.ready === 'true'");
  assert.equal(await evaluate("document.querySelectorAll('[data-profile]').length"),3);
  assert.equal(await evaluate("document.querySelector('#choice-text').disabled"),false);
  console.log('PASS actual Spring serves page, script and all three platform choices');
  await evaluate("document.querySelector('[data-profile=zhihu_yanxuan_female]').click()");
  await wait("document.body.dataset.busy === 'false' && document.querySelector('#selected').textContent.includes('女频')");
  const {data:history}=await api(base+'/publication-selections');
  assert.equal(history.length,1);assert.equal(history[0].profileId,'zhihu_yanxuan_female');
  assert.equal((await api(base+'/messages')).data.length,1);
  console.log('PASS clicking female profile persists one selection with no fake user message');
  await evaluate("document.querySelector('#prepare').click()");
  await wait("document.body.dataset.busy === 'false' && !document.querySelector('#preview').hidden");
  assert.match(await evaluate("document.querySelector('#preview').textContent"),/尚未生成/);
  const {data:context}=await api(base+'/writing-context');
  assert.equal(context.stage,'PREPARED');assert.equal(context.outline.version,1);
  assert.equal(context.skill.resources.length,2);assert.equal(context.skill.skillId,'zhihu-yanxuan-female');
  console.log('PASS preview assembles the actual accepted outline and unique complete Skill');
  await cdp('Emulation.setDeviceMetricsOverride',{width:1100,height:1000,deviceScaleFactor:1,mobile:false},sessionId);
  const screenshot=await cdp('Page.captureScreenshot',{format:'png',captureBeyondViewport:true},sessionId);
  fs.writeFileSync(path.join(output,'spring-page-preview.png'),Buffer.from(screenshot.data,'base64'));
  await evaluate("document.querySelector('[data-profile=zhihu_yanxuan_male]').click()");
  await wait("document.body.dataset.busy === 'false' && document.querySelector('#selected').textContent.includes('男频')");
  assert.equal((await api(base+'/publication-selections')).data.length,2);
  assert.deepEqual(errors,[]);
  console.log('PASS switching platform updates the work setting; no browser runtime exceptions');
  fs.writeFileSync(path.join(output,'spring-browser-verification.json'),JSON.stringify({status:'PASS',
    backend:'actual Spring Boot, temporary storage and random loopback port',mock_api:false,
    scenarios:4,selection_revisions:2,browser_runtime_errors:errors,model_client_is_unused:true},null,2));
  await cdp('Browser.close').catch(()=>{});
} finally {if(socket)socket.close();browser.kill();}
