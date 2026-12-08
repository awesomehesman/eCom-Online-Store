// Explicit loopback-only runner for the isolated test-runtime storefront.
import { spawn } from 'node:child_process';
import { createHash, randomBytes, X509Certificate } from 'node:crypto';
import { createReadStream, existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, rm, stat, unlink, writeFile } from 'node:fs/promises';
import { request as upstream } from 'node:http';
import { createServer } from 'node:https';
import { tmpdir } from 'node:os';
import { dirname, extname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as delay } from 'node:timers/promises';
import { once } from 'node:events';

const frontend = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const flags = process.argv.slice(2);
if (flags.length > 1 || (flags.length && !['--verify', '--search-verify', '--price-verify', '--search-interactive'].includes(flags[0]))) {
  throw new Error('Choose one runner mode: --verify, --search-verify, --price-verify or --search-interactive');
}
const interactive = flags[0] === '--search-interactive';
const price = flags[0] === '--price-verify';
const priceEvidence = price ? resolve(process.env.PRICE_BROWSER_EVIDENCE ?? '/tmp/price-04-browser') : undefined;
if (priceEvidence) await mkdir(priceEvidence, { recursive: true });
const search = interactive || price || flags[0] === '--search-verify';
const sessionSeconds = interactive ? Number(process.env.SEARCH_REVIEW_SESSION_SECONDS ?? '3600') : 0;
if (interactive && (!Number.isInteger(sessionSeconds) || sessionSeconds < 1 || sessionSeconds > 3600)) {
  throw new Error('Search review session must be from 1 to 3600 seconds');
}
const root = join(frontend, search ? 'dist/search-qualification/browser' : 'dist/storefront/browser');
let searchCalls = 0;
const state = await mkdtemp(join(tmpdir(), interactive ? 'storefront-search-review-' : 'storefront-commercial-'));
const started = Date.now();
const cartSecret = randomBytes(32).toString("hex");
const cartBootstrapLifetime = "PT10M";
let backend;
let backendPort;
let server;
let stopping = false;
let startupChild;
let backendChild;
let browser;
const stopped = Symbol("interactive stop");
function signalGroup(child, signal) {
  if (!child?.pid) return;
  try { process.kill(-child.pid, signal); } catch (failure) {
    if (failure.code !== 'ESRCH') throw failure;
  }
}
const requestStop = () => {
  stopping = true;
  if (interactive) signalGroup(startupChild, 'SIGTERM');
};
process.on('SIGINT', requestStop);
process.on('SIGTERM', requestStop);

function run(bin, args, options = {}) {
  const localOptions = interactive ? { detached: true, ...options } : options;
  const child = spawn(bin, args, { stdio: 'inherit', ...localOptions });
  if (interactive) {
    if (bin === './gradlew') backendChild = child;
    else startupChild = child;
  }
  return once(child, 'exit').then(([code]) => {
    if (code !== 0 && !(interactive && stopping && child === startupChild)) {
      throw new Error(`${bin} exited with status ${code}`);
    }
  }).finally(() => {
    if (child === startupChild) startupChild = undefined;
  });
}

