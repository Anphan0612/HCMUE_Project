import assert from 'node:assert/strict';
import {randomBytes} from 'node:crypto';
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';

const root = fileURLToPath(new URL('../', import.meta.url));
const smoke = process.argv.includes('--smoke');
const stagingSmoke = process.argv.includes('--staging-smoke');
const imageTag = process.argv.find(arg => arg.startsWith('--image-tag='))?.split('=')[1] ?? 'e01-local';

function run(args, env, capture = true) {
  const result = spawnSync('docker', args, {
    cwd: root, env: {...process.env, ...env}, encoding: 'utf8',
    stdio: capture ? 'pipe' : 'inherit', timeout: 180_000,
  });
  if (result.error || result.status !== 0) {
    // Compose config can contain secrets: never include its stdout in errors.
    throw new Error(`docker ${args.join(' ')} failed: ${result.error?.message ?? result.status}`);
  }
  return result.stdout?.trim();
}

function environment(name) {
  return {
    COMPOSE_PROJECT_NAME: `hcmue-${name}`,
    APP_ENV: name,
    IMAGE_TAG: imageTag,
    DB_NAME: `hcmue_${name}`,
    DB_USER: `hcmue_${name}`,
    DB_PASSWORD: randomBytes(32).toString('hex'),
    JWT_SECRET: randomBytes(32).toString('hex'),
    CORS_ALLOWED_ORIGINS: name === 'dev' ? 'http://localhost:3000' : 'https://staging.invalid',
    SPRING_MAIL_HOST: 'mailpit',
    SPRING_MAIL_PORT: '1025',
    SPRING_MAIL_USERNAME: '',
    SPRING_MAIL_PASSWORD: '',
    SPRING_MAIL_SMTP_AUTH: 'false',
    SPRING_MAIL_SMTP_STARTTLS: 'false',
    APP_MAIL_ALLOWLIST_ENABLED: '',
    APP_AUTH_COOKIE_SECURE: '',
    STAGING_WEB_PORT: '',
  };
}

const configs = {};
for (const name of ['dev', 'staging']) {
  const args = ['compose', '-f', 'docker-compose.yml', '-f', `docker-compose.${name}.yml`];
  const config = JSON.parse(run([...args, 'config', '--format', 'json'], environment(name)));
  assert.equal(config.name, `hcmue-${name}`);
  assert.equal(config.services.server.environment.SPRING_PROFILES_ACTIVE, name);
  assert.equal(config.services.postgres.ports, undefined, 'Database must not publish a host port');
  assert.equal(config.networks.database.internal, true);
  assert.equal(config.services.server.environment.DB_USER, `hcmue_${name}`);
  assert.equal(config.services.server.environment.DB_PASSWORD, config.services.postgres.environment.POSTGRES_PASSWORD);
  for (const service of Object.values(config.services)) {
    assert.equal(service.container_name, undefined, 'No global container names');
    for (const port of service.ports ?? []) assert.equal(port.host_ip, '127.0.0.1');
  }
  configs[name] = config;
}
assert.notEqual(configs.dev.volumes.pgdata.name, configs.staging.volumes.pgdata.name);
assert.notEqual(configs.dev.networks.database.name, configs.staging.networks.database.name);
assert.notEqual(configs.dev.services.server.environment.JWT_SECRET, configs.staging.services.server.environment.JWT_SECRET);
assert.equal(
  configs.dev.services.server.environment.APP_MAIL_ALLOWLIST_ENABLED,
  'false',
  'Dev mail allowlist default must remain false for Mailpit'
);
assert.equal(
  configs.staging.services.server.environment.APP_MAIL_ALLOWLIST_ENABLED,
  'true',
  'Staging mail allowlist default must fail closed to true'
);
assert.equal(
  configs.staging.services.server.environment.APP_AUTH_COOKIE_SECURE,
  'true',
  'Staging auth cookie Secure default must fail closed to true'
);
assert.equal(
  configs.staging.services.web.environment.PUBLIC_SCHEME,
  'https',
  'Staging web PUBLIC_SCHEME must be https'
);
assert.equal(
  String(configs.staging.services.web.ports[0].published),
  '3100',
  'Staging web must default to loopback port 3100'
);
const missingSecret = spawnSync('docker', ['compose', '-f', 'docker-compose.yml', 'config', '--quiet'], {
  cwd: root, env: {...process.env, ...environment('dev'), DB_PASSWORD: ''}, encoding: 'utf8', timeout: 15_000,
});
assert.notEqual(missingSecret.status, 0, 'Missing secret must fail closed');
assert.match(missingSecret.stderr, /DB_PASSWORD/);
console.log('PASS: dev/staging project, volume, network, user, secrets, fail-closed staging defaults, loopback ports and required-secret guard');

