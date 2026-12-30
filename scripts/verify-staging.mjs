import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';

function parseArg(prefix) {
  return process.argv.find(arg => arg.startsWith(prefix))?.slice(prefix.length);
}

function usageAndExit(message) {
  if (message) console.error(`ERROR: ${message}`);
  console.error(
    'Usage: node scripts/verify-staging.mjs --url=https://<staging-host> ' +
      '[--loopback=http://127.0.0.1:3100] [--tailnet] [--check-docker-isolation] [--skip-loopback]'
  );
  process.exit(1);
}

function parseCsrfCookie(setCookies) {
  const cookieHeader = setCookies.find(entry => entry.startsWith('XSRF-TOKEN='));
  assert.ok(cookieHeader, 'Missing XSRF-TOKEN cookie in Set-Cookie header');
  const match = /^XSRF-TOKEN=([^;]+)/.exec(cookieHeader);
  assert.ok(match && match[1].length > 0, 'XSRF-TOKEN cookie value must be non-empty');
  assert.match(cookieHeader, /;\s*Secure\b/i, 'XSRF-TOKEN cookie must carry the Secure attribute');
  assert.match(cookieHeader, /;\s*SameSite=Lax\b/i, 'XSRF-TOKEN cookie must carry SameSite=Lax');
  return match[1];
}

function assertHeaderToken(headers, name, expected, label) {
  const raw = headers.get(name);
  assert.ok(raw, `${label}: missing ${name} header`);
  const tokens = raw.split(',').map(part => part.trim()).filter(Boolean);
  assert.ok(tokens.length > 0, `${label}: empty ${name} header`);
  const target = expected.toLowerCase();
  assert.ok(
    tokens.every(token => token.toLowerCase() === target),
    `${label}: expected ${name} to contain only '${expected}', got '${raw}'`
  );
}