try {
  const cert = join(state, 'cert.pem');
  const key = join(state, 'key.pem');
  await run('openssl', ['req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '1',
    '-subj', '/CN=127.0.0.1', '-addext', 'subjectAltName=IP:127.0.0.1', '-keyout', key, '-out', cert]);
  if (!stopping && search) await run('./node_modules/.bin/ng', ['build', '--configuration', 'search-qualification'], { cwd: frontend });
  else if (!stopping) await run('npm', ['run', 'build'], { cwd: frontend });
  if (stopping) throw stopped;
  const certificate = await readFile(cert);
  const pin = createHash('sha256').update(new X509Certificate(certificate).publicKey.export({
    type: 'spki', format: 'der',
  })).digest('base64');
  server = createServer({ key: await readFile(key), cert: certificate }, async (req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    try {
      const path = decodeURIComponent(new URL(req.url, 'https://127.0.0.1').pathname);
      const cart = path === '/api/v1/checkout' || path === '/api/v1/purchase' || /^\/api\/v1\/cart(?:\/(?:bootstrap|operations|reconcile))?$/.test(path);
      if (req.method !== 'GET' && !(cart && req.method === 'POST')) { res.writeHead(405).end(); return; }
      const searchCall = search && path === '/api/v1/search/products';
      const navigationCall = search && path === '/api/v1/search/categories';
      if (cart || searchCall || navigationCall || path === '/api/v1/products' || path.startsWith('/api/v1/products/')) {
        if (req.method === 'POST' && !/^[1-9]\d{0,3}$/.test(req.headers['content-length'] ?? '')) {
          res.writeHead(413).end(); return;
        }
        if (searchCall || navigationCall) {
          res.removeHeader('Cache-Control');
          if (req.headers.cookie || req.headers.authorization || req.headers.referer || req.headers['x-correlation-id']
              || req.headers['cache-control'] !== 'no-store') {
            res.writeHead(400).end();
            return;
          }
          if (searchCall) searchCalls++;
        }
        if (!backendPort) { res.writeHead(503).end(); return; }
        const headers = { accept: req.headers.accept, 'x-correlation-id': req.headers['x-correlation-id'] };
        if (cart) {
          for (const name of ['origin', 'cookie', 'content-type', 'content-length', 'x-xsrf-token']) {
            headers[name] = req.headers[name];
          }
        }
        for (const key of Object.keys(headers)) if (!headers[key]) delete headers[key];
        const hold = searchCall && new URL(req.url, 'https://127.0.0.1')
          .searchParams.get('q')?.startsWith('obsolete-');
        const trial = hold ? searchCalls : null;
        const call = upstream({ hostname: '127.0.0.1', port: backendPort, path: req.url, method: req.method, headers }, result => {
          if (price && navigationCall && existsSync(join(state, 'category-hold'))) {
            // Delay only delivery of the genuine backend response for the loading-state check.
            void (async () => {
              const chunks = [];
              for await (const chunk of result) chunks.push(chunk);
              const deadline = performance.now() + 10000;
              while (existsSync(join(state, 'category-hold')) && performance.now() < deadline) await delay(20);
              res.writeHead(result.statusCode, result.headers).end(Buffer.concat(chunks));
            })().catch(() => res.destroy());
            return;
          }
          if (!hold) {
            res.writeHead(result.statusCode, result.headers);
            result.pipe(res);
            return;
          }
          // Hold only delivery. The upstream Search completes and its response is never substituted.
          void (async () => {
            const chunks = [];
            for await (const chunk of result) chunks.push(chunk);
            await writeFile(join(state, 'search-held'), String(trial));
            const deadline = performance.now() + (interactive ? 120000 : 10000);
            while (!res.destroyed && performance.now() < deadline
                && !(await stat(join(state, 'release-search-' + trial)).catch(() => null))) await delay(20);
            if (!res.destroyed) res.writeHead(result.statusCode, result.headers).end(Buffer.concat(chunks));
            await writeFile(join(state, 'search-hold-finished-' + trial), res.destroyed ? 'cancelled' : 'delivered');
          })().catch(() => res.destroy());
        });
        call.on('error', () => res.writeHead(502).end());
        res.on('close', () => call.destroy());
        req.pipe(call);
        return;
      }
      const searchMedia = search && /^\/demo-media\/(search-fixture-[0-9]{2}-art-0\.png)$/.exec(path);
      const priceMedia = price && /^\/demo-media\/(price-fixture-[a-z0-9-]+-art-[0-2]\.png)$/.exec(path);
      const media = searchMedia || priceMedia || /^\/demo-media\/(demo-(?:coat|scarf|purchase)-art-[0-2]\.png)$/.exec(path);
      const file = media ? join(state, media[1]) : resolve(root, '.' + (extname(path) ? path : '/index.html'));
      if (!media && !file.startsWith(root + '/')) { res.writeHead(404).end(); return; }
      if (!(await stat(file)).isFile()) { res.writeHead(404).end(); return; }
      res.setHeader('Content-Type', ({ '.html': 'text/html', '.js': 'text/javascript',
        '.css': 'text/css', '.png': 'image/png' })[extname(file)] ?? 'application/octet-stream');
      const stream = createReadStream(file);
      res.on('close', () => stream.destroy());
      stream.on('error', () => res.destroy());
      stream.pipe(res);
    } catch {
      res.writeHead(404).end();
    }
  });
  const listening = once(server, 'listening');
  server.listen(0, '127.0.0.1');
  await listening;
  const url = `https://127.0.0.1:${server.address().port}`;
  // Only toolchain and local Docker discovery reach the test worker. In particular,
  // inherited Spring, datasource and Flyway overrides cannot select another database.
  const localTools = Object.fromEntries(Object.entries(process.env).filter(([name]) =>
    ['PATH', 'HOME', 'JAVA_HOME', 'TMPDIR', 'GRADLE_USER_HOME', 'COMMERCIAL_PURCHASE_SCENARIO'].includes(name)));
  backend = run('./gradlew', ['--offline', '--no-daemon', '--dependency-verification=strict', 'commercialDemo',
    ...(search ? ['--tests', '*ControlledProductPublicationIntegrationTest.serveIsolatedSearchDemo']
      : ['--tests', '*ControlledProductPublicationIntegrationTest.serveIsolatedCommercialDemo'])], {
    cwd: resolve(frontend, '../backend'), detached: true,
    env: { ...localTools, COMMERCIAL_CART_SECRET: cartSecret, COMMERCIAL_CART_BOOTSTRAP_LIFETIME: cartBootstrapLifetime, COMMERCIAL_DEMO_STATE: state, COMMERCIAL_DEMO_PORT: String(server.address().port),
      ...(price ? { COMMERCIAL_PRICE_BROWSER: 'true' } : {}),
      ...(interactive ? { COMMERCIAL_SEARCH_REVIEW_SECONDS: String(sessionSeconds) } : {}) },
  }).then(() => { stopping = true; }, failure => { stopping = true; return failure; });
  while (!stopping && Date.now() - started < 180000) {
    const port = await readFile(join(state, 'backend-port'), 'utf8').catch(() => '');
    if (/^[1-9]\d{0,4}$/.test(port) && Number(port) <= 65535) {
      backendPort = Number(port);
      break;
    }
    await delay(250);
  }
  if (!backendPort && !(interactive && stopping)) {
    throw (stopping && await backend) || new Error('Commercial backend readiness timed out');
  }
  if (!backendPort) throw stopped;
  console.log(`Storefront: ${url}\nBackend: http://127.0.0.1:${backendPort}\nChrome SPKI: ${pin}`);
  if (interactive) {
    await writeFile(join(state, 'cart-access'), cartSecret, { mode: 0o600 });
    await writeFile(join(state, 'review.json'), JSON.stringify({ url, pin }), { mode: 0o600 });
    const quotedState = "'" + state.replaceAll("'", "'\\''") + "'";
    console.log(`Private controls: ${state}\nexport SEARCH_STATE=${quotedState}`);
    console.log('Launch pinned disposable Chrome: node scripts/search-review-controls.mjs "$SEARCH_STATE" chrome');
    console.log(`Session limit: ${sessionSeconds} seconds. Ctrl+C stops the fixture and removes its profile.`);
    const deadline = performance.now() + sessionSeconds * 1000;
    while (!stopping && performance.now() < deadline) {
      if (await unlink(join(state, 'launch-chrome')).then(() => true, failure => {
        if (failure.code !== 'ENOENT') throw failure;
        return false;
      })) {
        if (!browser || browser.exitCode !== null || browser.signalCode !== null) {
          browser = spawn(process.env.CHROME_BIN ?? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', [
            `--user-data-dir=${join(state, 'chrome-profile')}`,
            `--ignore-certificate-errors-spki-list=${pin}`,
            '--no-first-run', url,
          ], { detached: true, stdio: 'ignore' });
          browser.once('error', () => {
            console.error('Could not launch disposable Chrome. Check CHROME_BIN.');
            browser = undefined;
          });
        }
      }
      await delay(100);
    }
    if (!stopping || await stat(join(state, 'search-session-expired')).catch(() => null)) {
      console.log('Search review session expired.');
    }
  } else if (search || flags[0] === '--verify') {
    await run(process.execPath, ['scripts/verify-accessibility.mjs', ...(search ? ['--search-integrated'] : []), ...(price ? ['--price-integrated'] : [])], {
      cwd: frontend, env: { ...process.env, COMMERCIAL_CART_SECRET: cartSecret, COMMERCIAL_DEMO_URL: url,
        COMMERCIAL_DEMO_SPKI: pin, COMMERCIAL_DEMO_STATE: state,
        ...(priceEvidence ? { PRICE_BROWSER_EVIDENCE: priceEvidence } : {}) },
    });
  } else {
    console.log(`One-time Cart access code: ${cartSecret}. Enter it on /cart within the 10-minute fixture window.`);
    console.log('Use a disposable Chrome profile and --ignore-certificate-errors-spki-list with the printed pin. Ctrl+C stops the demo.');
    while (!stopping) await delay(250);
  }
} catch (failure) {
  if (failure !== stopped) throw failure;
} finally {
  await writeFile(join(state, 'stop'), '');
  server?.close();
  let watchdog;
  if (interactive) {
    stopping = true;
    server?.closeAllConnections();
    signalGroup(browser, 'SIGTERM');
    watchdog = setTimeout(() => signalGroup(backendChild, 'SIGKILL'), 15000);
  }
  try {
    const failure = await backend;
    if (failure instanceof Error) throw failure;
  } finally {
    clearTimeout(watchdog);
    if (interactive) signalGroup(browser, 'SIGKILL');
    await rm(state, { recursive: true, force: true });
  }
}
