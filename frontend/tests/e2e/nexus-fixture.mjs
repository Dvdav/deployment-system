import { createServer } from 'node:http';

const port = Number(process.env.NEXUS_FIXTURE_PORT || 18083);
const tokens = new Set(['test-user:test-passcode', 'test-user:rotated-passcode']
  .map(pair => 'Basic ' + Buffer.from(pair).toString('base64')));
const repositories = ['build-releases', 'nightly-snapshots'];

createServer((request, response) => {
  const url = new URL(request.url, 'http://127.0.0.1');
  function send(status, value) {
    response.writeHead(status, { 'Content-Type': 'application/json' });
    response.end(JSON.stringify(value));
  }

  if (url.pathname === '/ready') {
    send(200, {});
  } else if (request.method !== 'GET') {
    send(405, {});
  } else if (!tokens.has(request.headers.authorization)) {
    send(401, {});
  } else if (url.pathname.endsWith('/service/rest/v1/repositories')) {
    send(200, repositories.map(name => ({ name })));
  } else if (url.pathname.endsWith('/service/rest/v1/assets') && repositories.includes(url.searchParams.get('repository'))) {
    send(200, { items: [], continuationToken: null });
  } else {
    send(404, {});
  }
}).listen(port, '127.0.0.1');