async function assertAppSuite(label, baseUrl, extraHeaders = {}) {
  const fetchOpts = () => ({redirect: 'manual', signal: AbortSignal.timeout(10_000)});

  const healthRes = await fetch(`${baseUrl}/healthz`, {
    ...fetchOpts(),
    headers: extraHeaders,
  });
  assert.equal(healthRes.status, 200, `${label}: GET /healthz expected 200`);

  const rootRes = await fetch(`${baseUrl}/`, {
    ...fetchOpts(),
    headers: extraHeaders,
  });
  assert.equal(rootRes.status, 200, `${label}: GET / expected 200`);
  const rootHtml = await rootRes.text();
  assert.ok(
    rootHtml.includes('Cổng NCKH Mẫu (Dự án cá nhân)'),
    `${label}: root HTML must carry the S2-05 non-official personal project title`
  );
  assert.ok(
    !/edu-univ\.vn/i.test(rootHtml),
    `${label}: root HTML must not contain legacy edu-univ.vn references`
  );

  const csrfRes = await fetch(`${baseUrl}/api/auth/csrf`, {
    ...fetchOpts(),
    headers: extraHeaders,
  });
  assert.equal(csrfRes.status, 200, `${label}: GET /api/auth/csrf expected 200`);
  assertHeaderToken(csrfRes.headers, 'x-content-type-options', 'nosniff', label);
  assertHeaderToken(csrfRes.headers, 'x-frame-options', 'DENY', label);
  const csrfToken = parseCsrfCookie(csrfRes.headers.getSetCookie());

  for (const path of [
    '/api/auth/me',
    '/api/users/me/profile',
    '/api/groups',
    '/api/surveys',
    '/api/wallet/1',
    '/api/admin/users',
    '/api/admin/audit-logs',
  ]) {
    const res = await fetch(`${baseUrl}${path}`, {
      ...fetchOpts(),
      headers: extraHeaders,
    });
    assert.equal(res.status, 401, `${label}: GET ${path} expected 401`);
    const body = await res.json();
    assert.equal(body.success, false, `${label}: ${path} success must be false`);
    assert.equal(body.errorCode, 'UNAUTHORIZED', `${label}: ${path} errorCode must be UNAUTHORIZED`);
  }

  for (const path of ['/actuator/health', '/swagger-ui.html', '/v3/api-docs', '/h2-console']) {
    const res = await fetch(`${baseUrl}${path}`, {
      ...fetchOpts(),
      headers: extraHeaders,
    });
    assert.equal(res.status, 404, `${label}: GET ${path} expected 404`);
  }

  const noCsrfRes = await fetch(`${baseUrl}/api/auth/send-otp`, {
    ...fetchOpts(),
    method: 'POST',
    headers: {'Content-Type': 'application/json', ...extraHeaders},
    body: JSON.stringify({email: 'smoke-test@example.invalid'}),
  });
  assert.equal(noCsrfRes.status, 403, `${label}: POST /api/auth/send-otp without CSRF expected 403`);
  const noCsrfBody = await noCsrfRes.json();
  assert.equal(
    noCsrfBody.errorCode,
    'CSRF_TOKEN_INVALID',
    `${label}: missing CSRF expected CSRF_TOKEN_INVALID`
  );

  const invalidDomainRes = await fetch(`${baseUrl}/api/auth/send-otp`, {
    ...fetchOpts(),
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Cookie: `XSRF-TOKEN=${csrfToken}`,
      'X-XSRF-TOKEN': csrfToken,
      ...extraHeaders,
    },
    body: JSON.stringify({email: 'smoke-test@example.invalid'}),
  });
  assert.equal(
    invalidDomainRes.status,
    400,
    `${label}: POST /api/auth/send-otp with CSRF and non-HCMUE domain expected 400`
  );
  const invalidDomainBody = await invalidDomainRes.json();
  assert.equal(invalidDomainBody.success, false, `${label}: domain guard success must be false`);
  assert.equal(
    invalidDomainBody.errorCode,
    'DOMAIN_NOT_ALLOWED',
    `${label}: non-HCMUE domain expected DOMAIN_NOT_ALLOWED`
  );

  const adminNoCsrfRes = await fetch(`${baseUrl}/api/admin/auth/login`, {
    ...fetchOpts(),
    method: 'POST',
    headers: {'Content-Type': 'application/json', ...extraHeaders},
    body: JSON.stringify({email: 'nobody@example.invalid', password: 'WrongPassword123!'}),
  });
  assert.equal(adminNoCsrfRes.status, 403, `${label}: POST /api/admin/auth/login without CSRF expected 403`);
  const adminNoCsrfBody = await adminNoCsrfRes.json();
  assert.equal(adminNoCsrfBody.errorCode, 'CSRF_TOKEN_INVALID');

  const adminBadCredRes = await fetch(`${baseUrl}/api/admin/auth/login`, {
    ...fetchOpts(),
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Cookie: `XSRF-TOKEN=${csrfToken}`,
      'X-XSRF-TOKEN': csrfToken,
      ...extraHeaders,
    },
    body: JSON.stringify({email: 'nobody@example.invalid', password: 'WrongPassword123!'}),
  });
  assert.equal(adminBadCredRes.status, 401, `${label}: POST /api/admin/auth/login with bogus creds expected 401`);
  const adminBadCredBody = await adminBadCredRes.json();
  assert.equal(adminBadCredBody.success, false);
  assert.equal(adminBadCredBody.errorCode, 'INVALID_ADMIN_CREDENTIALS');

  console.log(`PASS: ${label} app suite (headers, S2-05 disclaimer, Secure CSRF cookie, auth locks, admin CSRF/login guard, private paths, domain guard)`);
}

function runDocker(args) {
  const result = spawnSync('docker', args, {encoding: 'utf8', timeout: 30_000});
  if (result.error || result.status !== 0) {
    throw new Error(`docker ${args.join(' ')} failed: ${result.error?.message ?? result.status}`);
  }
  return result.stdout.trim();
}

function parseComposePsJson(raw) {
  if (!raw) return [];
  if (raw.startsWith('[')) {
    return JSON.parse(raw);
  }
  return raw
    .split(/\r?\n/)
    .map(line => line.trim())
    .filter(Boolean)
    .map(line => JSON.parse(line));
}

