/* A small, independent L11 page. No model credentials or internal prompts belong here. */
(() => {
  'use strict';
  const $ = id => document.getElementById(id);
  const params = new URLSearchParams(location.search);
  const work = params.get('workId'), conversation = params.get('conversationId');
  const valid = id => typeof id === 'string' && /^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$/.test(id);
  const isBackendPage = location.protocol === 'http:' || location.protocol === 'https:';
  const hasIdentifiers = valid(work) && valid(conversation);
  const hasContext = isBackendPage && hasIdentifiers;
  const studioUrl = new URL('./studio.html', isBackendPage ? location.href : 'http://localhost:8080/');
  if (hasIdentifiers) { studioUrl.searchParams.set('workId', work); studioUrl.searchParams.set('conversationId', conversation); }
  $('back-studio').href = studioUrl.href;
  const base = `/works/${encodeURIComponent(work)}/conversations/${encodeURIComponent(conversation)}`;
  const storageKey = `shinian.publication.pending:${work}:${conversation}`;
  let setup = null, busy = false, pending = null, resendAvailable = false;
  try { const raw = hasContext ? sessionStorage.getItem(storageKey) : null; if (raw) pending = JSON.parse(raw); }
  catch { $('feedback').textContent = '无法恢复上次选择记录。请核查当前平台设置后再操作。'; }

  async function api(url, method = 'GET', body) {
    if (!isBackendPage) throw new Error('请通过运行中的后端链接打开页面。');
    const response = await fetch(url, {method, cache: 'no-store',
      headers: body === undefined ? {} : {'Content-Type': 'application/json'},
      body: body === undefined ? undefined : JSON.stringify(body)});
    let data;
    try { data = await response.json(); }
    catch { throw new Error('响应未能完整读取，请核对结果。'); }
    return {ok: response.ok, status: response.status, data};
  }
  function message(result) { return result.data?.message || result.data?.error?.message || '请求未完成，请刷新当前状态。'; }
  function updateControls() {
    document.body.dataset.busy = String(busy);
    const canSelect = hasContext && setup && setup.stage !== 'REQUIRE_OUTLINE' && !busy && !pending;
    for (const button of document.querySelectorAll('[data-profile]')) button.disabled = !canSelect;
    $('send-choice').disabled = !canSelect;
    $('choice-text').disabled = !canSelect;
    $('refresh').disabled = !hasContext || busy;
    $('prepare').disabled = !hasContext || busy || !!pending || setup?.stage !== 'READY_FOR_CHAPTER_SETUP';
    $('recover').hidden = !pending;
    $('recover').disabled = busy;
    $('resend').hidden = !pending || !resendAvailable;
    $('resend').disabled = busy;
  }
  async function run(action) {
    if (busy) return;
    busy = true; updateControls();
    try { await action(); }
    catch (error) { $('feedback').textContent = error.message || '请求未完成，请核对当前设置。'; }
    finally { busy = false; updateControls(); }
  }
  function label(profile) { return setup?.options.find(option => option.profileId === profile)?.label || '此前所选配置'; }
  function render() {
    $('preview').hidden = true;
    $('status').textContent = ({REQUIRE_OUTLINE: '请先审阅并采用大纲', SELECT_PLATFORM: '请选择平台配置',
      RECONFIRM_SKILL: '写作规则已更新，请重新确认配置', READY_FOR_CHAPTER_SETUP: '平台已选择，可以检查正文准备状态'})[setup.stage] || '请核查创作状态';
    $('question').textContent = setup.question;
    $('outline-basis').textContent = setup.basis.acceptedOutlineVersion
      ? `正式大纲：第 ${setup.basis.acceptedOutlineVersion} 版` : '当前还没有正式大纲';
    $('pending-outline').textContent = setup.basis.pendingOutlineVersion
      ? `另有第 ${setup.basis.pendingOutlineVersion} 版待审，尚未用于正文准备` : '';
    $('selected').textContent = setup.selection ? `当前配置：${label(setup.selection.profileId)}` : '当前尚未选择配置';
    $('options').replaceChildren();
    for (const option of setup.options) {
      const button = document.createElement('button'); button.type = 'button'; button.className = 'option';
      button.dataset.profile = option.profileId;
      button.setAttribute('aria-pressed', String(setup.selection?.profileId === option.profileId));
      const title = document.createElement('strong'); title.textContent = option.label;
      const description = document.createElement('span'); description.textContent = option.description;
      button.append(title, description);
      button.addEventListener('click', () => run(() => choose({type:'OPTION', profileId:option.profileId})));
      $('options').append(button);
    }
    updateControls();
  }
  async function refresh() {
    const result = await api(base + '/publication-setup');
    if (!result.ok) {
      setup = null; $('status').textContent = '暂时无法读取当前状态，请稍后刷新。';
      $('preview').hidden = true; updateControls(); throw new Error(message(result));
    }
    setup = result.data; render();
  }
  function remember(request) {
    // Persist identity before sending. A lost response or page reload must not create another operation.
    sessionStorage.setItem(storageKey, JSON.stringify(request));
    pending = request; resendAvailable = false; updateControls();
  }
  function forget() {
    sessionStorage.removeItem(storageKey); pending = null; resendAvailable = false;
  }
  async function consume(result) {
    if (result.data?.outcome === 'RUNNING' || result.data?.error?.code === 'OPERATION_IN_PROGRESS') {
      $('feedback').textContent = '上次选择仍在处理，请稍后核对结果。'; return;
    }
    if (result.data?.error?.code === 'COMMIT_RESULT_UNKNOWN') {
      $('feedback').textContent = '上次保存结果尚不能确定。请核查平台历史与存储，暂不提交新选择。';
      await refresh(); return;
    }
    // A gateway error or unrelated/malformed JSON cannot prove the original operation finished.
    const terminal = ['SELECTED', 'UNCHANGED', 'ASK_DETAILS', 'FAILED'].includes(result.data?.outcome);
    const knownRejection = !result.ok && result.data?.outcome === 'FAILED' && result.data?.error?.code;
    if (!terminal || (!knownRejection && result.data?.operationId !== pending?.operationId)) {
      $('feedback').textContent = '尚未收到可核对的选择结果，请继续查询上次选择。'; return;
    }
    forget();
    $('feedback').textContent = message(result);
    await refresh();
  }
  async function sendPending() {
    const request = pending;
    try { await consume(await api(base + '/publication-selections', 'POST', request)); }
    catch (error) {
      // If consume already cleared the receipt, only the follow-up read failed.
      if (pending) $('feedback').textContent = '选择结果尚未收到。请核对上次结果，本页已保留原请求。';
      else throw error;
    }
  }
  async function choose(input) {
    if (!setup || setup.stage === 'REQUIRE_OUTLINE' || pending) return;
    remember({operationId: crypto.randomUUID(), expectedOutlineVersion: setup.basis.acceptedOutlineVersion,
      expectedRequirementVersion: setup.basis.requirementVersion, expectedSelectionRevision: setup.basis.selectionRevision, input});
    await sendPending();
  }
  $('choice-form').addEventListener('submit', event => {
    event.preventDefault();
    if ($('send-choice').disabled) return;
    run(async () => {
      const content = $('choice-text').value.trim();
      if (!content) { $('feedback').textContent = '请先输入你的选择或疑问。'; return; }
      const before = await api(base + '/messages');
      if (!before.ok) throw new Error(message(before));
      let added;
      try { added = await api(base + '/messages', 'POST', {content}); }
      catch { throw new Error('消息发送结果不明，本次未请求平台判断。请刷新并核对会话，再重新表达选择。'); }
      if (!added.ok) throw new Error(message(added));
      const after = await api(base + '/messages');
      const a = after.data, b = before.data;
      // The message API returns no index: verify the exact append, never guess from a concurrent last message.
      if (!after.ok || !Array.isArray(a) || a.length !== b.length + 1
          || b.some((m, i) => m.role !== a[i].role || m.content !== a[i].content)
          || a[b.length].role !== 'user' || a[b.length].content !== content) {
        throw new Error('消息已发送，但会话同时发生变化。本次未判断平台，请核对会话后重新表达选择。');
      }
      $('choice-text').value = '';
      await choose({type:'MESSAGE', sourceMessageIndex:b.length});
    });
  });
  $('refresh').addEventListener('click', () => run(refresh));
  $('recover').addEventListener('click', () => run(async () => {
    const result = await api(base + '/publication-selection-operations/' + encodeURIComponent(pending.operationId));
    if (result.status === 404) {
      resendAvailable = true;
      $('feedback').textContent = '未查询到上次记录，不能据此判断是否已保存。请先核对当前设置；需要时使用原请求再次核对。';
      await refresh(); return;
    }
    await consume(result);
  }));
  $('resend').addEventListener('click', () => run(sendPending));
  $('prepare').addEventListener('click', () => run(async () => {
    const result = await api(base + '/writing-context');
    if (!result.ok) { await refresh(); throw new Error(message(result)); }
    const input = result.data;
    $('preview').textContent = `正文输入已准备：正式大纲第 ${input.outline.version} 版，${label(input.selection.profileId)}。\n尚未生成正文，也未向模型发送这份输入。`;
    $('preview').hidden = false;
  }));
  if (!isBackendPage) {
    $('status').textContent = '当前打开的是本地文件，请通过后端链接访问。';
    $('connection-help').hidden = false;
    if (hasIdentifiers) {
      const backend = new URL('/publication-setup.html', 'http://localhost:8080');
      backend.searchParams.set('workId', work); backend.searchParams.set('conversationId', conversation);
      $('open-backend').href = backend.href; $('open-backend').hidden = false;
    }
    updateControls(); document.body.dataset.ready = 'true';
  } else if (!hasContext) {
    $('status').textContent = '请先返回创作工作台选择作品和会话，审阅并采用大纲，然后选择平台。';
    updateControls(); document.body.dataset.ready = 'true';
  } else {
    run(async () => {
      await refresh();
      if (pending) $('feedback').textContent = '有一项选择尚待核对。请先查询上次结果。';
    }).finally(() => { document.body.dataset.ready = 'true'; });
  }
})();
