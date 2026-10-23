// SPDX-License-Identifier: GPL-3.0-or-later
import {CommandQueue, request, isRejected} from './queue.js';

const status = document.getElementById('status');
const draft = document.getElementById('draft');
const send = document.getElementById('send');
const backspace = document.getElementById('backspace');
const action = document.getElementById('action');
const count = document.getElementById('count');
let pairToken = new URLSearchParams(location.hash.slice(1)).get('pair');
history.replaceState(null, '', location.pathname);
let queue, busy = false, composing = false, ended = false, editorAction = null, snapshot = null;
let revision = 0;
let pollTimer;
const actionNames = {2: '前往', 3: '搜索', 4: '发送', 5: '下一项', 6: '完成', 7: '上一项'};
function update() {
  const length = [...draft.value].length;
  count.textContent = `${length} / 4096 字`;
  const disabled = ended || !queue || busy;
  send.disabled = disabled || composing || length === 0 || length > 4096;
  backspace.disabled = disabled || composing;
  action.disabled = disabled || composing || editorAction === null;
  send.textContent = busy && snapshot ? '正在发送…' : composing ? '请先确认选字' : '发送到电视';
  action.textContent = editorAction === null ? '当前无完成动作' : `电视${actionNames[editorAction] || '完成'}`;
  draft.setAttribute('aria-invalid', String(length > 4096));
}
function end(message = '连接已结束或结果不明。请核对电视文字后重新打开手机输入并扫码；草稿已保留。') {
  ended = true; queue?.close(); clearTimeout(pollTimer); status.textContent = message; update();
}
draft.addEventListener('input', () => {
  if (snapshot && !draft.value.startsWith(snapshot.text)) snapshot.unchangedPrefix = false;
  update();
});
draft.addEventListener('compositionstart', () => { composing = true; update(); });
draft.addEventListener('compositionend', () => { composing = false; update(); });

async function submit(type) {
  const button = type === 'insert' ? send : type === 'backspace' ? backspace : action;
  if (button.disabled) return;
  const text = type === 'insert' ? draft.value : undefined;
  const operationRevision = revision;
  snapshot = text === undefined ? null : {text, unchangedPrefix: true};
  busy = true; update(); status.textContent = '正在提交，请稍候…';
  try {
    await queue.submit(type, text);
    if (ended || operationRevision !== revision) return;
    let preservedEdit = false;
    if (snapshot) {
      if (snapshot.unchangedPrefix && draft.value.startsWith(text) && !composing) {
        const start = draft.selectionStart, finish = draft.selectionEnd;
        draft.value = draft.value.slice(text.length);
        draft.setSelectionRange(Math.max(0, start - text.length), Math.max(0, finish - text.length));
      } else { preservedEdit = true; }
    }
    status.textContent = preservedEdit
      ? '已提交发送时的文字。你修改过草稿，已完整保留；再次发送前请核对电视。'
      : '已提交，请查看电视。';
  } catch (error) {
    if (operationRevision !== revision) return;
    if (!ended && isRejected(error)) {
      status.textContent = error.code === 429 ? '操作太快，请稍候再试；草稿已保留。'
        : error.code === 413 ? '文字过长，请分段发送；草稿已保留。'
        : '当前输入框不接受此操作，请检查文字或重新连接；草稿已保留。';
    } else if (!ended) { end(); }
  } finally {
    if (operationRevision === revision) { busy = false; snapshot = null; update(); }
  }
}
send.addEventListener('click', () => submit('insert'));
backspace.addEventListener('click', () => submit('backspace'));
action.addEventListener('click', () => submit('editor_action'));
async function poll() {
  if (ended) return;
  const pollRevision = revision;
  if (!busy) {
    try {
      const state = await queue.state();
      if (pollRevision !== revision) return;
      editorAction = state.editorAction ?? null; update();
    } catch (_) { if (pollRevision === revision) end(); return; }
  }
  pollTimer = setTimeout(poll, 1000);
}
window.addEventListener('offline', () => end('网络已断开。请核对电视文字，恢复同一局域网后重新扫码；草稿已保留。'));
// Back/forward cache must not resurrect a credential from an earlier editor.
window.addEventListener('pagehide', () => end());
document.addEventListener('visibilitychange', () => {
  if (!document.hidden && queue && !ended && !busy) { clearTimeout(pollTimer); poll(); }
});
update();
async function connect(token) {
  const connectRevision = ++revision;
  queue?.close(); clearTimeout(pollTimer);
  queue = null; ended = false; busy = false; snapshot = null; editorAction = null;
  status.textContent = '正在连接电视…'; update();
  if (!token || !/^[A-Za-z0-9_-]{32}$/.test(token)) {
    end('请在电视上打开“手机输入”后扫码。刷新页面需要重新扫码；此处可继续编辑草稿。'); return;
  }
  try {
    const client = await request('/api/pair', token, {});
    if (ended || connectRevision !== revision) return;
    if (!/^[A-Za-z0-9_-]{32}$/.test(client.clientToken) || !client.sessionId ||
        !Number.isSafeInteger(client.generation) || client.nextSeq !== 1) throw new Error('Invalid pairing');
    queue = new CommandQueue(client);
    const state = await queue.state();
    if (ended || connectRevision !== revision) return;
    editorAction = state.editorAction ?? null;
    status.textContent = '已连接电视 · 编辑完成后点击发送'; update();
    pollTimer = setTimeout(poll, 1000);
  } catch (_) {
    if (connectRevision === revision) end('配对已失效或无法连接。请与电视连接同一局域网，重新打开手机输入并扫码；扫码工具中可选择在系统浏览器打开。草稿已保留。');
  } finally { token = null; }
}
// Scanners may reuse a tab: a new fragment alone does not reload the document.
window.addEventListener('hashchange', () => {
  const token = new URLSearchParams(location.hash.slice(1)).get('pair');
  history.replaceState(null, '', location.pathname);
  if (token) connect(token);
});
connect(pairToken);
pairToken = null;