function assertDockerIsolation(expectedWebPort) {
  const services = parseComposePsJson(runDocker(['compose', '-p', 'hcmue-staging', 'ps', '--format', 'json']));
  const byService = new Map(services.map(item => [item.Service, item]));

  for (const name of ['postgres', 'server', 'web']) {
    const svc = byService.get(name);
    assert.ok(svc, `Expected service '${name}' to be running under project hcmue-staging`);
    assert.equal(svc.State, 'running', `Expected service '${name}' state to be running`);
    assert.equal(svc.Health, 'healthy', `Expected service '${name}' health to be healthy`);
  }

  const postgresPublishers = byService.get('postgres').Publishers ?? [];
  assert.equal(
    postgresPublishers.filter(pub => Number(pub.PublishedPort) > 0).length,
    0,
    'Staging postgres must not publish any host port'
  );

  const webPublishers = (byService.get('web').Publishers ?? []).filter(pub => Number(pub.PublishedPort) > 0);
  assert.ok(webPublishers.length >= 1, `Staging web must publish loopback port ${expectedWebPort}`);
  for (const pub of webPublishers) {
    assert.equal(pub.URL, '127.0.0.1', `Staging web must bind to 127.0.0.1, got ${pub.URL}`);
    assert.equal(
      String(pub.PublishedPort),
      expectedWebPort,
      `Staging web must publish ${expectedWebPort}, got ${pub.PublishedPort}`
    );
  }

  for (const name of ['web', 'server']) {
    const uid = runDocker(['compose', '-p', 'hcmue-staging', 'exec', '-T', name, 'id', '-u']);
    assert.notEqual(uid, '0', `Staging service '${name}' must not run as root`);
  }

  for (const [envName, expected] of [
    ['SPRING_PROFILES_ACTIVE', 'staging'],
    ['APP_MAIL_ALLOWLIST_ENABLED', 'true'],
    ['APP_AUTH_COOKIE_SECURE', 'true'],
  ]) {
    const actual = runDocker(['compose', '-p', 'hcmue-staging', 'exec', '-T', 'server', 'printenv', envName]);
    assert.equal(actual, expected, `Staging server env ${envName} must equal ${expected}`);
  }

  console.log(`PASS: Docker isolation (hcmue-staging running/healthy, DB private, loopback ${expectedWebPort}, non-root, fail-closed env)`);
}

const rawUrl = parseArg('--url=');
if (!rawUrl) {
  usageAndExit('Missing required --url=https://<staging-host> argument.');
}

let publicUrl;
try {
  publicUrl = new URL(rawUrl);
} catch {
  usageAndExit(`Invalid --url value: ${rawUrl}`);
}
if (publicUrl.protocol !== 'https:') {
  usageAndExit('--url must use https://.');
}
const normalizedPublicBase = publicUrl.origin;

const rawLoopback = parseArg('--loopback=') ?? 'http://127.0.0.1:3100';
let loopbackUrl;
try {
  loopbackUrl = new URL(rawLoopback);
} catch {
  usageAndExit(`Invalid --loopback value: ${rawLoopback}`);
}
if (!['http:', 'https:'].includes(loopbackUrl.protocol)) {
  usageAndExit('--loopback must use http:// or https://.');
}
if (!['127.0.0.1', 'localhost'].includes(loopbackUrl.hostname)) {
  usageAndExit('--loopback must target 127.0.0.1 or localhost.');
}
const normalizedLoopbackBase = loopbackUrl.origin;

const tailnetMode = process.argv.includes('--tailnet');
const checkDockerIsolation = process.argv.includes('--check-docker-isolation');
const skipLoopback = process.argv.includes('--skip-loopback');
const expectedWebPort = !skipLoopback && loopbackUrl.port ? loopbackUrl.port : '3100';

if (tailnetMode) {
  // Private Tailscale Serve mode: run authenticated tailnet HTTPS suite directly.
  await assertAppSuite('HTTPS (Tailscale Serve)', normalizedPublicBase);
} else {
  // 1. Public HTTPS Access Gate must block unauthenticated callers.
  const unauthRes = await fetch(`${normalizedPublicBase}/healthz`, {
    redirect: 'manual',
    signal: AbortSignal.timeout(15_000),
  });
  assert.notEqual(
    unauthRes.status,
    200,
    'Public staging /healthz returned 200 without Access authentication — enable Zero Trust Access before continuing.'
  );
  assert.ok(
    [302, 303, 401, 403].includes(unauthRes.status),
    `Expected unauthenticated staging access gate status in {302, 303, 401, 403}, got ${unauthRes.status}`
  );
  console.log(`PASS: Public HTTPS access gate blocked unauthenticated /healthz with HTTP ${unauthRes.status}`);

  // 2. Optional authenticated HTTPS check using Cloudflare Access Service Token env vars (never printed).
  const cfClientId = process.env.CF_ACCESS_CLIENT_ID;
  const cfClientSecret = process.env.CF_ACCESS_CLIENT_SECRET;
  if (cfClientId && cfClientSecret) {
    await assertAppSuite('HTTPS (CF Access service token)', normalizedPublicBase, {
      'CF-Access-Client-Id': cfClientId,
      'CF-Access-Client-Secret': cfClientSecret,
    });
  } else {
    console.log('SKIP: Authenticated HTTPS suite (set CF_ACCESS_CLIENT_ID and CF_ACCESS_CLIENT_SECRET env vars to enable)');
  }
}

// 3. Loopback app verification suite.
if (!skipLoopback) {
  await assertAppSuite('Loopback', normalizedLoopbackBase);
}

// 4. Optional Docker isolation verification.
if (checkDockerIsolation) {
  assertDockerIsolation(expectedWebPort);
}

console.log('PASS: staging verification completed cleanly.');
