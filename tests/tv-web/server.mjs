import {createServer} from 'node:http';
import {readFile} from 'node:fs/promises';
const root = new URL('../../app/src/main/assets/tv-web/', import.meta.url);
createServer(async (req, res) => {
  const file = req.url === '/' ? 'index.html' : req.url.slice(1);
  if (!['index.html', 'app.js', 'queue.js', 'style.css'].includes(file)) {res.writeHead(404).end(); return;}
  res.writeHead(200, {'Content-Type': file.endsWith('.js') ? 'text/javascript' : file.endsWith('.css') ? 'text/css' : 'text/html',
    'Cache-Control': 'no-store', 'Content-Security-Policy': "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'"});
  res.end(await readFile(new URL(file, root)));
}).listen(18766, '127.0.0.1');
