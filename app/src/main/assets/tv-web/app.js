'use strict';
(() => {
  const status = document.getElementById('status');
  const draft = document.getElementById('draft');
  const send = document.getElementById('send');
  const pairToken = new URLSearchParams(location.hash.slice(1)).get('pair');
  history.replaceState(null, '', '/');
  let client, seq = 1, busy = false, composing = false, ended = false;
  const update = () => { send.disabled = ended || !client || busy || composing || !draft.value; };
  const end = () => { ended = true; client = null; draft.disabled = false; update(); status.textContent = '连接已结束或结果不明。请核对电视文字后重新打开手机输入；草稿已保留。'; };
  async function request(path, token, body) {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 6000);
    try {
      const response = await fetch(path, {method: body === undefined ? 'GET' : 'POST', cache: 'no-store',
        headers: {'Authorization': `Bearer ${token}`, ...(body === undefined ? {} : {'Content-Type': 'application/json'})},
        body: body === undefined ? undefined : JSON.stringify(body), signal: controller.signal});
      if (!response.ok) throw new Error('request failed');
      return await response.json();
    } finally { clearTimeout(timeout); }
  }
  draft.addEventListener('input', update);
  draft.addEventListener('compositionstart', () => { composing = true; update(); });
  draft.addEventListener('compositionend', () => { composing = false; update(); });
  send.addEventListener('click', async () => {
    if (send.disabled) return;
    const text = draft.value;
    if ([...text].length > 4096) { status.textContent = '每次最多发送 4096 个字。'; return; }
    const body = {sessionId: client.sessionId, generation: client.generation, seq, type: 'insert', text};
    const token = client.clientToken;
    busy = true; draft.disabled = true; update(); status.textContent = '正在提交…';
    try {
      let result;
      try { result = await request('/api/command', token, body); }
      catch (_) { result = await request('/api/command', token, body); }
      if (!['COMMITTED', 'DUPLICATE'].includes(result.status) || result.seq !== seq) throw new Error('uncertain');
      seq++; if (draft.value === text) draft.value = '';
      status.textContent = '已提交，请查看电视。';
    } catch (_) { end(); }
    finally { busy = false; draft.disabled = false; update(); }
  });
  async function poll() {
    if (ended) return;
    if (!busy) {
      try { const s = await request('/api/state', client.clientToken); if (!s.active) throw new Error('ended'); }
      catch (_) { end(); return; }
    }
    setTimeout(poll, 1000);
  }
  (async () => {
    if (!pairToken || !/^[A-Za-z0-9_-]{32}$/.test(pairToken)) { end(); return; }
    try {
      client = await request('/api/pair', pairToken, {});
      draft.disabled = false; update(); status.textContent = '已连接电视，可以编辑后发送。'; poll();
    } catch (_) { end(); }
  })();
})();