if (smoke) {
  const env = {...environment('dev'),
    COMPOSE_PROJECT_NAME: `hcmue-smoke-${randomBytes(4).toString('hex')}`,
    DEV_WEB_PORT: '0', DEV_SERVER_PORT: '0', DEV_MAIL_PORT: '0',
  };
  const args = ['compose', '-f', 'docker-compose.yml', '-f', 'docker-compose.dev.yml'];
  try {
    run([...args, 'up', '-d', '--no-build', '--wait', '--wait-timeout', '120', 'web'], env, false);
    for (const service of ['web', 'server']) {
      assert.notEqual(run([...args, 'exec', '-T', service, 'id', '-u'], env), '0', `${service} must not run as root`);
    }
    const published = run([...args, 'port', 'web', '8080'], env);
    assert.match(published, /^127\.0\.0\.1:\d+$/);
    const base = `http://${published}`;
    for (const [path, status] of [
      ['/healthz', 200],
      ['/api/auth/csrf', 200],
      ['/api/auth/me', 401],
      ['/api/surveys', 401],
      ['/api/wallet/1', 401],
      ['/actuator/health', 404],
      ['/swagger-ui.html', 404],
    ]) {
      const response = await fetch(base + path, {signal: AbortSignal.timeout(10_000)});
      assert.equal(response.status, status, path);
      if (path === '/api/surveys') {
        const body = await response.json();
        assert.equal(body.success, false);
        assert.equal(body.errorCode, 'UNAUTHORIZED');
      }
    }
    console.log('PASS: non-root images start, PostgreSQL migration, readiness, nginx /api proxy and private management paths');
  } finally {
    // Only the unique disposable smoke project is removed, never dev/staging/prod.
    run([...args, 'down', '--volumes'], env, false);
  }
}

