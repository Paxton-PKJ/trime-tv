// Desktop browser -> real TV LAN service. Commands/credentials stay in stdin, never logs.
import {chromium, webkit} from '@playwright/test';
import {createInterface} from 'node:readline';
import {readFileSync} from 'node:fs';
import {PNG} from 'pngjs';
import jsQR from 'jsqr';
const engine = process.argv[2] === 'webkit' ? webkit : chromium;
const browser = await engine.launch();
const context = await browser.newContext({viewport: {width: 390, height: 720}});
const page = await context.newPage();
page.setDefaultTimeout(15000);
page.setDefaultNavigationTimeout(15000);
for await (const line of createInterface({input: process.stdin})) {
  try {
    const command = JSON.parse(line);
    if (command.op === 'qr') {
      const png = PNG.sync.read(readFileSync(command.path));
      const decoded = jsQR(new Uint8ClampedArray(png.data), png.width, png.height);
      if (decoded?.data !== command.url) throw new Error('QR does not match actual pairing URL');
    } else if (command.op === 'open') {
      await page.goto(command.url);
      await page.locator('#status').filter({hasText: '已连接'}).waitFor();
    } else if (command.op === 'send') {
      await page.locator('#draft').fill(command.text);
      await page.locator('#send').click();
      await page.waitForFunction(() => document.getElementById('draft').value === '');
    } else if (command.op === 'draft') {
      await page.locator('#draft').fill(command.text);
    } else if (command.op === 'backspace' || command.op === 'action') {
      if (await page.locator('#' + command.op).isDisabled()) {
        console.log(JSON.stringify({ok: false, error: 'disabled', status: await page.locator('#status').textContent(), label: await page.locator('#' + command.op).textContent()}));
        continue;
      }
      await page.locator('#' + command.op).click();
      await page.locator('#status').filter({hasText: '已提交'}).waitFor();
    } else if (command.op === 'ended') {
      await page.locator('#status').filter({hasText: '请核对电视'}).waitFor();
      if (!await page.locator('#send').isDisabled()) throw new Error('send still enabled');
      if (command.draft !== await page.locator('#draft').inputValue()) throw new Error('draft lost');
    } else if (command.op === 'screenshot') {
      await page.screenshot({path: command.path, fullPage: true});
    } else if (command.op === 'close') { console.log(JSON.stringify({ok: true})); break; }
    else throw new Error('unknown operation');
    console.log(JSON.stringify({ok: true}));
  } catch (error) {
    // Do not print Playwright call logs: they can include the one-time URL.
    console.log(JSON.stringify({ok: false, error: error.name, status: await page.locator('#status').textContent()}));
  }
}
await browser.close();
process.stdin.destroy();
