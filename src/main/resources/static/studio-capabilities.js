(() => {
  'use strict';
  const $ = id => document.getElementById(id);
  const EMPTY = () => ({skills:[],tools:[],lengthMode:'short'});
  const stageLabels = {
    outline:'大纲',chapter:'章节',opening:'黄金前三章',hook:'钩子',style:'文风'
  };

  window.bindStudioCapabilities = function({api, getWork, getNewOptions, setNewOptions, getUnsavedOptions, clearUnsavedOptions}) {
    const dialog = $('capability-dialog');
    const tabs = Array.from(dialog.querySelectorAll('[data-capability-tab]'));
    const panels = {work:$('work-capability-form'),skills:$('custom-skill-form'),mcp:$('mcp-service-form')};
    let catalog={skills:[],servers:[]}, options=EMPTY(), target=null, busy=false, loaded=false;
    const status = text=>{$('capability-status').textContent=text;};
    const workPath = () => `/works/${encodeURIComponent(target.id)}/capabilities`;
    const skillLabel = skill => `${skill.id} · ${skill.version}`;
    const toolKey = grant => `${grant.serverId}/${grant.toolName}`;

    function selectTab(name) {
      status('');
      for (const tab of tabs) {
        const selected=tab.dataset.capabilityTab===name;
        tab.setAttribute('aria-pressed',String(selected));
        panels[tab.dataset.capabilityTab].hidden=!selected;
      }
    }
    function renderWork() {
      $('capability-work-name').textContent=target?target.idea:'用于即将新建的作品，发送首条消息时保存。';
      $('work-length-mode').value=options.lengthMode==='long'?'long':'short';
      const skillList=$('available-skills');
      const selectedSkills=new Set(options.skills);
      skillList.replaceChildren();
      for (const skill of catalog.skills) {
        const label=document.createElement('label');
        label.className='skill-option';
        const input=document.createElement('input');
        input.type='checkbox';input.value=skill.id;input.checked=selectedSkills.has(skill.id);
        const details=document.createElement('span');
        details.className='skill-option-details';
        const name=document.createElement('span');
        name.className='skill-option-name';name.textContent=skillLabel(skill);
        const tags=document.createElement('span');
        tags.className='skill-applies';
        const applies=Array.isArray(skill.applies)
          ? (skill.applies.length?skill.applies.map(stage=>stageLabels[stage] || stage):['通用'])
          : ['环节未标注'];
        for (const stage of applies) {
          const tag=document.createElement('span');
          tag.className='skill-stage-tag';tag.textContent=stage;tags.append(tag);
        }
        details.append(name,tags);label.append(input,details);skillList.append(label);
      }
      if (!skillList.firstChild) skillList.textContent='可在「我的 Skill」添加创作技能。';
      const available=$('available-tools');
      const enabled=new Set(options.tools.map(toolKey));
      available.replaceChildren();
      for (const server of catalog.servers) {
        for (const tool of server.tools) {
          const name=`${server.name} / ${tool.name}`;
          const grant={serverId:server.id,toolName:tool.name};
          const label=document.createElement('label');
          const input=document.createElement('input');
          input.type='checkbox';input.checked=enabled.has(toolKey(grant));
          input.value=JSON.stringify(grant);
          label.append(input,document.createTextNode(name));available.append(label);
        }
      }
      if (!available.firstChild) available.textContent='可在「MCP 服务」添加可供选择的只读工具。';
    }
    function renderCatalog(skillId='',serverId='') {
      renderWork();
      const skillList=$('custom-skill-list');
      skillList.replaceChildren(new Option('新增 Skill',''));
      for (const skill of catalog.skills.filter(item=>item.markdown)) skillList.add(new Option(skillLabel(skill),skill.id));
      skillList.value=skillId;
      const serverList=$('mcp-service-list');
      serverList.replaceChildren(new Option('新增 MCP 服务',''));
      for (const server of catalog.servers) serverList.add(new Option(server.name,server.id));
      serverList.value=serverId;
    }
    function editSkill() {
      const id=$('custom-skill-list').value;
      const skill=catalog.skills.find(item=>item.id===id);
      $('custom-skill-id').value=skill?.id || '';
      $('custom-skill-source').value=skill?.markdown || '';
      $('custom-skill-source').placeholder='---\nname: my-outline\ndescription: 短篇情绪编排\nmetadata:\n  version: "1"\n  applies: [outline]\n---\n\n正文中写下大纲的编排规则。';
      $('custom-skill-file').value='';
    }
    function editServer() {
      const server=catalog.servers.find(item=>item.id===$('mcp-service-list').value);
      $('mcp-service-name').value=server?.name || '';
      $('mcp-service-endpoint').value=server?.endpoint || '';
      showTools(server);
    }
    function showTools(server) {
      $('mcp-tool-preview').textContent=server?
        server.tools.length?`可选只读工具 · ${server.tools.map(tool=>tool.name).join('、')}`:'已连接，服务未声明只读工具。':'';
    }
    const serverInput = () => ({
      id:$('mcp-service-list').value || null,
      name:$('mcp-service-name').value.trim(),endpoint:$('mcp-service-endpoint').value.trim()
    });
    function setBusy(active) {
      busy=active;
      dialog.querySelectorAll('input,select,textarea,button').forEach(control=>{
        control.disabled=active || (!loaded && control.id!=='close-capabilities');
      });
      $('custom-skill-id').readOnly=!!$('custom-skill-list').value;
    }
    async function perform(action, pendingText='正在保存…') {
      if (busy) return;
      setBusy(true);status(pendingText);
      try { await action(); }
      catch (error) { status(error.message || '操作未完成，请重试。'); }
      finally { setBusy(false); }
    }

    $('open-capabilities').addEventListener('click',()=>{
      target=getWork();
      loaded=false;
      options=EMPTY();catalog={skills:[],servers:[]};
      selectTab('work');renderCatalog();editSkill();editServer();
      dialog.showModal();
      perform(async()=>{
        [catalog,options]=await Promise.all([
          api('/api/studio/capabilities'),
          target?(getUnsavedOptions(target.id) ?? api(workPath())):getNewOptions()
        ]);
        loaded=true;renderCatalog();status('');
      },'正在读取能力配置…');
    });
    $('close-capabilities').addEventListener('click',()=>dialog.close());
    dialog.addEventListener('cancel',event=>{if(busy)event.preventDefault();});
    tabs.forEach(tab=>tab.addEventListener('click',()=>selectTab(tab.dataset.capabilityTab)));
    $('custom-skill-list').addEventListener('change',()=>{editSkill();setBusy(false);status('');});
    $('mcp-service-list').addEventListener('change',()=>{editServer();status('');});
    $('custom-skill-file').addEventListener('change',async()=>{
      const file=$('custom-skill-file').files[0];
      if(!file)return;
      if(file.size>65536){status('SKILL.md 不能超过 64 KiB。');return;}
      const markdown=await file.text();
      $('custom-skill-source').value=markdown;
      if(!$('custom-skill-id').readOnly && !$('custom-skill-id').value){
        $('custom-skill-id').value=/^name:\s*([a-z0-9]+(?:-[a-z0-9]+)*)\s*$/m.exec(markdown)?.[1] || '';
      }
      status('已读取文件，可以检查后保存。');
    });
    panels.work.addEventListener('submit',event=>{
      event.preventDefault();
      const tools=Array.from($('available-tools').querySelectorAll('input:checked'),input=>JSON.parse(input.value));
      if(tools.length>8){status('一个作品最多可启用 8 个只读工具。');return;}
      const skills=Array.from($('available-skills').querySelectorAll('input:checked'),input=>input.value);
      const updated={skills,tools,lengthMode:$('work-length-mode').value};
      perform(async()=>{
        if(target) {
          options=await api(workPath(),'PUT',updated);
          clearUnsavedOptions(target.id);
        }
        else { setNewOptions(updated);options=updated; }
        status('已保存作品设置。');
      });
    });
    panels.skills.addEventListener('submit',event=>{
      event.preventDefault();
      const id=$('custom-skill-id').value.trim();
      const markdown=$('custom-skill-source').value;
      const serverId=$('mcp-service-list').value;
      perform(async()=>{
        catalog=await api('/api/studio/skills','PUT',{id,markdown});
        renderCatalog(id,serverId);editSkill();
        status('Skill 已保存，可以在「作品设置」中启用。');
      });
    });
    $('probe-mcp').addEventListener('click',()=>{
      if(!panels.mcp.reportValidity())return;
      perform(async()=>{
        showTools(await api('/api/studio/mcp/probe','POST',serverInput()));
        status('已连接，已读取工具列表。');
      },'正在连接 MCP 服务…');
    });
    panels.mcp.addEventListener('submit',event=>{
      event.preventDefault();
      const input=serverInput(), skillId=$('custom-skill-list').value;
      perform(async()=>{
        catalog=await api('/api/studio/mcp','PUT',input);
        if(target) options=await api(workPath());
        const selected=catalog.servers.find(item=>input.id?item.id===input.id:item.name===input.name && item.endpoint===input.endpoint);
        renderCatalog(skillId,selected?.id);editServer();
        status('服务已保存，可以在「作品设置」中逐项启用工具。');
      });
    });
  };
})();
