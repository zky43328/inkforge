/* Credentials go only to our backend, never to browser storage or provider APIs. */
(() => {
  'use strict';
  const $=id=>document.getElementById(id);
  const button=$('model-settings'),dialog=$('model-dialog'),quick=$('model-quick-select');
  let catalog=null,editing=null,original=null,saving=false,dirty=false;
  const fields=['model-label','model-endpoint','model-id','model-key','model-key-env','model-timeout','model-json','model-thinking','model-token','model-tools'];
  async function api(path='',method='GET',body) {
    const response=await fetch('/api/model-settings/profiles'+path,{method,cache:'no-store',
      headers:body?{'Content-Type':'application/json'}:{},body:body?JSON.stringify(body):undefined});
    const data=await response.json();
    if(!response.ok)throw new Error(data.message || '操作未完成，请重新打开模型设置检查当前状态。');
    return data;
  }
  function status(text){$('model-switch-status').textContent=text;$('model-switch-status').hidden=!text;}
  function active(){return catalog?.profiles.find(p=>p.id===catalog.activeProfileId);}
  function label(p){return p.settings.profile.label+' · '+p.settings.profile.model;}
  function renderCatalog() {
    quick.replaceChildren();$('model-preset').replaceChildren();
    for(const p of catalog.profiles){
      quick.add(new Option(label(p),p.id));
      $('model-preset').add(new Option((p.id===catalog.activeProfileId?'当前 · ':'')+label(p),p.id));
    }
    quick.value=catalog.activeProfileId;quick.disabled=saving;
    button.textContent='模型设置';button.title='当前：'+label(active());
    if(editing===null){$('model-preset').add(new Option('新增配置（尚未保存）',''));$('model-preset').value='';}
    else $('model-preset').value=editing;
  }
  function fill(preset) {
    original=preset?.settings || null;editing=preset?.id || null;dirty=false;
    const p=original?.profile || {label:'',endpoint:'',model:'',requestTimeoutMillis:60000,jsonOutput:'JSON_OBJECT',thinking:'OMIT',tokenParameter:'MAX_TOKENS',toolCalling:true};
    $('model-label').value=p.label;$('model-endpoint').value=p.endpoint;$('model-id').value=p.model;
    $('model-key').value='';$('model-key-env').value=original?.apiKeyEnv || '';
    $('model-key').placeholder=original?.keyConfigured?'已配置；同一地址留空则保留':'填写临时密钥，或在高级选项指定环境变量';
    $('model-timeout').value=p.requestTimeoutMillis;$('model-json').value=p.jsonOutput;
    $('model-thinking').value=p.thinking;$('model-token').value=p.tokenParameter;$('model-tools').checked=p.toolCalling;
    renderCatalog();enabled(true);
  }
  function enabled(value){
    fields.forEach(id=>$(id).disabled=!value);
    for(const id of ['model-apply','model-new','model-preset'])$(id).disabled=!value;
    $('model-delete').disabled=!value || editing===null || editing===catalog?.activeProfileId;
    $('model-use').disabled=!value || editing===null || editing===catalog?.activeProfileId;
    quick.disabled=!value || !catalog;$('model-cancel').disabled=saving;
  }
  async function perform(action){
    if(saving)return;saving=true;enabled(false);$('model-error').textContent='正在处理…';
    try{await action();}
    catch(error){$('model-error').textContent=error.message;status(error.message);}
    finally{saving=false;enabled(true);$('model-key').value='';}
  }
  button.addEventListener('click',async()=>{
    if(saving)return;
    enabled(false);$('model-error').textContent='正在读取配置…';dialog.showModal();
    try{catalog=await api();if(!dialog.open)return;fill(active());$('model-error').textContent='';}
    catch(error){$('model-error').textContent=error.message;}
  });
  $('model-cancel').addEventListener('click',()=>{if(!saving)dialog.close();});
  dialog.addEventListener('cancel',event=>{if(saving)event.preventDefault();});
  dialog.addEventListener('close',()=>{$('model-key').value='';});
  $('model-new').addEventListener('click',()=>{fill(null);$('model-error').textContent='新增配置保存后，再点“切换到此模型”启用。';$('model-label').focus();});
  $('model-preset').addEventListener('change',()=>{fill(catalog.profiles.find(p=>p.id===$('model-preset').value));$('model-error').textContent='';});
  $('model-endpoint').addEventListener('input',()=>{
    if(original && $('model-endpoint').value.trim()!==original.profile.endpoint) {
      $('model-key').value='';$('model-key-env').value='';$('model-thinking').value='OMIT';
      $('model-key').placeholder='新地址需要重新填写密钥或指定环境变量';
    }
  });
  async function activate(id){
    catalog=await api('/'+encodeURIComponent(id)+'/activate','POST',{expectedRevision:catalog.revision});
    fill(catalog.profiles.find(p=>p.id===id));
    const message='已切换到 '+label(active())+'，之后发起的请求使用此配置。'+(active().settings.keyConfigured?'':'当前未检测到密钥；如接口需要，请先补充。');
    status(message);$('model-error').textContent=message;
  }
  quick.addEventListener('change',()=>perform(async()=>{const id=quick.value;try{await activate(id);}finally{quick.value=catalog.activeProfileId;}}));
  fields.forEach(id=>{for(const event of ['input','change'])$(id).addEventListener(event,()=>{dirty=true;});});
  $('model-use').addEventListener('click',()=>{
    if(dirty){$('model-error').textContent='请先保存修改，再切换到此模型。';return;}
    perform(()=>activate(editing));
  });
  $('model-delete').addEventListener('click',()=>perform(async()=>{
    catalog=await api('/'+encodeURIComponent(editing),'DELETE',{expectedRevision:catalog.revision});
    fill(active());$('model-error').textContent='已删除该配置。';
  }));
  $('model-form').addEventListener('submit',event=>{
    event.preventDefault();if(saving || !catalog)return;
    const request={expectedRevision:catalog.revision,profileId:editing,profile:{
      label:$('model-label').value.trim(),endpoint:$('model-endpoint').value.trim(),model:$('model-id').value.trim(),
      requestTimeoutMillis:Number($('model-timeout').value),jsonOutput:$('model-json').value,
      thinking:$('model-thinking').value,tokenParameter:$('model-token').value,toolCalling:$('model-tools').checked},
      apiKeyEnv:$('model-key-env').value.trim(),apiKey:$('model-key').value || null};
    perform(async()=>{
      const oldIds=new Set(catalog.profiles.map(p=>p.id));
      try{catalog=await api('','POST',request);}
      finally{request.apiKey=null;}
      const selected=editing?catalog.profiles.find(p=>p.id===editing):catalog.profiles.find(p=>!oldIds.has(p.id));
      fill(selected);
      $('model-error').textContent=editing===catalog.activeProfileId?'已保存，之后发起的请求使用更新后的配置。':'已保存。点“切换到此模型”启用，或关闭后从顶部列表切换。';
      status('当前模型：'+label(active()));
    });
  });
  if(!/^https?:$/.test(location.protocol)){button.disabled=true;return;}
  const refresh=()=>{if(saving || dialog.open)return;api().then(data=>{catalog=data;editing=data.activeProfileId;renderCatalog();}).catch(()=>{button.title='点击重新读取模型配置';});};
  window.addEventListener('focus',refresh);refresh();
})();
