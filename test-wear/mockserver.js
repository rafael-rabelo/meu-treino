// Servidor local que imita o Apps Script (GET/POST) usando dados de demonstração
const http = require('http'), fs = require('fs'), path = require('path');
const load = require('./gas_mock');
const root = path.join(__dirname, '..');
const G = load([path.join(root, 'parser.js'), path.join(root, 'apps-script/server.gs')],
  JSON.parse(fs.readFileSync(path.join(__dirname, 'fixture-demo.json'), 'utf8')), 'TESTE');
http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  let body = '';
  req.on('data', c => (body += c));
  req.on('end', () => {
    const out = req.method === 'POST' ? G.doPost({ postData: { contents: body } }) : G.doGet({ parameter: Object.fromEntries(u.searchParams) });
    console.log(new Date().toISOString(), req.method, u.search, body ? body.slice(0, 400) : '');
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(out.getContent());
  });
}).listen(8080, () => console.log('mock on 8080'));
