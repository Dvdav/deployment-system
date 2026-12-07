import { createServer } from 'node:http';

const port = Number(process.env.JENKINS_FIXTURE_PORT || 18087);
const prefix = '/jenkins';
const pipeline = 'org.jenkinsci.plugins.workflow.job.WorkflowJob';
const multibranch = 'org.jenkinsci.plugins.workflow.multibranch.WorkflowMultiBranchProject';
const accounts = new Set(['first-fixture-token', 'second-fixture-token']
  .map(token => 'Basic ' + Buffer.from('ds-reader:' + token).toString('base64')));
const jobs = { Deploy: pipeline, Empty: pipeline, Services: multibranch };

createServer((request, response) => {
  const url = new URL(request.url, 'http://127.0.0.1');
  const authorized = accounts.has(request.headers.authorization);
  function send(status, value) {
    response.writeHead(status, { 'Content-Type': 'application/json' });
    response.end(JSON.stringify(value));
  }
  if (url.pathname === '/ready') {
    send(200, {});
  } else if (request.method !== 'GET') {
    send(405, {});
  } else if (url.pathname === prefix + '/whoAmI/api/json') {
    send(200, { authenticated: authorized, anonymous: !authorized, name: authorized ? 'ds-reader' : 'anonymous' });
  } else if (!authorized) {
    send(403, {});
  } else if (url.pathname === prefix + '/api/json') {
    send(200, { _class: 'hudson.model.Hudson' });
  } else {
    const name = url.pathname.match(/^\/jenkins\/job\/([^/]+)\/api\/json$/)?.[1];
    if (!name || !jobs[name]) {
      send(404, {});
    } else {
      send(200, { _class: jobs[name], name, fullName: name, property: [] });
    }
  }
}).listen(port, '127.0.0.1');