if (stagingSmoke) {
  const env = {
    ...environment('staging'),
    COMPOSE_PROJECT_NAME: `hcmue-staging-smoke-${randomBytes(4).toString('hex')}`,
    STAGING_WEB_PORT: '0',
    SPRING_MAIL_HOST: 'smtp.invalid',
    SPRING_MAIL_PORT: '587',
    SPRING_MAIL_SMTP_AUTH: 'true',
    SPRING_MAIL_SMTP_STARTTLS: 'true',
    APP_MAIL_ALLOWLIST: '',
  };
  const args = ['compose', '-f', 'docker-compose.yml', '-f', 'docker-compose.staging.yml'];
  let primaryError;
  try {
    run([...args, 'up', '-d', '--no-build', '--wait', '--wait-timeout', '120', 'web'], env, false);
    for (const service of ['web', 'server']) {
      assert.notEqual(run([...args, 'exec', '-T', service, 'id', '-u'], env), '0', `${service} must not run as root`);
    }
    for (const [envName, expected] of [
      ['SPRING_PROFILES_ACTIVE', 'staging'],
      ['APP_MAIL_ALLOWLIST_ENABLED', 'true'],
      ['APP_AUTH_COOKIE_SECURE', 'true'],
    ]) {
      assert.equal(
        run([...args, 'exec', '-T', 'server', 'printenv', envName], env),
        expected,
        `staging ${envName} must equal ${expected}`
      );
    }
    const published = run([...args, 'port', 'web', '8080'], env);
    assert.match(published, /^127\.0\.0\.1:\d+$/);
    const base = `http://${published}`;

    const healthRes = await fetch(`${base}/healthz`, {signal: AbortSignal.timeout(10_000)});
    assert.equal(healthRes.status, 200, '/healthz');

    const rootRes = await fetch(`${base}/`, {signal: AbortSignal.timeout(10_000)});
    assert.equal(rootRes.status, 200, '/');
    const rootHtml = await rootRes.text();
    assert.ok(
      rootHtml.includes('Cổng NCKH Mẫu (Dự án cá nhân)'),
      'Root HTML must carry the S2-05 non-official personal project title'
    );
    assert.ok(
      !/edu-univ\.vn/i.test(rootHtml),
      'Root HTML must not contain legacy edu-univ.vn references'
    );

    const csrfRes = await fetch(`${base}/api/auth/csrf`, {signal: AbortSignal.timeout(10_000)});
    assert.equal(csrfRes.status, 200, '/api/auth/csrf');
    const csrfCookie = csrfRes.headers.getSetCookie().find(entry => entry.startsWith('XSRF-TOKEN='));
    assert.ok(csrfCookie, 'staging XSRF-TOKEN cookie must be set');
    assert.match(csrfCookie, /;\s*Secure\b/i, 'staging XSRF-TOKEN cookie must be Secure');
    assert.match(csrfCookie, /;\s*SameSite=Lax\b/i, 'staging XSRF-TOKEN cookie must be SameSite=Lax');
    const csrfMatch = /^XSRF-TOKEN=([^;]+)/.exec(csrfCookie);
    assert.ok(csrfMatch && csrfMatch[1].length > 0, 'staging XSRF-TOKEN value must be non-empty');
    const csrfToken = csrfMatch[1];

    for (const path of [
      '/api/auth/me',
      '/api/users/me/profile',
      '/api/groups',
      '/api/surveys',
      '/api/wallet/1',
      '/api/admin/users',
      '/api/admin/audit-logs',
    ]) {
      const response = await fetch(base + path, {signal: AbortSignal.timeout(10_000)});
      assert.equal(response.status, 401, path);
      const body = await response.json();
      assert.equal(body.success, false, path);
      assert.equal(body.errorCode, 'UNAUTHORIZED', path);
    }

    for (const path of ['/actuator/health', '/swagger-ui.html', '/v3/api-docs', '/h2-console']) {
      const response = await fetch(base + path, {signal: AbortSignal.timeout(10_000)});
      assert.equal(response.status, 404, path);
    }

    const noCsrfRes = await fetch(`${base}/api/auth/send-otp`, {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({email: 'smoke-test@example.invalid'}),
      signal: AbortSignal.timeout(10_000),
    });
    assert.equal(noCsrfRes.status, 403, 'POST /api/auth/send-otp without CSRF');
    const noCsrfBody = await noCsrfRes.json();
    assert.equal(noCsrfBody.errorCode, 'CSRF_TOKEN_INVALID');

    const withCsrfRes = await fetch(`${base}/api/auth/send-otp`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Cookie: `XSRF-TOKEN=${csrfToken}`,
        'X-XSRF-TOKEN': csrfToken,
      },
      body: JSON.stringify({email: 'smoke-test@example.invalid'}),
      signal: AbortSignal.timeout(10_000),
    });
    assert.equal(withCsrfRes.status, 400, 'POST /api/auth/send-otp with CSRF and non-HCMUE domain');
    const withCsrfBody = await withCsrfRes.json();
    assert.equal(withCsrfBody.success, false);
    assert.equal(withCsrfBody.errorCode, 'DOMAIN_NOT_ALLOWED');

    const adminNoCsrfRes = await fetch(`${base}/api/admin/auth/login`, {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({email: 'nobody@example.invalid', password: 'WrongPassword123!'}),
      signal: AbortSignal.timeout(10_000),
    });
    assert.equal(adminNoCsrfRes.status, 403, 'POST /api/admin/auth/login without CSRF');
    const adminNoCsrfBody = await adminNoCsrfRes.json();
    assert.equal(adminNoCsrfBody.errorCode, 'CSRF_TOKEN_INVALID');

    const adminBadCredRes = await fetch(`${base}/api/admin/auth/login`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Cookie: `XSRF-TOKEN=${csrfToken}`,
        'X-XSRF-TOKEN': csrfToken,
      },
      body: JSON.stringify({email: 'nobody@example.invalid', password: 'WrongPassword123!'}),
      signal: AbortSignal.timeout(10_000),
    });
    assert.equal(adminBadCredRes.status, 401, 'POST /api/admin/auth/login with bogus credentials');
    const adminBadCredBody = await adminBadCredRes.json();
    assert.equal(adminBadCredBody.success, false);
    assert.equal(adminBadCredBody.errorCode, 'INVALID_ADMIN_CREDENTIALS');

    console.log('PASS: staging smoke (non-root, fail-closed env, S2-05 disclaimer, Secure CSRF cookie, auth locks, admin CSRF/login guard, private paths, domain guard)');
  } catch (err) {
    primaryError = err;
    throw err;
  } finally {
    // Only the unique disposable staging smoke project is removed, never real dev/staging/prod.
    try {
      run([...args, 'down', '--volumes'], env, false);
    } catch (cleanupErr) {
      if (primaryError) {
        console.error(`WARN: cleanup failed after primary error: ${cleanupErr.message}`);
      } else {
        throw cleanupErr;
      }
    }
  }
}
