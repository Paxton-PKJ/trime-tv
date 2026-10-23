import {test, expect} from '@playwright/test';

async function setup(page, {action = 3, handler, stateHandler} = {}) {
  const commands = [];
  const state = {sessionId: 'editor', generation: 1, active: true, editorAction: action, lastSeq: 0, lastStatus: null};
  await page.route('**/api/**', async route => {
    const path = new URL(route.request().url()).pathname;
    if (path === '/api/pair') return route.fulfill({json: {clientToken: 'c'.repeat(32), sessionId: 'editor', generation: 1, nextSeq: 1}});
    if (path === '/api/state') return stateHandler ? stateHandler(route, state) : route.fulfill({json: state});
    const body = route.request().postDataJSON(); commands.push(body);
    state.lastSeq = body.seq; state.lastStatus = 'COMMITTED';
    if (handler) return handler(route, body, commands, state);
    return route.fulfill({json: {seq: body.seq, status: 'COMMITTED'}});
  });
  await page.goto('/#pair=' + 'p'.repeat(32));
  await expect(page.locator('#status')).toContainText('已连接');
  return {commands, state};
}
test('composition disables submission until final selection', async ({page}) => {
  const {commands} = await setup(page);
  await page.locator('#draft').dispatchEvent('compositionstart');
  await page.locator('#draft').fill('你好');
  await expect(page.locator('#send')).toBeDisabled();
  await page.locator('#draft').dispatchEvent('compositionend');
  await page.locator('#send').click(); await expect(page.locator('#draft')).toHaveValue('');
  expect(commands.map(c => c.text)).toEqual(['你好']);
});
test('double activation sends once and preserves text appended during ACK', async ({page}) => {
  let acknowledge;
  const {commands} = await setup(page, {handler: (route, body) => new Promise(resolve => {
    acknowledge = async () => {await route.fulfill({json: {seq: body.seq, status: 'COMMITTED'}}); resolve();};
  })});
  await page.locator('#draft').fill('你好');
  await page.locator('#send').evaluate(button => {button.click(); button.click();});
  await expect.poll(() => commands.length).toBe(1);
  await page.locator('#draft').fill('你好 新草稿'); await acknowledge();
  await expect(page.locator('#draft')).toHaveValue(' 新草稿');
  expect(commands.length).toBe(1);
});
test('edited snapshot is kept intact on ACK', async ({page}) => {
  let acknowledge;
  await setup(page, {handler: (route, body) => new Promise(resolve => {
    acknowledge = async () => {await route.fulfill({json: {seq: body.seq, status: 'COMMITTED'}}); resolve();};
  })});
  await page.locator('#draft').fill('hello'); await page.locator('#send').click();
  await expect.poll(() => Boolean(acknowledge)).toBe(true);
  await page.locator('#draft').fill('edited'); await acknowledge();
  await expect(page.locator('#draft')).toHaveValue('edited');
  await expect(page.locator('#status')).toContainText('已完整保留');
});
test('composition started while awaiting ACK is never interrupted or erased', async ({page}) => {
  let acknowledge;
  await setup(page, {handler: (route, body) => new Promise(resolve => {
    acknowledge = async () => {await route.fulfill({json: {seq: body.seq, status: 'COMMITTED'}}); resolve();};
  })});
  await page.locator('#draft').fill('first'); await page.locator('#send').click();
  await expect.poll(() => Boolean(acknowledge)).toBe(true);
  await page.locator('#draft').dispatchEvent('compositionstart');
  await page.locator('#draft').fill('first 拼'); await acknowledge();
  await expect(page.locator('#draft')).toHaveValue('first 拼');
  await expect(page.locator('#status')).toContainText('已完整保留');
  await expect(page.locator('#send')).toBeDisabled();
  await page.locator('#draft').dispatchEvent('compositionend');
  await expect(page.locator('#send')).toBeEnabled();
});
test('two dropped ACKs query state and clear only confirmed snapshot', async ({page}) => {
  const {commands} = await setup(page, {handler: route => route.abort('failed')});
  await page.locator('#draft').fill('你好 A😀'); await page.locator('#send').click();
  await expect(page.locator('#draft')).toHaveValue('');
  expect(commands.length).toBe(2); expect(commands[0]).toEqual(commands[1]);
});
test('uncertain IPC retains draft and terminates sending', async ({page}) => {
  const {commands} = await setup(page, {handler: (route, body, commands, state) => {
    state.lastStatus = 'UNCERTAIN'; return route.abort('failed');
  }});
  await page.locator('#draft').fill('do not repeat'); await page.locator('#send').click();
  await expect(page.locator('#status')).toContainText('请核对电视');
  await expect(page.locator('#draft')).toHaveValue('do not repeat'); await expect(page.locator('#send')).toBeDisabled();
  expect(commands.length).toBe(2);
});
test('refresh clears fragment and never silently pairs again', async ({page}) => {
  await setup(page); expect(new URL(page.url()).hash).toBe('');
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  await page.reload(); await expect(page.locator('#status')).toContainText('刷新页面需要重新扫码');
  await page.locator('#draft').fill('retained locally'); await expect(page.locator('#send')).toBeDisabled();
});
test('explicit rescan in the same tab reconnects while preserving unsent draft', async ({page}) => {
  const {commands, state} = await setup(page);
  await page.locator('#draft').fill('旧草稿'); state.active = false;
  await expect(page.locator('#send')).toBeDisabled(); state.active = true;
  await page.goto('/#pair=' + 'q'.repeat(32));
  await expect(page.locator('#status')).toContainText('已连接');
  await expect(page.locator('#draft')).toHaveValue('旧草稿');
  await expect(page.locator('#send')).toBeEnabled(); expect(commands).toHaveLength(0);
  expect(new URL(page.url()).hash).toBe('');
});
test('late old ACK cannot clear draft after explicit same-tab rescan', async ({page}) => {
  let acknowledge;
  await setup(page, {handler: (route, body) => new Promise(resolve => {
    acknowledge = async () => {await route.fulfill({json: {seq: body.seq, status: 'COMMITTED'}}); resolve();};
  })});
  await page.locator('#draft').fill('旧请求'); await page.locator('#send').click();
  await expect.poll(() => Boolean(acknowledge)).toBe(true);
  await page.goto('/#pair=' + 'q'.repeat(32));
  await expect(page.locator('#status')).toContainText('已连接'); await acknowledge();
  await expect(page.locator('#draft')).toHaveValue('旧请求');
  await expect(page.locator('#send')).toBeEnabled();
});
test('network loss preserves draft and reconnect does not automatically send', async ({page, context}) => {
  const {commands} = await setup(page); await page.locator('#draft').fill('草稿');
  await context.setOffline(true); await expect(page.locator('#status')).toContainText('草稿已保留');
  await context.setOffline(false); await expect(page.locator('#draft')).toHaveValue('草稿');
  await expect(page.locator('#send')).toBeDisabled(); expect(commands).toHaveLength(0);
});
test('new editor epoch revokes old page', async ({page}) => {
  const {state} = await setup(page); await page.locator('#draft').fill('旧页面'); state.generation++;
  await expect(page.locator('#status')).toContainText('请核对电视'); await expect(page.locator('#send')).toBeDisabled();
});
test('text matrix, independent backspace/action and code point limit', async ({page}) => {
  const {commands} = await setup(page);
  for (const text of ['你好', 'abc XYZ', '123456', '你好 A😀', '字'.repeat(1000), '第一行\nsecond 😀']) {
    await page.locator('#draft').fill(text); await page.locator('#send').click();
    await expect(page.locator('#draft')).toHaveValue(''); expect(commands.at(-1).text).toBe(text);
  }
  await page.locator('#draft').fill('留在手机'); await page.locator('#backspace').click();
  await expect(page.locator('#action')).toBeEnabled(); await page.locator('#action').click();
  await expect.poll(() => commands.length).toBe(8);
  expect(commands.slice(-2).map(c => c.type)).toEqual(['backspace', 'editor_action']);
  expect(commands.at(-1).text).toBeUndefined(); await expect(page.locator('#draft')).toHaveValue('留在手机');
  await page.locator('#draft').fill('😀'.repeat(4096)); await expect(page.locator('#send')).toBeEnabled();
  await page.locator('#draft').fill('😀'.repeat(4097)); await expect(page.locator('#send')).toBeDisabled();
});
test('multiline editor has no misleading completion action', async ({page}) => {
  await setup(page, {action: null}); await expect(page.locator('#action')).toBeDisabled();
});
for (const code of [400, 413, 429, 401, 409]) test(`HTTP ${code} gives feedback and retains draft`, async ({page}) => {
  const {commands} = await setup(page, {handler: route => route.fulfill({status: code, json: {error: 'REJECTED'}})});
  await page.locator('#draft').fill('草稿'); await page.locator('#send').click();
  await expect(page.locator('#status')).toContainText('草稿已保留');
  await expect(page.locator('#draft')).toHaveValue('草稿'); expect(commands).toHaveLength(1);
  if ([401, 409].includes(code)) await expect(page.locator('#send')).toBeDisabled();
  else await expect(page.locator('#send')).toBeEnabled();
});
test('320px layout and short keyboard viewport remain scrollable without horizontal overflow', async ({page}) => {
  await setup(page);
  for (const height of [640, 330]) {
    await page.setViewportSize({width: 320, height});
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.locator('#backspace').scrollIntoViewIfNeeded(); await expect(page.locator('#backspace')).toBeInViewport();
  }
});
