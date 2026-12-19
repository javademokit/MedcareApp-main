'use strict';
// Serves the built React app and forwards /api/* to the Spring Boot backend. No npm packages needed.
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');

const PORT = Number(process.env.PORT || 4173);
const API_PORT = Number(process.env.API_PORT || 8080);
const ROOT = path.resolve(process.env.FRONTEND_DIR || path.join(__dirname, '..', 'frontend'));
const INDEX = path.join(ROOT, 'index.html');
const TYPES = {
  '.css': 'text/css; charset=utf-8', '.html': 'text/html; charset=utf-8', '.ico': 'image/x-icon',
  '.js': 'text/javascript; charset=utf-8', '.json': 'application/json; charset=utf-8', '.png': 'image/png',
  '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.svg': 'image/svg+xml', '.webp': 'image/webp',
  '.woff': 'font/woff', '.woff2': 'font/woff2', '.map': 'application/json', '.txt': 'text/plain; charset=utf-8',
};

http.createServer((req, res) => {
  if (req.url === '/api' || req.url.startsWith('/api/')) {
    const upstream = http.request({
      hostname: '127.0.0.1', port: API_PORT, path: req.url, method: req.method,
      headers: { ...req.headers, host: `127.0.0.1:${API_PORT}` },
    }, (up) => {
      res.writeHead(up.statusCode || 502, up.headers);
      up.pipe(res);
    });
    upstream.on('error', (err) => {
      console.error('Backend proxy error:', err.message);
      if (!res.headersSent) res.writeHead(502, { 'Content-Type': 'application/json' }).end('{"error":"The pharmacy server is starting or unavailable. Try again in a moment."}');
      else res.destroy();
    });
    req.pipe(upstream);
    return;
  }
  if (req.method !== 'GET' && req.method !== 'HEAD') { res.writeHead(405, { Allow: 'GET, HEAD' }).end(); return; }
  let pathname;
  try { pathname = decodeURIComponent(new URL(req.url, 'http://localhost').pathname); }
  catch { res.writeHead(400).end(); return; }
  const file = path.resolve(ROOT, `.${pathname}`);
  if (file !== ROOT && !file.startsWith(`${ROOT}${path.sep}`)) { res.writeHead(403).end(); return; }
  fs.stat(file, (err, stats) => {
    const target = !err && stats.isFile() ? file : (path.extname(pathname) ? null : INDEX);
    if (!target) { res.writeHead(404).end(); return; }
    const hashed = target.includes(`${path.sep}assets${path.sep}`);
    res.writeHead(200, {
      'Content-Type': TYPES[path.extname(target).toLowerCase()] || 'application/octet-stream',
      'Cache-Control': hashed ? 'public, max-age=31536000, immutable' : 'no-cache',
      'X-Content-Type-Options': 'nosniff',
    });
    if (req.method === 'HEAD') res.end(); else fs.createReadStream(target).pipe(res);
  });
}).listen(PORT, '127.0.0.1', () => console.log(`Pharmacy UI on http://127.0.0.1:${PORT} (API -> ${API_PORT}), files: ${ROOT}`));
