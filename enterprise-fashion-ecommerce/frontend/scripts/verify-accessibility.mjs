// Bounded real-browser checks using Chrome's DevTools pipe; no added dependencies.
import { spawn } from 'node:child_process';
import { createServer } from 'node:http';
import { mkdtemp, readFile, readdir, rm, stat, unlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { setTimeout as delay } from 'node:timers/promises';
import { join, resolve, extname } from 'node:path';
import assert from 'node:assert/strict';

const priceIntegrated = process.argv.includes('--price-integrated');
const searchIntegrated = process.argv.includes('--search-integrated');
const searchQualification = process.argv.includes('--search-qualification');
const root = resolve(searchQualification ? 'dist/search-qualification/browser' : 'dist/storefront/browser');
let searchRequests = 0;
let searchPrivate = true;
const searchCursor = 'synthetic_cursor_marker';
const searchQuery = 'synthetic linen + café';
const searchName = '<b>Fixture linen</b>';
let assetFailure;
// Synthetic catalogue responses only: these checks do not contact a real backend.
let catalogueFixture = { status: 503, body: null };
let catalogueRelease;
let catalogueRequestCount = 0;
let commercialFixtureCalls = 0;
const server = createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://localhost');
    const pathname = decodeURIComponent(url.pathname);
    if (searchQualification && pathname === '/api/v1/search/products') {
      searchRequests++;
      searchPrivate &&= !req.headers.cookie && !req.headers.referer && !req.headers['x-correlation-id']
        && req.headers['cache-control'] === 'no-store' && url.searchParams.get('pageSize') === '20';
      const term = url.searchParams.get('q');
      const cursor = url.searchParams.get('cursor');
      const matched = term === searchQuery;
      const status = term === 'synthetic unavailable' ? 503 : cursor === searchCursor ? 409 : 200;
      const body = status === 200
        ? { items: matched ? Array.from({ length: 20 }, (_, index) => ({
          productId: 'fixture-' + String(index).padStart(2, '0'), name: index === 0 ? searchName : 'Fixture product',
        })) : [], pageSize: 20, nextCursor: matched ? searchCursor : null,
        source: 'PRODUCT', coverage: 'COMPLETE', currentness: 'REVALIDATED_FOR_RESPONSE' }
        : { type: 'about:blank', title: 'Synthetic diagnostic', status,
          code: status === 409 ? 'SEARCH_RESTART_REQUIRED' : 'SEARCH_UNAVAILABLE', correlationId: 'browser-fixture' };
      res.writeHead(status, { 'Content-Type': status === 200 ? 'application/json' : 'application/problem+json',
        'Cache-Control': 'no-store', 'X-Correlation-ID': 'browser-fixture', 'Referrer-Policy': 'no-referrer' });
      res.end(JSON.stringify(body));
      return;
    }
    if (pathname === '/api/v1/products') {
      catalogueRequestCount++;
      const fixture = catalogueFixture;
      if (catalogueRelease) await catalogueRelease;
      res.writeHead(fixture.status, { 'Content-Type': fixture.status === 503 && fixture.body !== null ? 'application/problem+json' : 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'browser-fixture' });
      res.end(JSON.stringify(fixture.body));
      return;
    }
    if (pathname === '/api/v1/products/fixture-product/variants/fixture-variant/commercial-detail') {
      const retry = ++commercialFixtureCalls > 1;
      res.writeHead(retry ? 200 : 503, { 'Content-Type': retry ? 'application/json' : 'application/problem+json',
        'Cache-Control': 'no-store', 'X-Correlation-ID': 'browser-fixture' });
      res.end(JSON.stringify(retry ? { productId: 'fixture-product', variantId: 'fixture-variant',
        basePrice: { status: 'CURRENT', amount: 125.5, currency: 'ZAR' }, availability: 'UNAVAILABLE' }
        : { type: 'about:blank', status: 503, title: 'Service Unavailable', correlationId: 'browser-fixture' }));
      return;
    }
    if (pathname === '/api/v1/products/fixture-product') {
      res.writeHead(200, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store',
        'X-Correlation-ID': 'browser-fixture' });
      res.end(JSON.stringify(catalogueFixture.body.items[0]));
      return;
    }
    const path = resolve(root, '.' + pathname);
    if (!path.startsWith(root + '/') && path !== root) { res.writeHead(403).end(); return; }
    // Local SPA fallback only; this does not select a hosting configuration.
    const file = extname(path) ? path : join(root, 'index.html');
    if (assetFailure && file === assetFailure.file) {
      const failure = assetFailure;
      failure.started();
      await failure.release;
      assetFailure = undefined;
      res.writeHead(503).end('test-only asset failure detail');
      return;
    }
    const data = await readFile(file);
    res.setHeader('Content-Type', ({ '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css' })[extname(file)] ?? 'application/octet-stream');
    res.end(data);
  } catch { res.writeHead(404).end(); }
});
await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
const demoUrl = process.env.COMMERCIAL_DEMO_URL;
const demoPin = process.env.COMMERCIAL_DEMO_SPKI;
if (demoUrl && (!/^https:\/\/127\.0\.0\.1:[0-9]{4,5}$/.test(demoUrl) || !/^[A-Za-z0-9+/]{43}=$/.test(demoPin ?? ''))) {
  throw new Error('Expected a loopback demo URL and a certificate SPKI pin');
}
const base = demoUrl ?? `http://127.0.0.1:${server.address().port}`;
const profile = await mkdtemp(join(tmpdir(), 'storefront-a11y-'));
const chrome = spawn(process.env.CHROME_BIN || 'google-chrome', [
  '--headless', '--disable-gpu', '--no-first-run', '--remote-debugging-pipe',
  ...(demoUrl ? [`--ignore-certificate-errors-spki-list=${demoPin}`] : []),
  `--user-data-dir=${profile}`, 'about:blank',
], { stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe'] });
let sequence = 0;
let buffer = '';
const pending = new Map();
const eventWaiters = new Map();
const integratedRequests = new Map();
const integratedNavigation = new Map();
const integratedCheckout = new Map();
const browserDiagnostics = [];
chrome.on('error', error => { for (const p of pending.values()) p.reject(error); });
chrome.stdio[4].on('data', chunk => {
  buffer += chunk.toString();
  let end;
  while ((end = buffer.indexOf('\0')) >= 0) {
    const message = JSON.parse(buffer.slice(0, end)); buffer = buffer.slice(end + 1);
    if (searchIntegrated && message.sessionId === session) {
      const data = message.params;
      if (message.method === 'Network.requestWillBeSent') {
        const url = new URL(data.request.url);
        if (url.pathname === '/api/v1/search/products') integratedRequests.set(data.requestId, { url, method: data.request.method });
        if (url.pathname === '/api/v1/search/categories') integratedNavigation.set(data.requestId, { url, method: data.request.method });
        if (url.pathname === '/api/v1/checkout') integratedCheckout.set(data.requestId, { url, method: data.request.method });
      } else if (message.method === 'Network.responseReceived') {
        const request = integratedRequests.get(data.requestId) ?? integratedNavigation.get(data.requestId)
          ?? integratedCheckout.get(data.requestId);
        if (request) request.response = data.response;
      } else if (message.method === 'Network.loadingFinished') {
        const request = integratedRequests.get(data.requestId) ?? integratedNavigation.get(data.requestId)
          ?? integratedCheckout.get(data.requestId);
        if (request) request.complete = true;
      } else if (message.method === 'Runtime.consoleAPICalled' || message.method === 'Runtime.exceptionThrown') {
        browserDiagnostics.push(JSON.stringify(data));
      }
    }
    const waiter = eventWaiters.get(message.method);
    if (waiter && message.sessionId === session) {
      eventWaiters.delete(message.method);
      waiter();
    }
    const request = pending.get(message.id);
    if (request) {
      pending.delete(message.id);
      message.error ? request.reject(new Error(JSON.stringify(message.error))) : request.resolve(message.result);
    }
  }
});
function command(method, params = {}, sessionId) {
  return new Promise((resolve, reject) => {
    const id = ++sequence;
    const timer = setTimeout(() => { pending.delete(id); reject(new Error(`Timed out: ${method}`)); }, 15000);
    pending.set(id, { resolve: value => { clearTimeout(timer); resolve(value); }, reject: error => { clearTimeout(timer); reject(error); } });
    chrome.stdio[3].write(JSON.stringify({ id, method, params, sessionId }) + '\0');
  });
}
let session;
async function evaluate(expression) {
  const result = await command('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true }, session);
  assert.equal(result.exceptionDetails, undefined, JSON.stringify(result.exceptionDetails));
  return result.result.value;
}
async function ready(heading) {
  await evaluate(`new Promise((resolve, reject) => {
    const matches = () => document.querySelector('h1')?.textContent === ${JSON.stringify(heading)};
    if (matches()) { resolve(true); return; }
    const observer = new MutationObserver(() => { if (matches()) { observer.disconnect(); clearTimeout(timer); resolve(true); } });
    const timer = setTimeout(() => { observer.disconnect(); reject(new Error('Route did not render: ' + location.pathname + ' active=' + document.activeElement.tagName + ' heading=' + document.querySelector('h1')?.textContent)); }, 10000);
    observer.observe(document, { subtree: true, childList: true, characterData: true });
  })`);
}
function nextEvent(method) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => { eventWaiters.delete(method); reject(new Error(`Timed out: ${method}`)); }, 15000);
    eventWaiters.set(method, () => { clearTimeout(timer); resolve(); });
  });
}
async function checkContext(heading, title, current) {
  await ready(heading);
  assert.equal(await evaluate('document.title'), title);
  assert.equal(await evaluate('document.activeElement.id'), 'main-content');
  assert.equal(await evaluate('document.querySelectorAll("main").length'), 1);
  assert.equal(await evaluate('document.querySelector("nav a").getAttribute("aria-current")'), current);
  assert.equal(await evaluate('document.querySelector("[role=status]").textContent'), '');
  assert.equal(await evaluate('document.querySelector("[role=alert]").textContent'), '');
}
async function key(key, code, virtualKey, modifiers = 0) {
  for (const type of ['keyDown', 'keyUp']) {
    await command('Input.dispatchKeyEvent', { type, key, code, windowsVirtualKeyCode: virtualKey, modifiers, ...(type === 'keyDown' && key === 'Enter' ? { text: '\r' } : {}) }, session);
  }
}
async function waitFor(condition) {
  await evaluate(`new Promise((resolve, reject) => {
    const deadline = performance.now() + 10000;
    function check() {
      if (${condition}) resolve(true);
      else if (performance.now() > deadline) reject(new Error('Expected browser state was not observed: ' + location.pathname + ' ' + document.querySelector('main')?.innerText.slice(0, 300)));
      else requestAnimationFrame(check);
    }
    check();
  })`);
}
async function checkSemantics() {
  const { nodes } = await command('Accessibility.getFullAXTree', {}, session);
  const exposed = nodes.filter(node => !node.ignored);
  assert.equal(exposed.filter(node => node.role?.value === 'main').length, 1);
  assert.equal(exposed.filter(node => node.role?.value === 'heading' && node.properties?.some(p => p.name === 'level' && p.value.value === 1)).length, 1);
  assert.ok(exposed.filter(node => node.role?.value === 'link').every(node => node.name?.value?.trim()));
  assert.equal(await evaluate(`document.documentElement.lang`), 'en');
  assert.equal(await evaluate(`(() => { const link = document.querySelector('a.skip-link'); return link.hash === '#main-content' && link.pathname === location.pathname && link.search === location.search; })()`), true);
  assert.equal(await evaluate(`document.querySelectorAll('a.skip-link').length`), 1);
  assert.equal(await evaluate(`[...document.querySelectorAll('[role="status"], [role="alert"]')].filter(el => el.textContent.trim()).length <= 1`), true);
}
async function checkFocusedLink() {
  const result = await evaluate(`(() => {
    const el = document.activeElement;
    const s = getComputedStyle(el);
    const r = el.getBoundingClientRect();
    const ring = Math.max(0, parseFloat(s.outlineWidth) + parseFloat(s.outlineOffset));
    const points = [...el.getClientRects()].map(rect => [rect.left + rect.width / 2, rect.top + rect.height / 2]);
    return {
      link: el.tagName === 'A',
      outline: s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) > 0,
      contained: r.left - ring >= 0 && r.top - ring >= 0 && r.right + ring <= innerWidth && r.bottom + ring <= innerHeight,
      unobscured: points.every(([x, y]) => el.contains(document.elementFromPoint(x, y))),
      text: el.textContent.trim(),
      bounds: { left: r.left, top: r.top, right: r.right, bottom: r.bottom, ring, width: innerWidth, height: innerHeight },
    };
  })()`);
  assert.equal(result.link, true, JSON.stringify(result));
  assert.equal(result.outline, true, JSON.stringify(result));
  assert.equal(result.contained, true, `Focus outline clipped: ${JSON.stringify(result)}`);
  assert.equal(result.unobscured, true, `Focused link obscured: ${JSON.stringify(result)}`);
}
async function signalDemo(requestFile, evidenceFile) {
  const state = process.env.COMMERCIAL_DEMO_STATE;
  await writeFile(join(state, requestFile), '', { flag: 'wx' });
  const deadline = performance.now() + 10000;
  while (!(await stat(join(state, evidenceFile)).catch(() => null))) {
    assert.ok(performance.now() < deadline, 'Expected committed fixture operation');
    await delay(100);
  }
}

async function verifyCartDemo() {
  const button = label => `[...document.querySelectorAll('main button')].find(b => b.textContent.trim() === ${JSON.stringify(label)})`;
  const click = async label => {
    await waitFor(`!!${button(label)} && !${button(label)}.disabled`);
    await evaluate(`${button(label)}.focus()`);
    await key('Enter', 'Enter', 13);
  };
  const page = path => command('Page.navigate', {url: base + path}, session);
  const select = async id => {
    await waitFor("document.querySelector('#product-variant') !== null");
    await evaluate(`(() => {
      const control = document.querySelector('#product-variant');
      control.value = ${JSON.stringify(id)};
      control.dispatchEvent(new Event('change', {bubbles: true}));
    })()`);
  };
  await page('/cart');
  await ready('Cart');
  await waitFor("document.querySelector('#cart-access') !== null");
  const secret = process.env.COMMERCIAL_CART_SECRET;
  assert.match(secret ?? '', /^[a-f0-9]{64}$/);
  await evaluate(`(() => {
    const input = document.querySelector('#cart-access');
    input.value = ${JSON.stringify(secret)};
    input.dispatchEvent(new Event('input', {bubbles:true}));
  })()`);
  await click('Open controlled Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('Your Cart is empty.')");
  await page('/products/demo-coat');
  await ready('Harbour Wool Coat');
  await select('demo-coat-m');
  await click('Add to Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('Cart change confirmed.')");
  await click('Add to Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('item already exists')");
  await page('/cart');
  await ready('Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('Saved intended quantity: 1')");
  await evaluate("document.querySelector('#quantity-0').value = '3'");
  await command('Network.setBlockedURLs', {urls: ['*/api/v1/cart/operations']}, session);
  await click('Update quantity');
  await waitFor("document.querySelector('main')?.textContent.includes('Cart change is unconfirmed')");
  await command('Network.setBlockedURLs', {urls: []}, session);
  await click('Check Cart operation');
  await waitFor("document.querySelector('main')?.textContent.includes('Saved intended quantity: 3')");
  await page('/cart');
  await waitFor("document.querySelector('main')?.textContent.includes('Saved intended quantity: 3')");
  await page('/products/demo-coat');
  await ready('Harbour Wool Coat');
  await select('demo-coat-l');
  await click('Add to Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('Cart change confirmed.')");
  await page('/cart');
  await ready('Cart');
  await waitFor("document.querySelectorAll('main li').length === 2");
  await waitFor("document.querySelector('main')?.textContent.includes('Out of stock')");
  await signalDemo('change-demo-coat-commercial', 'coat-commercial-changed');
  await click('Refresh Cart observations');
  await waitFor("document.querySelector('main')?.textContent.includes('1\u00a0275,75')"
    + " && [...document.querySelectorAll('main li')].every(line => line.textContent.includes('In stock'))");
  await page('/checkout');
  await ready('Controlled Checkout');
  await click('Begin Checkout');
  await waitFor("document.querySelector('main')?.textContent.includes('Review and acknowledge')");
  await click('Acknowledge Base Prices');
  await waitFor("document.querySelector('main')?.textContent.includes('Controlled readiness confirmed')");
  await page('/checkout');
  await waitFor("document.querySelector('main')?.textContent.includes('Controlled readiness confirmed')");
  await click('Cancel Checkout');
  await waitFor("document.querySelector('main')?.textContent.includes('No unresolved holds remain')");
  await click('Begin another Checkout');
  await waitFor("document.querySelector('main')?.textContent.includes('Review and acknowledge')");
  await click('Acknowledge Base Prices');
  await waitFor("document.querySelector('main')?.textContent.includes('Controlled readiness confirmed')");
  await signalDemo('withdraw-demo-coat', 'coat-withdrawn');
  await click('Check current Checkout');
  await waitFor("document.querySelector('main')?.textContent.includes('Product eligibility was lost. Checkout ended. No unresolved holds remain.')");
  console.log('PASS: real Checkout acknowledgement, two holds, refresh, cancellation and withdrawal compensation');
  await page('/cart');
  await ready('Cart');
  await click('Refresh Cart observations');
  await waitFor("[...document.querySelectorAll('main li')].filter(line => line.textContent.includes('Product details not confirmed')).length === 2"
    + " && !document.querySelector('main')?.textContent.includes('In stock')");
  for (const variant of ['demo-coat-l', 'demo-coat-m']) {
    const remove = `document.querySelector('button[aria-label="Remove ${variant}"]')`;
    await waitFor(`!!${remove} && !${remove}.disabled`);
    await evaluate(`${remove}.focus()`);
    await key('Enter', 'Enter', 13);
    await waitFor(`${remove} === null`);
    assert.equal(await evaluate("document.activeElement.textContent.trim()"), 'Cart');
  }
  await waitFor("document.querySelector('main')?.textContent.includes('Your Cart is empty.')");
  console.log('PASS: real PostgreSQL Cart bootstrap, distinct Variants, duplicate rejection, quantity replacement, reload and keyboard removal');
  await signalDemo('prepare-demo-purchase', 'purchase-prepared');
  await page('/products/demo-purchase');
  await ready('Purchase Fixture Scarf');
  await select('demo-purchase-one');
  await click('Add to Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('Cart change confirmed.')");
  await page('/checkout');
  await click('Begin Checkout');
  await waitFor("document.querySelector('main')?.textContent.includes('Review and acknowledge')");
  await click('Acknowledge Base Prices');
  await waitFor("document.querySelector('main')?.textContent.includes('Payable amount ZAR 125.50')");
  await evaluate(`(() => {
    const button = [...document.querySelectorAll('main button')].find(v =>
      v.textContent.trim() === 'Acknowledge total and submit synthetic Payment');
    button.click();
    button.click();
  })()`);
  const scenario = process.env.COMMERCIAL_PURCHASE_SCENARIO ?? 'SUCCESS';
  const expected = scenario === 'DECLINE' ? 'Synthetic Payment declined.'
    : scenario === 'PENDING' ? 'Synthetic Payment pending.'
    : scenario === 'POST_PAYMENT_EXPIRED' ? 'Purchase outcome could not be confirmed.' : 'Order confirmed.';
  const outcome = "document.querySelector('main')?.textContent.includes(" + JSON.stringify(expected) + ")";
  await waitFor(outcome);
  const orderReference = "[...document.querySelectorAll('main p')].find(p => p.textContent.includes('Order reference'))?.textContent ?? null";
  const order = await evaluate(orderReference);
  assert.equal(order !== null, scenario === 'SUCCESS');
  await page('/checkout');
  await waitFor(outcome);
  await click('Check original purchase');
  await waitFor(outcome);
  assert.equal(await evaluate(orderReference), order);
  await signalDemo('verify-demo-purchase', 'purchase-verified');
  console.log('PASS: exact final amount, synthetic Payment ' + scenario + ', duplicate-submit exclusion and refresh recovery');
}

async function verifyCommercialDemo() {
  const coat = 'a[href="/products/demo-coat"]';
  const scarf = 'a[href="/products/demo-scarf"]';
  await waitFor(`document.querySelector('${coat}') && document.querySelector('${scarf}')`);
  await evaluate(`document.querySelector('${coat}').focus()`);
  await key('Enter', 'Enter', 13);
  await ready('Harbour Wool Coat');
  const select = async id => {
    await evaluate(`(() => {
      const control = document.querySelector('#product-variant');
      control.focus();
      control.value = ${JSON.stringify(id)};
      control.dispatchEvent(new Event('change', { bubbles: true }));
    })()`);
  };
  const panel = "document.querySelector('.commercial [role=status]').textContent";
  const rendered = name => `[...document.querySelectorAll('.media img')].some(image => image.complete && image.naturalWidth > 0 && image.alt.includes('${name}'))`;
  await waitFor(rendered('illustration'));
  await select('demo-coat-m');
  await waitFor(`${panel}.includes('1\u00a0250,50') && ${panel}.includes('In stock') && ${rendered('medium illustration')}`);
  assert.equal(await evaluate('document.activeElement.id'), 'product-variant');
  await select('demo-coat-l');
  await waitFor(`${panel}.includes('1\u00a0399,25') && ${panel}.includes('Out of stock') && ${rendered('large illustration')}`);
  assert.equal(await evaluate(rendered('medium illustration')), false);
  await select('demo-coat-xl');
  await waitFor(`${panel}.includes('Base Price temporarily unavailable')
    && ${panel}.includes('Availability temporarily unavailable')`);
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Retry commercial details');
  await key('Enter', 'Enter', 13);
  await waitFor(`${panel}.includes('Availability temporarily unavailable')`);
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Retry commercial details');
  await select('demo-coat-m');
  await select('demo-coat-l');
  await waitFor(`${panel}.includes('1 399,25') && ${panel}.includes('Out of stock')`);
  const loaded = nextEvent('Page.loadEventFired');
  await command('Page.reload', {}, session);
  await loaded;
  await ready('Harbour Wool Coat');
  assert.equal(await evaluate("document.querySelector('#product-variant').value"), '');
  await select('demo-coat-m');
  await waitFor(`${panel}.includes('1\u00a0250,50') && ${panel}.includes('In stock')`);
  await command('Network.enable', {}, session);
  await command('Network.setBlockedURLs', {
    urls: ['*/api/v1/products/demo-coat/variants/demo-coat-l/commercial-detail'],
  }, session);
  await select('demo-coat-l');
  await waitFor(`${panel}.includes('Commercial details could not be verified')`);
  assert.equal(await evaluate(`${panel}.includes('1 250,50')`), false);
  await command('Network.setBlockedURLs', { urls: [] }, session);
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Retry commercial details');
  await key('Enter', 'Enter', 13);
  await waitFor(`${panel}.includes('1 399,25') && ${panel}.includes('Out of stock')`);
  console.log('PASS: browser-blocked transport with keyboard retry against the real endpoint');
  await evaluate(`[...document.querySelectorAll('main a')].find(link => link.textContent === 'Back to Catalogue').click()`);
  await waitFor(`document.querySelector('${scarf}')`);
  await evaluate(`document.querySelector('${scarf}').click()`);
  await ready('Dune Woven Scarf');
  await select('demo-scarf-one');
  await waitFor(`${panel}.includes('Base Price not confirmed') && ${panel}.includes('Availability not confirmed')`);
  await signalDemo('withdraw-demo-scarf', 'scarf-withdrawn');
  await select('');
  await select('demo-scarf-one');
  await ready('Product details');
  await waitFor("document.querySelector('main').textContent.includes('Product not found.')");
  assert.equal(await evaluate("document.querySelector('.commercial')"), null);
  console.log('PASS: real Chrome → Angular → Spring Boot → PostgreSQL catalogue, exact variants, media, refresh and unconfirmed commercial facts');
}

async function verifySearchQualification() {
  await ready('Welcome to the storefront');
  await evaluate("document.cookie = 'fixture=synthetic; path=/'; "
    + "Array.from(document.querySelectorAll('main a')).find(link => link.pathname === '/search').focus()");
  await key('Enter', 'Enter', 13);
  await ready('Search products');
  assert.equal(await evaluate('location.pathname + location.search'), '/search');
  assert.equal(await evaluate('document.activeElement.id'), 'main-content');
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate('document.activeElement.id'), 'product-search-query');
  assert.equal(await evaluate('document.activeElement.labels[0].textContent'), 'Search term');
  assert.equal(await evaluate('getComputedStyle(document.activeElement).outlineStyle'), 'solid');
  await key('Enter', 'Enter', 13);
  await waitFor("document.querySelector('main section [role=alert]').textContent.includes('Enter a search term')");
  assert.equal(searchRequests, 0);
  await command('Input.insertText', { text: searchQuery }, session);
  assert.equal(searchRequests, 0);
  await key('Enter', 'Enter', 13);
  await waitFor("document.querySelector('main section [role=status]').textContent === '20 products on this page.'");
  assert.equal(searchRequests, 1);
  assert.equal(await evaluate("document.querySelector('main ul a').textContent"), searchName);
  assert.equal(await evaluate("document.querySelector('main ul a').getAttribute('href')"), '/products/fixture-00');
  assert.equal(await evaluate("document.querySelector('main ul a').children.length"), 0);
  await evaluate("Array.from(document.querySelectorAll('button')).find(button => button.textContent === 'Show next products').focus()");
  await key('Enter', 'Enter', 13);
  await waitFor("document.querySelector('main section [role=alert]').textContent.includes('have changed')");
  assert.equal(await evaluate('document.activeElement.id'), 'search-results-heading');
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Restart Search');
  await key('Enter', 'Enter', 13);
  await waitFor("document.querySelector('main section [role=status]').textContent === '20 products on this page.'");
  assert.equal(searchRequests, 3);

  for (const [term, feedback] of [['synthetic empty', 'No products match'],
    ['synthetic unavailable', 'temporarily unavailable']]) {
    await evaluate("(() => { const field = document.querySelector('input[type=search]'); field.focus(); field.select(); })()");
    await command('Input.insertText', { text: term }, session);
    await key('Enter', 'Enter', 13);
    await waitFor("document.querySelector('main').textContent.includes(" + JSON.stringify(feedback) + ")");
  }
  assert.equal(searchRequests, 5);
  assert.equal(searchPrivate, true);
  assert.equal(await evaluate('location.pathname + location.search'), '/search');
  assert.equal(await evaluate('localStorage.length + sessionStorage.length'), 0);
  assert.equal(await evaluate("document.querySelector('meta[name=referrer]').content"), 'no-referrer');
  await command('Emulation.setDeviceMetricsOverride', { width: 320, height: 720, deviceScaleFactor: 1, mobile: true }, session);
  assert.equal(await evaluate('document.documentElement.scrollWidth <= innerWidth'), true);
  console.log('PASS: synthetic Search keyboard submission, safe links, restart focus, empty/unavailable, credential omission and responsive layout');
}

async function verifyIntegratedSearch() {
  assert.ok(demoUrl && process.env.COMMERCIAL_DEMO_STATE);
  const state = process.env.COMMERCIAL_DEMO_STATE;
  const term = 'CAFE\u0301 %+ searchqa7np';
  const searchPath = '/api/v1/search/products';
  const field = "document.querySelector('#product-search-query')";
  const status = "document.querySelector('main section [role=status]').textContent";
  const feedback = "document.querySelector('#search-feedback').textContent";
  const links = () => evaluate("Array.from(document.querySelectorAll('main ul a'), a => a.pathname)");
  const id = index => '/products/search-fixture-' + String(index).padStart(2, '0');
  const expected = (first, length) => Array.from({ length }, (_, index) => id(first + index));
  const count = () => integratedRequests.size;
  const verifyPrivate = (payload, marker) => assert.equal(payload.includes(marker), false, 'Search marker leaked');
  const waitState = async name => {
    const deadline = performance.now() + 10000;
    while (!(await stat(join(state, name)).catch(() => null))) {
      assert.ok(performance.now() < deadline, 'Missing controlled Search fixture evidence: ' + name);
      await delay(20);
    }
    return readFile(join(state, name), 'utf8');
  };
  const send = async query => {
    await evaluate(field + '.focus(); ' + field + '.select()');
    await command('Input.insertText', { text: query }, session);
    await key('Enter', 'Enter', 13);
  };
  const pushButton = async label => {
    const expression = "Array.from(document.querySelectorAll('main button')).find(button => button.textContent.trim() === "
      + JSON.stringify(label) + ")";
    await waitFor(`!!${expression} && !${expression}.disabled`);
    await evaluate(expression + '.focus()');
    await key('Enter', 'Enter', 13);
  };
  const observe = async (index, code) => {
    const deadline = performance.now() + 5000;
    let entry;
    do {
      entry = Array.from(integratedRequests.entries())[index];
      if (entry?.[1].response && entry[1].complete) break;
      assert.ok(performance.now() < deadline, 'Search response not observed');
      await delay(10);
    } while (true);
    assert.equal(entry[1].response.status, code);
    const headers = Object.fromEntries(Object.entries(entry[1].response.headers)
      .map(([name, value]) => [name.toLowerCase(), value]));
    assert.equal(headers['cache-control'], 'no-store');
    assert.equal(headers['set-cookie'], undefined);
    assert.match(headers['x-correlation-id'], /^[a-f0-9-]{36}$/);
    const wire = await command('Network.getResponseBody', { requestId: entry[0] }, session);
    return { url: entry[1].url, body: JSON.parse(wire.body), correlation: headers['x-correlation-id'] };
  };

  await ready('Welcome to the storefront');
  await evaluate("document.cookie = 'search_fixture=synthetic; path=/; Secure'; "
    + "Array.from(document.querySelectorAll('main a')).find(a => a.pathname === '/search').focus()");
  await key('Enter', 'Enter', 13);
  await ready('Search products');
  assert.equal(await evaluate("document.cookie.includes('search_fixture=synthetic')"), true);
  assert.equal(await evaluate('document.activeElement.id'), 'main-content');
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate('document.activeElement.id'), 'product-search-query');
  assert.equal(await evaluate('document.activeElement.labels[0].textContent'), 'Search term');
  assert.equal(await evaluate('getComputedStyle(document.activeElement).outlineStyle'), 'solid');
  await key('Enter', 'Enter', 13);
  await waitFor(feedback + ".includes('Enter a search term')");
  assert.equal(count(), 0);
  await command('Input.insertText', { text: term }, session);
  assert.equal(count(), 0);
  await key('Enter', 'Enter', 13);
  await waitFor(status + " === '20 products on this page.'");
  const first = await observe(0, 200);
  assert.equal(first.url.searchParams.get('q') === term, true, 'Unexpected Search query encoding');
  assert.equal(/%25%2B/.test(first.url.search), true, 'Literal punctuation was not encoded');
  assert.equal(first.url.searchParams.get('pageSize'), '20');
  assert.equal(first.url.searchParams.has('cursor'), false);
  assert.deepEqual(await links(), expected(0, 20));
  assert.ok(first.body.items.every(item => Object.keys(item).sort().join(',') === 'name,productId'));
  assert.equal(await evaluate("document.querySelector('main ul a').textContent"), '<b>Café linen</b>');
  assert.equal(await evaluate("document.querySelector('main ul a').children.length"), 0);
  assert.equal(await evaluate("document.querySelector('main ul img')"), null);
  const staleLink = (await links())[0];

  await pushButton('Show next products');
  await key('Enter', 'Enter', 13);
  await waitFor(status + " === '2 products on this page.'");
  const next = await observe(1, 200);
  assert.equal(next.url.searchParams.get('cursor') === first.body.nextCursor, true);
  assert.equal(next.url.searchParams.get('q') === term, true, 'Continuation query changed');
  assert.equal(next.url.searchParams.get('pageSize'), '20');
  assert.deepEqual(await links(), expected(20, 2));
  assert.equal(next.body.nextCursor, null);
  assert.equal(count(), 2);
  assert.equal(await evaluate('document.activeElement.id'), 'search-results-heading');
  await evaluate("document.querySelector('main ul a').focus()");
  await key('Enter', 'Enter', 13);
  await ready('Café linen 20');
  assert.equal(await evaluate('location.pathname'), id(20));
  console.log('PASS E2E-01: keyboard Search through Spring and PostgreSQL, literal Unicode matching and independent Product detail');

  await command('Page.navigate', { url: base + '/search' }, session);
  await ready('Search products');
  await send(term);
  await waitFor(status + " === '20 products on this page.'");
  const before = await observe(2, 200);
  await signalDemo('withdraw-search-first', 'search-first-withdrawn');
  await pushButton('Show next products');
  await waitFor(feedback + ".includes('have changed')");
  const restart = await observe(3, 409);
  assert.equal(restart.body.code, 'SEARCH_RESTART_REQUIRED');
  assert.equal(restart.url.searchParams.get('cursor') === before.body.nextCursor, true);
  assert.deepEqual(await links(), []);
  assert.equal(await evaluate('document.activeElement.id'), 'search-results-heading');
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Restart Search');
  await key('Enter', 'Enter', 13);
  await waitFor(status + " === '20 products on this page.'");
  const fresh = await observe(4, 200);
  assert.equal(fresh.url.searchParams.has('cursor'), false);
  assert.deepEqual(await links(), expected(1, 20));
  await command('Page.navigate', { url: base + staleLink }, session);
  await waitFor("document.querySelector('main')?.textContent.includes('Product not found.')");
  console.log('PASS E2E-02/03: unchanged cursor, real withdrawal and 409 restart, current results and old detail link concealed');

  await command('Page.navigate', { url: base + '/search' }, session);
  await ready('Search products');
  await send('no matching synthetic product');
  await waitFor(status + ".includes('No products match')");
  assert.deepEqual((await observe(5, 200)).body.items, []);
  await send('x');
  await waitFor(feedback + ".includes('80 characters')");
  assert.equal((await observe(6, 400)).body.code, 'INVALID_SEARCH_REQUEST');

  await signalDemo('block-search', 'search-block-armed');
  await evaluate("void fetch(" + JSON.stringify(searchPath + '?q=fixture+blocking') + ","
    + "{ credentials: 'omit', cache: 'no-store', referrerPolicy: 'no-referrer',"
    + " headers: { 'Cache-Control': 'no-store' } }).then(response => response.text()).catch(() => {})");
  await send(term);
  await waitState('search-blocked');
  await waitFor(feedback + ".includes('temporarily unavailable')");
  assert.deepEqual(await links(), []);
  assert.equal(await evaluate(status), '');
  const blockedResponses = await Promise.all([observe(7, 503), observe(8, 503)]);
  assert.ok(blockedResponses.every(r => r.body.code === 'SEARCH_UNAVAILABLE'));
  await pushButton('Try Search again');
  await waitFor(feedback + ".includes('Search is busy')");
  assert.equal((await observe(9, 429)).body.code, 'SEARCH_THROTTLED');
  await signalDemo('release-search', 'search-released');
  await pushButton('Try Search again');
  await waitFor(status + " === '20 products on this page.'");
  await observe(10, 200);
  assert.equal(count(), 11);
  console.log('PASS E2E-04: real 200 empty, 400 invalid, 409 restart, PostgreSQL 503 and admission 429, explicit recovery');

  for (const action of ['replace', 'clear', 'leave']) {
    await unlink(join(state, 'search-held')).catch(error => { if (error.code !== 'ENOENT') throw error; });
    await send('obsolete-' + action);
    const trial = await waitState('search-held');
    assert.match(trial, /^\d+$/);
    await waitFor(status + " === 'Loading search results.'");
    if (action === 'replace') {
      await send('no result from the replacement');
      await waitFor(status + ".includes('No products match')");
    } else if (action === 'clear') {
      await pushButton('Reset All');
      assert.equal(await evaluate(field + '.value'), '');
    } else {
      await evaluate("document.querySelector('nav a').focus()");
      await key('Enter', 'Enter', 13);
      await ready('Welcome to the storefront');
    }
    await writeFile(join(state, 'release-search-' + trial), '');
    await waitState('search-hold-finished-' + trial);
    assert.deepEqual(await links(), []);
    assert.equal(await evaluate("Array.from(document.querySelectorAll('main button')).some(b => b.textContent === 'Show next products')"), false);
  }
  console.log('PASS E2E-05: real completed responses held at relay and abandoned on replacement, Clear and route exit');

  await command('Page.navigate', { url: base + '/search' }, session);
  await ready('Search products');
  assert.equal(await evaluate(field + '.value'), '');
  assert.equal(await evaluate('location.pathname + location.search'), '/search');
  assert.equal(await evaluate('localStorage.length + sessionStorage.length'), 0);
  assert.equal(await evaluate('indexedDB.databases().then(databases => databases.length)'), 0);
  assert.equal(await evaluate('caches.keys().then(entries => entries.length)'), 0);
  const markers = ['searchqa7np', first.body.nextCursor];
  for (const marker of markers) {
    verifyPrivate(browserDiagnostics.join(''), marker);
    verifyPrivate(first.correlation + next.correlation + restart.correlation, marker);
    verifyPrivate(await evaluate('history.state ? JSON.stringify(history.state) : ""'), marker);
    verifyPrivate(await evaluate('location.href'), marker);
  }
  await signalDemo('verify-search-privacy', 'search-privacy-verified');
  console.log('PASS E2E-06: isolated request-header enforcement, no query/cursor in browser diagnostics or persistence, zero Spring sessions or Search storage');

  await send(term);
  await waitFor(status + " === '20 products on this page.'");
  for (const [width, height] of [[1280, 900], [320, 640], [320, 256]]) {
    await command('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1,
      mobile: width === 320 }, session);
    assert.equal(await evaluate('document.documentElement.scrollWidth <= innerWidth'), true);
  }
  console.log('PASS E2E-07 automated: real Search at desktop, mobile and 320px reflow; human review remains open');
  const legacyCursorVersion = Buffer.from(first.body.nextCursor, 'base64url')[0];
  assert.equal(legacyCursorVersion, 1);

  // Replace the governed keyword fixture population before checking filtering.
  await signalDemo('prepare-search-filters', 'search-filters-ready');
  const control = name => "document.querySelector('#product-search-" + name + "')";
  const choose = async (name, value) => {
    await evaluate(`(() => {
      const select = ${control(name)};
      select.value = ${JSON.stringify(value)};
      select.dispatchEvent(new Event('change', { bubbles: true }));
    })()`);
  };
  const draft = async value => {
    await evaluate(field + '.focus(); ' + field + '.select()');
    if (value === '') await key('Backspace', 'Backspace', 8);
    else await command('Input.insertText', { text: value }, session);
  };
  const apply = async (criteria, code = 200, action = 'Apply Filters') => {
    const index = count();
    await pushButton(action);
    const response = await observe(index, code);
    assert.deepEqual(Object.fromEntries(new URL(response.url).searchParams), { pageSize: '20', ...criteria });
    return response;
  };
  const coat = index => 'filter-coat-' + String(index).padStart(2, '0');
  const coats = Array.from({ length: 22 }, (_, index) => coat(index));
  const ids = response => response.body.items.map(product => product.productId);

  await pushButton('Reset All');
  assert.equal(await evaluate('document.activeElement.id'), 'product-search-query');
  for (const name of ['family', 'size', 'colour', 'sort']) {
    assert.ok(await evaluate(control(name) + '.labels[0].textContent.trim()'));
  }
  const beforeDraft = count();
  await evaluate(control('family') + '.focus()');
  await key('End', 'End', 35);
  assert.equal(await evaluate(control('family') + '.value'), 'Accessories');
  await choose('size', 'Accessories:ONE_SIZE');
  assert.equal(await evaluate(control('size') + '.value'), 'Accessories:ONE_SIZE');
  assert.equal(count(), beforeDraft);
  const bag = await apply({ size: 'Accessories:ONE_SIZE' });
  assert.deepEqual(ids(bag), ['filter-bag']);
  await choose('family', 'Footwear');
  assert.equal(await evaluate(control('size') + '.value'), '');
  await choose('size', 'Footwear:UK:7.5');
  assert.deepEqual(ids(await apply({ size: 'Footwear:UK:7.5' })), ['filter-boot']);
  await choose('colour', 'BLACK');
  assert.deepEqual(ids(await apply({ size: 'Footwear:UK:7.5', colour: 'BLACK' })), []);
  await waitFor(status + ".includes('No products match the applied filters')");
  await choose('family', 'Apparel');
  await choose('size', 'Apparel:M');
  await choose('colour', '');
  const apparel = await apply({ size: 'Apparel:M' });
  assert.deepEqual(ids(apparel), coats.slice(0, 20));
  const apparelNext = await apply({ size: 'Apparel:M', cursor: apparel.body.nextCursor }, 200, 'Show next products');
  assert.deepEqual(ids(apparelNext), [...coats.slice(20), 'filter-size-only']);
  await choose('size', '');
  await choose('colour', 'BLACK');
  const colourOnly = await apply({ colour: 'BLACK' });
  const colourIds = [...ids(colourOnly)];
  let colourCursor = colourOnly.body.nextCursor;
  for (let page = 0; colourCursor && page < 4; page++) {
    const nextColour = await apply({ colour: 'BLACK', cursor: colourCursor }, 200, 'Show next products');
    colourIds.push(...ids(nextColour));
    colourCursor = nextColour.body.nextCursor;
  }
  assert.equal(colourCursor, null);
  assert.deepEqual(colourIds, ['filter-bag', ...coats, 'filter-keyword-only', 'filter-size-only']);
  console.log('PASS INT-02: real filter-only requests in all three Size namespaces, BLACK, non-applicability and empty results');

  await draft('filterqa7np');
  await choose('size', 'Apparel:M');
  await choose('colour', '');
  assert.deepEqual(ids(await apply({ q: 'filterqa7np', size: 'Apparel:M' })), coats.slice(0, 20));
  await choose('size', '');
  await choose('colour', 'BLACK');
  const keywordColour = await apply({ q: 'filterqa7np', colour: 'BLACK' });
  assert.deepEqual(ids(await apply({ q: 'filterqa7np', colour: 'BLACK', cursor: keywordColour.body.nextCursor },
    200, 'Show next products')), [...coats.slice(20), 'filter-keyword-only']);
  await draft('');
  await choose('size', 'Apparel:M');
  assert.deepEqual(ids(await apply({ size: 'Apparel:M', colour: 'BLACK' })), coats.slice(0, 20));
  await draft('filterqa7np');
  await choose('sort', 'name-asc');
  const criteria = { q: 'filterqa7np', size: 'Apparel:M', colour: 'BLACK', sort: 'name-asc' };
  const sorted = [coat(20), coat(21), ...coats.slice(0, 20).reverse()];
  const sortedFirst = await apply(criteria);
  assert.equal(Buffer.from(sortedFirst.body.nextCursor, 'base64url')[0], 2);
  assert.deepEqual(ids(sortedFirst), sorted.slice(0, 20));
  await waitFor("document.querySelector('main ul a')?.pathname === '/products/filter-coat-20'");
  assert.deepEqual(await links(), sorted.slice(0, 20).map(id => '/products/' + id));
  await draft('unapplied draft');
  await choose('sort', 'product-id-asc');
  const sortedNext = await apply({ ...criteria, cursor: sortedFirst.body.nextCursor }, 200, 'Show next products');
  assert.deepEqual([...ids(sortedFirst), ...ids(sortedNext)], sorted);
  assert.equal(sortedNext.body.nextCursor, null);
  console.log('PASS INT-03/04: combined criteria, exclusion, normalized ties, exact Name A–Z paging and unchanged draft isolation');

  await draft('filterqa7np');
  await choose('sort', 'name-asc');
  const beforeWithdrawal = await apply(criteria);
  await draft('unapplied draft');
  await choose('sort', 'product-id-asc');
  await signalDemo('withdraw-filter-product', 'filter-product-withdrawn');
  const stale = await apply({ ...criteria, cursor: beforeWithdrawal.body.nextCursor }, 409, 'Show next products');
  assert.equal(stale.body.code, 'SEARCH_RESTART_REQUIRED');
  await waitFor(feedback + ".includes('have changed')");
  assert.deepEqual(await links(), []);
  assert.equal(await evaluate('document.activeElement.id'), 'search-results-heading');
  const restarted = await apply(criteria, 200, 'Restart Search');
  assert.deepEqual(ids(restarted), sorted.filter(id => id !== coat(21)).slice(0, 20));
  await evaluate("fetch('/api/v1/products/filter-coat-21', {cache:'no-store'}).then(r => r.status)")
    .then(code => assert.equal(code, 404));
  console.log('PASS INT-06: filtered cursor restart after governed withdrawal and independent detail concealment');

  const withoutSize = { q: 'filterqa7np', colour: 'BLACK', sort: 'name-asc' };
  await apply(withoutSize, 200, 'Remove size: Apparel M');
  await apply({ q: 'filterqa7np', sort: 'name-asc' }, 200, 'Remove colour: Black');
  await pushButton('Reset All');
  assert.equal(await evaluate('document.activeElement.id'), 'product-search-query');
  await choose('colour', 'BLACK');
  await apply({ colour: 'BLACK' });
  const beforeRemoval = count();
  await pushButton('Remove colour: Black');
  assert.equal(count(), beforeRemoval);
  assert.deepEqual(await links(), []);
  console.log('PASS INT-05: draft/apply isolation, individual removal, no final-removal request, and clear focus');

  for (const action of ['filter', 'sort', 'clear']) {
    await unlink(join(state, 'search-held')).catch(error => { if (error.code !== 'ENOENT') throw error; });
    await pushButton('Reset All');
    await choose('family', 'Apparel');
    await choose('size', 'Apparel:M');
    await draft(action === 'sort' ? 'obsolete-sort' : 'obsolete-filter');
    const prior = count();
    await pushButton('Apply Filters');
    const trial = await waitState('search-held');
    assert.equal(count(), prior + 1);
    if (action === 'clear') {
      await pushButton('Reset All');
    } else {
      await draft('filterqa7np');
      if (action === 'filter') await choose('size', 'Apparel:XS');
      else await choose('sort', 'name-asc');
      await apply({ q: 'filterqa7np', size: action === 'filter' ? 'Apparel:XS' : 'Apparel:M',
        ...(action === 'sort' ? { sort: 'name-asc' } : {}) });
      await waitFor(status + ".includes('" + (action === 'filter' ? 'No products match' : '20 products') + "')");
    }
    const beforeLate = [await links(), await evaluate(status), await evaluate('document.activeElement.id')];
    await writeFile(join(state, 'release-search-' + trial), '');
    await waitState('search-hold-finished-' + trial);
    assert.deepEqual([await links(), await evaluate(status), await evaluate('document.activeElement.id')], beforeLate);
  }

  await pushButton('Reset All');
  await choose('family', 'Apparel');
  await choose('size', 'Apparel:M');
  for (const name of ['search-released', 'search-blocked', 'search-block-armed']) {
    await unlink(join(state, name)).catch(error => { if (error.code !== 'ENOENT') throw error; });
  }
  await signalDemo('block-search', 'search-block-armed');
  const busyIndex = count();
  await pushButton('Apply Filters');
  // The second browser connection supplies the other real worker while the UI request is pending.
  const secondWorker = evaluate("fetch('/api/v1/search/products?size=Apparel:M',"
    + "{credentials:'omit',cache:'no-store',referrerPolicy:'no-referrer',headers:{'Cache-Control':'no-store'}}).then(r=>r.status)");
  await waitState('search-blocked');
  await observe(busyIndex, 503);
  assert.equal(await secondWorker, 503);
  await choose('size', 'Apparel:XS');
  await apply({ size: 'Apparel:M' }, 429, 'Try Search again');
  await signalDemo('release-search', 'search-released');
  assert.match(await readFile(join(state, 'search-released'), 'utf8'), /cleanup confirmed/);
  await apply({ size: 'Apparel:M' }, 200, 'Try Search again');
  console.log('PASS INT-07: real filtered 503 and 429, applied retry, late filter/sort/clear suppression and permit cleanup');

  const filterPrivacy = ['filterqa7np', 'Apparel:M', 'Footwear:UK:7.5', restarted.body.nextCursor];
  for (const marker of filterPrivacy) {
    verifyPrivate(browserDiagnostics.join(''), marker);
    verifyPrivate(restarted.correlation, marker);
    verifyPrivate(await evaluate('location.href'), marker);
    verifyPrivate(await evaluate('history.state ? JSON.stringify(history.state) : ""'), marker);
  }
  assert.equal(await evaluate('localStorage.length + sessionStorage.length'), 0);
  assert.equal(await evaluate('document.documentElement.scrollWidth <= innerWidth'), true);
  console.log('PASS INT-10: labeled native controls, keyboard selection, focus, 320px layout and privacy markers');

  // Activate the controlled Cart only after anonymous Search privacy assertions.
  await command('Page.navigate', { url: base + '/cart' }, session);
  await ready('Cart');
  await waitFor("!!document.querySelector('#cart-access')");
  await evaluate(`(() => {
    const input = document.querySelector('#cart-access');
    input.value = ${JSON.stringify(process.env.COMMERCIAL_CART_SECRET)};
    input.dispatchEvent(new Event('input', { bubbles: true }));
  })()`);
  await pushButton('Open controlled Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('Your Cart is empty.')");
  await command('Page.navigate', { url: base + '/search' }, session);
  await ready('Search products');
  await draft('filterqa7np');
  await choose('family', 'Apparel');
  await choose('size', 'Apparel:M');
  await choose('colour', 'BLACK');
  await choose('sort', 'name-asc');
  const handoff = await apply(criteria);
  assert.equal(ids(handoff)[0], coat(20));
  await waitFor("document.querySelector('main ul a')?.pathname === '/products/filter-coat-20'");
  await evaluate("document.querySelector('main ul a').focus()");
  await key('Enter', 'Enter', 13);
  await ready('Alpha Coat');
  await waitFor("!!document.querySelector('#product-variant option[value=filter-coat-20-m]')");
  await evaluate(`(() => {
    const control = document.querySelector('#product-variant');
    control.value = 'filter-coat-20-m';
    control.dispatchEvent(new Event('change', { bubbles: true }));
  })()`);
  await waitFor("document.querySelector('main')?.textContent.includes('125,50')"
    + " && document.querySelector('main')?.textContent.includes('In stock')");
  await pushButton('Add to Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('Cart change confirmed.')");
  await command('Page.navigate', { url: base + '/cart' }, session);
  await ready('Cart');
  await waitFor("document.querySelector('main li')?.textContent.includes('Alpha Coat')"
    + " && document.querySelector('main li')?.textContent.includes('Saved intended quantity: 1')"
    + " && document.querySelector('main li')?.textContent.includes('125,50')");
  assert.ok(await evaluate("document.querySelector('main li').textContent.includes("
    + "'Product filter-coat-20 · Variant filter-coat-20-m')"));
  console.log('PASS INT-08: ordinary filtered result link, exact current Variant, authoritative price and Stock, and Cart quantity');

  await pushButton('Remove');
  await waitFor("document.querySelector('main')?.textContent.includes('Your Cart is empty.')");
  await command('Page.navigate', { url: base + '/search' }, session);
  await ready('Search products');
  await draft('filterqa7np');
  await choose('family', 'Apparel');
  await choose('size', 'Apparel:M');
  await choose('colour', 'BLACK');
  await choose('sort', 'name-asc');
  assert.equal(ids(await apply(criteria))[0], coat(20));
  await waitFor("document.querySelector('main ul a')?.pathname === '/products/filter-coat-20'");
  await evaluate("document.querySelector('main ul a').focus()");
  await key('Enter', 'Enter', 13);
  await ready('Alpha Coat');
  await waitFor("!!document.querySelector('#product-variant option[value=filter-coat-20-m]')");
  await evaluate(`(() => {
    const control = document.querySelector('#product-variant');
    control.value = 'filter-coat-20-m';
    control.dispatchEvent(new Event('change', { bubbles: true }));
  })()`);
  await waitFor("document.querySelector('#product-variant')?.value === 'filter-coat-20-m'"
    + " && document.querySelector('main')?.textContent.includes('125,50')"
    + " && document.querySelector('main')?.textContent.includes('In stock')");
  await signalDemo('withdraw-cart-product', 'cart-product-withdrawn');
  await pushButton('Add to Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('The selected item is no longer eligible.')");
  await command('Page.navigate', { url: base + '/cart' }, session);
  await ready('Cart');
  await waitFor("document.querySelector('main')?.textContent.includes('Your Cart is empty.')");
  console.log('PASS FILTER-D-F06: governed withdrawal after detail selection denies the stale Cart addition');


}

async function verifyIntegratedPrice() {
  const output = process.env.PRICE_BROWSER_EVIDENCE;
  assert.ok(output && demoUrl);
  const rows = ['scenario\tstatus\tobservations'];
  const wireRows = ['scenario\tmethod\tparameters\tstatus\tproduct_ids\tissued_cursor_version'];
  const state = process.env.COMMERCIAL_DEMO_STATE;
  const prefix = 'price-fixture-';
  const id = index => prefix + String(index).padStart(2, '0');
  const range = (first, last) => Array.from({length: last - first + 1}, (_, index) => id(first + index));
  const element = name => `document.getElementById('product-search-${name}')`;
  const active = () => evaluate('document.activeElement.id');
  const rendered = () => evaluate("Array.from(document.querySelectorAll('main ul a'), a => a.pathname.split('/').pop())");
  const value = name => evaluate(element(name) + '.value');
  const button = label => 'Array.from(document.querySelectorAll("main button")).find(b => b.textContent.trim() === ' + JSON.stringify(label) + ')';
  const press = async label => {
    await waitFor('!!' + button(label));
    await evaluate(button(label) + '.focus()');
    await key('Enter', 'Enter', 13);
  };
  const type = async (name, text) => {
    await evaluate(element(name) + '.focus();' + element(name) + '.select()');
    if (text) await command('Input.insertText', {text}, session);
    else await key('Backspace', 'Backspace', 8);
  };
  const select = (name, selected) => evaluate(`(() => {
    const control = ${element(name)};
    control.value = ${JSON.stringify(selected)};
    if (control.value !== ${JSON.stringify(selected)}) throw Error('Missing select value');
    control.dispatchEvent(new Event('change', {bubbles:true}));
  })()`);
  const viewport = () => evaluate('({width:innerWidth,height:innerHeight,scrollWidth:document.documentElement.scrollWidth})');
  const screenshot = async name => {
    const {data} = await command('Page.captureScreenshot', {}, session);
    await writeFile(join(output, name + '.png'), Buffer.from(data, 'base64'));
  };
  const version = cursor => cursor ? Buffer.from(cursor, 'base64url')[0] : '';
  const request = async (scenario, action, parameters, expected, status = 200) => {
    const index = integratedRequests.size;
    await action();
    const deadline = performance.now() + 10000;
    let entry;
    do {
      entry = [...integratedRequests.entries()][index];
      if (entry?.[1].response && entry[1].complete) break;
      assert.ok(performance.now() < deadline, 'HTTP observation timed out');
      await delay(20);
    } while (true);
    const [requestId, observed] = entry;
    const wire = await command('Network.getResponseBody', {requestId}, session);
    const body = JSON.parse(wire.body);
    const ids = body.items?.map(item => item.productId) ?? [];
    const actual = [...observed.url.searchParams.entries()];
    wireRows.push([scenario, observed.method, JSON.stringify(actual.map(([k,v]) =>
      [k, k === 'cursor' ? 'v' + version(v) + ' (redacted)' : v])), observed.response.status,
      ids.join(','), version(body.nextCursor)].join('\t'));
    assert.equal(observed.method, 'GET');
    assert.equal(observed.response.status, status);
    for (const [name, expectedValue] of Object.entries(parameters)) {
      assert.deepEqual(observed.url.searchParams.getAll(name), expectedValue === null ? [] : [expectedValue]);
    }
    const price = observed.url.searchParams.has('minPrice') || observed.url.searchParams.has('maxPrice');
    assert.deepEqual(observed.url.searchParams.getAll('currency'), price ? ['ZAR'] : []);
    assert.deepEqual(ids, expected);
    if (status === 200) {
      await waitFor(`JSON.stringify(Array.from(document.querySelectorAll('main ul a'),a=>a.pathname.split('/').pop())) === ${JSON.stringify(JSON.stringify(ids))}`);
      assert.deepEqual(await rendered(), ids);
    }
    return body;
  };
  const apply = () => press('Apply Filters');
  const reset = () => press('Reset All');
  const run = async (scenario, work) => {
    try {
      const evidence = await work();
      rows.push([scenario, 'PASS', JSON.stringify(evidence)].join('\t'));
    } catch (error) {
      rows.push([scenario, 'FAIL', JSON.stringify(error.message)].join('\t'));
      throw error;
    } finally {
      for (const [file, content] of [['browser-results.tsv', rows], ['http-observations.tsv', wireRows],
        ['browser-console.log', browserDiagnostics]]) {
        await writeFile(join(output, file), content.join('\n') + '\n');
      }
    }
  };
  const invalid = async (min, max, focus) => {
    await type('min-price', min); await type('max-price', max);
    const count = integratedRequests.size;
    await apply();
    const actual = await active();
    assert.equal(actual, 'product-search-' + focus);
    assert.equal(integratedRequests.size, count);
    return {focused:actual, requests:integratedRequests.size - count,
      message:await evaluate("document.getElementById('price-feedback').textContent")};
  };
  const toggle = async (commandFile, acknowledgement) => {
    await rm(join(state, acknowledgement), {force:true});
    await writeFile(join(state, commandFile), '');
    const deadline = performance.now() + 5000;
    while (!(await stat(join(state, acknowledgement)).catch(() => null))) {
      assert.ok(performance.now() < deadline, 'Pricing fixture did not acknowledge ' + commandFile);
      await delay(20);
    }
  };

  const browser = await command('Browser.getVersion');
  rows.push(['environment', 'OBSERVED', JSON.stringify(browser)].join('\t'));
  const size = (width,height) => command('Emulation.setDeviceMetricsOverride',
    {width,height,deviceScaleFactor:1,mobile:false}, session);
  await size(1280, 900);
  await command('Page.navigate', {url: base + '/search'}, session);
  await ready('Search products');
  await run('B01', async () => {
    assert.equal(await evaluate(element('min-price') + '.labels[0].textContent'), 'Minimum price (R)');
    assert.equal(await evaluate(element('max-price') + '.labels[0].textContent'), 'Maximum price (R)');
    await screenshot('desktop');
    return viewport();
  });
  await size(320, 740);
  await run('B02', async () => {
    assert.equal((await viewport()).width, 320);
    await screenshot('mobile-320');
    return viewport();
  });
  await run('B03', async () => {
    const dimensions = await viewport();
    assert.ok(dimensions.scrollWidth <= dimensions.width);
    return dimensions;
  });
  await run('B04', async () => {
    await evaluate(element('sort') + '.focus()');
    await key('Tab', 'Tab', 9);
    const first = await active();
    const outline = await evaluate('getComputedStyle(document.activeElement).outlineStyle');
    assert.equal(first, 'product-search-min-price');
    assert.equal(outline, 'solid');
    await key('Tab', 'Tab', 9);
    const second = await active();
    assert.equal(second, 'product-search-max-price');
    return {first, second, outline};
  });
  await run('B05', () => invalid('01', '', 'min-price'));
  await run('B06', () => invalid('', '1e2', 'max-price'));
  await run('B07', () => invalid('26', '25', 'min-price'));
  await run('B08', async () => {
    await type('min-price','80'); await type('max-price','');
    await request('B08', apply, {minPrice:'80',maxPrice:null}, [id(1)]);
    return rendered();
  });
  await run('B09', async () => {
    await type('min-price',''); await type('max-price','20');
    await request('B09', apply, {minPrice:null,maxPrice:'20'}, [id(2)]);
    return rendered();
  });
  const matching = [id(0), id(1), ...range(3,21)];
  let cursor;
  await run('B10', async () => {
    await type('min-price','25.00'); await type('max-price','25');
    const page = await request('B10', apply, {minPrice:'25',maxPrice:'25'}, matching.slice(0,20));
    cursor = page.nextCursor;
    return rendered();
  });
  await run('B17', async () => {
    assert.equal(version(cursor), 3);
    const next = await request('B17', () => press('Show next products'),
      {minPrice:'25',maxPrice:'25',cursor}, matching.slice(20));
    assert.equal(next.nextCursor, null);
    return {requestCursorVersion:version(cursor), rendered:await rendered(), nextCursor:next.nextCursor};
  });
  await run('B11', async () => {
    await type('query','pricebrowser'); await select('family','Apparel'); await select('size','Apparel:M');
    await select('colour','BLACK');
    await request('B11', apply, {q:'pricebrowser',size:'Apparel:M',colour:'BLACK',minPrice:'25',maxPrice:'25'}, [id(0)]);
    return rendered();
  });
  await run('B12', async () => {
    assert.deepEqual(await rendered(), [id(0)]);
    return {rendered:await rendered(), splitVariant:id(1)};
  });
  await run('B13', async () => {
    const page = await request('B13', resetAndApply, {q:'pricebrowser',minPrice:'25'}, matching.slice(0,20));
    assert.equal(version(page.nextCursor), 3);
    const next = await request('B13', () => press('Show next products'),
      {q:'pricebrowser',minPrice:'25',cursor:page.nextCursor}, matching.slice(20));
    assert.equal(next.nextCursor, null);
    async function resetAndApply() {
      await reset(); await type('query','pricebrowser'); await type('min-price','25'); await apply();
    }
    return {allPricesMatched:page.items.concat(next.items).map(item => item.productId)};
  });
  await run('B14', async () => {
    await type('min-price','25.00');
    await request('B14', () => press('Remove min price: R25'), {q:'pricebrowser',minPrice:null}, range(0,19));
    assert.equal(await value('min-price'), '');
    return {draft:await value('min-price'),rendered:await rendered()};
  });
  await run('B15', async () => {
    await type('min-price','80');
    await request('B15', apply, {minPrice:'80'}, [id(1)]);
    await type('min-price','75');
    await request('B15', () => press('Remove min price: R80'), {minPrice:null}, range(0,19));
    assert.equal(await value('min-price'), '75');
    return {draft:await value('min-price'),rendered:await rendered()};
  });
  await run('B16', async () => {
    const count = integratedRequests.size;
    await reset();
    assert.equal(await value('query'), '');
    assert.equal(await value('min-price'), '');
    assert.equal(await value('max-price'), '');
    assert.deepEqual(await rendered(), []);
    assert.equal(integratedRequests.size, count);
    return {query:await value('query'), min:await value('min-price'), max:await value('max-price'), focused:await active()};
  });
  await run('B18', async () => {
    await toggle('price-unavailable','price-unavailable-set');
    await type('min-price','80');
    const problem = await request('B18', apply, {minPrice:'80'}, [], 503);
    assert.equal(problem.code,'SEARCH_UNAVAILABLE');
    await waitFor("document.getElementById('search-feedback').textContent.includes('temporarily unavailable')");
    const message = await evaluate("document.getElementById('search-feedback').textContent");
    await toggle('price-recover','price-recovered');
    await request('B18', () => press('Try Search again'), {minPrice:'80'}, [id(1)]);
    return {message, rendered:await rendered()};
  });
  await run('B19', async () => {
    await evaluate("document.querySelector('main ul a').focus()");
    await key('Enter','Enter',13);
    await ready('Price Coat 01');
    assert.equal(await evaluate('location.pathname'), '/products/' + id(1));
    return {path:await evaluate('location.pathname'), focused:await active()};
  });
  await run('B20', async () => {
    await command('Page.navigate', {url: base + '/search'}, session);
    await ready('Search products');
    await type('query','pricebrowser');
    const page = await request('B20', apply, {q:'pricebrowser',minPrice:null,maxPrice:null}, range(0,19));
    assert.equal(version(page.nextCursor), 1);
    const last = await request('B20', () => press('Show next products'),
      {q:'pricebrowser',minPrice:null,maxPrice:null,cursor:page.nextCursor},
      [...range(20,21), prefix + 'missing', prefix + 'withdrawn']);
    assert.equal(last.nextCursor, null);
    return {rendered:await rendered(), cursorVersion:version(page.nextCursor)};
  });
  const category = element('category-id');
  const selectCategory = label => evaluate("(() => { const control = " + category
    + "; const option = Array.from(control.options).find(item => item.textContent.trim() === "
    + JSON.stringify(label) + "); if (!option) throw Error('Category label missing'); control.value = option.value;"
    + " control.dispatchEvent(new Event('change', {bubbles:true})); })()");
  let coats;
  let evening;
  const openSearch = async () => {
    await command('Page.navigate', {url: base + '/search'}, session);
    await ready('Search products');
  };
  const navigation = async (index, label, status) => {
    let entry;
    const deadline = performance.now() + 10000;
    do {
      entry = [...integratedNavigation.entries()][index];
      if (entry?.[1].response && entry[1].complete) break;
      assert.ok(performance.now() < deadline, 'Category navigation HTTP observation timed out');
      await delay(20);
    } while (true);
    const [requestId, observed] = entry;
    const wire = await command('Network.getResponseBody', {requestId}, session);
    const body = JSON.parse(wire.body);
    wireRows.push([label, observed.method, '[]', observed.response.status,
      (body.items ?? []).map(item => item.categoryId + ':' + item.label).join(','), ''].join('\t'));
    assert.equal(observed.method, 'GET');
    assert.equal(observed.url.search, '');
    assert.equal(observed.response.status, status);
    return body;
  };
  await run('E3-C01', async () => {
    await size(1280, 900);
    await writeFile(join(state, 'category-hold'), '');
    const first = integratedNavigation.size;
    try {
      await openSearch();
      await waitFor("document.getElementById('category-feedback').textContent.includes('Loading categories')");
      assert.equal(await evaluate(category + '.labels[0].textContent'), 'Category');
      assert.equal(await evaluate("document.getElementById('category-feedback').getAttribute('role')"), 'status');
      assert.equal(await evaluate(category + '.options[0].textContent'), 'All categories');
      await screenshot('category-loading-desktop');
    } finally {
      await rm(join(state, 'category-hold'), {force:true});
    }
    const body = await navigation(first, 'E3-C01', 200);
    assert.equal(body.coverage, 'COMPLETE');
    assert.deepEqual(body.items.map(item => item.label), ['Coats', 'Evening wear']);
    [coats, evening] = body.items.map(item => item.categoryId);
    await waitFor(category + '.options.length === 3');
    await evaluate(element('max-price') + '.focus()');
    await key('Tab', 'Tab', 9);
    assert.equal(await active(), 'product-search-category-id');
    const outline = await evaluate('getComputedStyle(document.activeElement).outlineStyle');
    const brandSpacing = await evaluate("getComputedStyle(document.documentElement).getPropertyValue('--store-space').trim()");
    assert.equal(outline, 'solid');
    assert.ok(brandSpacing);
    const before = integratedRequests.size;
    await key('ArrowDown', 'ArrowDown', 40);
    await key('Escape', 'Escape', 27);
    assert.equal(integratedRequests.size, before);
    await screenshot('category-desktop');
    return {labels:body.items.map(item => item.label), focus:await active(), outline, brandSpacing};
  });
  await run('E3-C02', async () => {
    await size(320, 740);
    const before = integratedRequests.size;
    await selectCategory('Coats');
    assert.equal(integratedRequests.size, before);
    const first = await request('E3-C02', apply, {categoryId:coats, q:null}, range(0,19));
    assert.equal(version(first.nextCursor), 4);
    await waitFor('!!' + button('Remove category: Coats'));
    await screenshot('category-applied-mobile-320');
    assert.ok((await viewport()).scrollWidth <= 320);
    await selectCategory('Evening wear');
    const last = await request('E3-C02', () => press('Show next products'),
      {categoryId:coats,cursor:first.nextCursor}, range(20,21));
    assert.equal(last.nextCursor, null);
    await request('E3-C02-empty-enabled-root', apply, {categoryId:evening,cursor:null}, []);
    return {width:(await viewport()).width, continuedWith:'Coats', emptyRoot:'Evening wear'};
  });
  await run('E3-C03', async () => {
    await reset();
    await type('query','pricebrowser');
    await type('min-price','25');
    await type('max-price','25');
    await select('family','Apparel');
    await select('size','Apparel:M');
    await select('colour','BLACK');
    await select('sort','name-asc');
    await selectCategory('Coats');
    const combined = {q:'pricebrowser',size:'Apparel:M',colour:'BLACK',sort:'name-asc',minPrice:'25',maxPrice:'25'};
    await request('E3-C03', apply, {...combined,categoryId:coats}, [id(0)]);
    await request('E3-C03-removal', () => press('Remove category: Coats'),
      {...combined,categoryId:null,cursor:null}, [id(0)]);
    await reset();
    for (const name of ['category-id','query','min-price','max-price']) assert.equal(await value(name), '');
    assert.equal(await value('sort'), 'product-id-asc');
    return {categoryRemoved:true, unrelatedCriteriaPreserved:true, reset:true};
  });
  await run('E3-C04', async () => {
    await toggle('category-unavailable','category-unavailable-set');
    const before = integratedNavigation.size;
    await openSearch();
    const failure = await navigation(before, 'E3-C04', 503);
    assert.equal(failure.code, 'CATEGORY_NAVIGATION_UNAVAILABLE');
    await waitFor("document.getElementById('category-feedback').textContent.includes('temporarily unavailable')");
    await screenshot('category-unavailable-mobile-320');
    await toggle('category-recover','category-recovered');
    const retry = integratedNavigation.size;
    await press('Try categories again');
    await navigation(retry, 'E3-C04-retry', 200);
    await waitFor(category + '.options.length === 3');
    return {failure:503,retry:200};
  });
  const menu = "document.querySelector('header nav[aria-label=\"Storefront discovery\"] details')";
  const routePath = id => '/categories/' + id;
  const chooseCategory = async label => {
    await waitFor('!!' + menu);
    if (!await evaluate(menu + '.open')) {
      await evaluate(menu + '.querySelector("summary").focus()');
      await key('Enter','Enter',13);
    }
    const link = 'Array.from(' + menu + '.querySelectorAll("a")).find(a => a.textContent.trim() === '
      + JSON.stringify(label) + ')';
    await waitFor('!!' + link);
    await evaluate(link + '.focus()');
    assert.equal(await evaluate('document.activeElement.textContent.trim()'), label);
    assert.equal(await evaluate('getComputedStyle(document.activeElement).outlineStyle'), 'solid');
    await key('Enter','Enter',13);
  };
  await run('F-01-navigation-and-category-route', async () => {
    await size(1280, 900);
    await command('Page.navigate', {url:base}, session);
    await ready('Welcome to the storefront');
    await waitFor(menu + '.querySelectorAll("li").length === 2');
    const index = integratedNavigation.size;
    assert.deepEqual(await evaluate('Array.from(' + menu + '.querySelectorAll("a"), a => a.textContent.trim())'),
      ['Coats', 'Evening wear']);
    await evaluate(menu + '.querySelector("summary").focus()');
    await key('Enter','Enter',13);
    assert.equal(await evaluate(menu + '.open'), true);
    await screenshot('browse-navigation-desktop');
    const first = await request('F-01', () => chooseCategory('Coats'), {categoryId:coats,q:null}, range(0,19));
    assert.equal(version(first.nextCursor), 4);
    await ready('Coats');
    await waitFor("document.title === 'Coats | Storefront'");
    assert.equal(await evaluate('location.pathname'), routePath(coats));
    assert.equal(await evaluate('document.activeElement.id'), 'main-content');
    assert.equal(integratedNavigation.size, index);
    assert.equal(await evaluate("document.querySelector('main h1').textContent"), 'Coats');
    await screenshot('browse-category-desktop');
    return {labels:['Coats','Evening wear'],focus:await active(),requestsReused:true,title:'Coats | Storefront'};
  });
  await run('F-02-mobile-direct-refresh-history', async () => {
    await size(320,740);
    await request('F-02-direct', () => command('Page.navigate', {url:base + routePath(coats)}, session),
      {categoryId:coats,cursor:null}, range(0,19));
    await ready('Coats');
    await request('F-02-refresh', () => command('Page.reload', {}, session), {categoryId:coats,cursor:null}, range(0,19));
    await ready('Coats');
    await evaluate(menu + '.querySelector("summary").focus()');
    await key('Enter','Enter',13);
    assert.equal(await evaluate(menu + '.open'),true);
    const dimensions = await viewport();
    assert.equal(dimensions.width,320);
    assert.ok(dimensions.scrollWidth <= 320);
    await screenshot('browse-navigation-mobile-320');
    await request('F-02-switch', () => chooseCategory('Evening wear'), {categoryId:evening,cursor:null}, []);
    await ready('Evening wear');
    await waitFor("document.querySelector('main [aria-labelledby=search-results-heading] [role=status]').textContent.includes('No products match')");
    await request('F-02-back', () => evaluate('history.back()'), {categoryId:coats,cursor:null}, range(0,19));
    await ready('Coats');
    assert.equal(await evaluate('location.pathname'), routePath(coats));
    await request('F-02-forward', () => evaluate('history.forward()'), {categoryId:evening,cursor:null}, []);
    await ready('Evening wear');
    assert.equal(await evaluate('location.pathname'), routePath(evening));
    await screenshot('browse-empty-mobile-320');
    return {width:dimensions.width, direct:true, refresh:true, back:'Coats', forward:'Evening wear'};
  });
  await run('F-03-fixed-criteria-and-pagination', async () => {
    const first = await request('F-03-open', () => chooseCategory('Coats'), {categoryId:coats,cursor:null},range(0,19));
    await request('F-03-next', () => press('Show next products'), {categoryId:coats,cursor:first.nextCursor},range(20,21));
    await type('query','pricebrowser');
    await type('min-price','25');
    await type('max-price','25');
    await select('family','Apparel');
    await select('size','Apparel:M');
    await select('colour','BLACK');
    await select('sort','name-asc');
    const combined = {categoryId:coats,q:'pricebrowser',size:'Apparel:M',colour:'BLACK',sort:'name-asc',
      minPrice:'25',maxPrice:'25',cursor:null};
    await request('F-03-combined',apply,combined,[id(0)]);
    await request('F-03-removal',() => press('Remove colour: Black'),{...combined,colour:null},[id(0)]);
    await request('F-03-reset',reset,{categoryId:coats,q:null,size:null,colour:null,sort:null,minPrice:null,maxPrice:null,cursor:null},range(0,19));
    assert.equal(await evaluate('location.pathname'), routePath(coats));
    assert.equal(await evaluate("document.querySelector('#product-search-category-id')"),null);
    await screenshot('browse-category-mobile-320');
    return {exactSameVariant:true,retainedCategory:true,paginated:true};
  });
  await run('F-04-unavailable-navigation-and-invalid-route', async () => {
    await toggle('category-unavailable','category-unavailable-set');
    const before = integratedNavigation.size;
    const searches = integratedRequests.size;
    await command('Page.navigate', {url:base + routePath(coats)}, session);
    const unavailable = await navigation(before, 'F-04-unavailable', 503);
    assert.equal(unavailable.code,'CATEGORY_NAVIGATION_UNAVAILABLE');
    await waitFor("document.querySelector('main')?.textContent.includes('Category information could not be confirmed')");
    assert.equal(integratedRequests.size,searches);
    await toggle('category-recover','category-recovered');
    const retry = integratedNavigation.size;
    await request('F-04-retry',async () => {
      await press('Try category again');
      await navigation(retry, 'F-04-navigation-recovered', 200);
    },{categoryId:coats,cursor:null},range(0,19));
    const after = integratedRequests.size;
    await command('Page.navigate', {url:base + routePath('malformed')}, session);
    await waitFor("document.querySelector('main')?.textContent.includes('This category link is invalid')");
    await command('Page.navigate', {url:base + routePath('00000000-0000-4000-8000-000000000003')}, session);
    await waitFor("document.querySelector('main')?.textContent.includes('This category is unavailable')");
    assert.equal(integratedRequests.size,after);
    return {navigationFailure:503,recovered:true,malformedAndUnknownRequests:0};
  });
  await run('E3-C05', async () => {
    await command('Page.navigate', {url: base + '/cart'}, session);
    await ready('Cart');
    await waitFor("!!document.querySelector('#cart-access')");
    await evaluate("(() => { const input = document.querySelector('#cart-access'); input.value = "
      + JSON.stringify(process.env.COMMERCIAL_CART_SECRET)
      + "; input.dispatchEvent(new Event('input', {bubbles:true})); })()");
    await press('Open controlled Cart');
    await waitFor("document.querySelector('main').textContent.includes('Your Cart is empty.')");
    await openSearch();
    await waitFor(category + '.options.length === 3');
    await selectCategory('Coats');
    await request('E3-C05',apply,{categoryId:coats},range(0,19));
    await evaluate("document.querySelector('main ul a').focus()");
    await key('Enter','Enter',13);
    await ready('Price Coat 00');
    assert.equal(await evaluate('location.pathname'), '/products/' + id(0));
    await request('F-05-purchase-category', () => chooseCategory('Coats'), {categoryId:coats,cursor:null}, range(0,19));
    await ready('Coats');
    await evaluate("document.querySelector('main ul a').focus()");
    await key('Enter','Enter',13);
    await ready('Price Coat 00');
    const variant = id(0) + '-m';
    await waitFor("!!document.querySelector('#product-variant option[value=" + variant + "]')");
    await evaluate("(() => { const input = document.querySelector('#product-variant'); input.value = "
      + JSON.stringify(variant) + "; input.dispatchEvent(new Event('change', {bubbles:true})); })()");
    await press('Add to Cart');
    await waitFor("document.querySelector('main').textContent.includes('Cart change confirmed.')");
    await command('Page.navigate', {url: base + '/cart'}, session);
    await ready('Cart');
    await waitFor("document.querySelector('main').textContent.includes('Saved intended quantity: 1')");
    return {product:id(0),variant,cartConfirmed:true};
  });
  await run('E4-Checkout', async () => {
    const link = "Array.from(document.querySelectorAll('main a')).find(a => a.pathname === '/checkout')";
    await waitFor('!!' + link);
    const beforeHandoff = integratedCheckout.size;
    await evaluate(link + '.focus()');
    await key('Enter', 'Enter', 13);
    await ready('Controlled Checkout');
    const variant = id(0) + '-m';
    let attemptId;
    const checkoutResponse = async (index, expectedAction) => {
      const deadline = performance.now() + 10000;
      while (performance.now() < deadline) {
        const entry = [...integratedCheckout.entries()][index];
        if (!entry?.[1].response || !entry[1].complete) {
          await delay(20);
          continue;
        }
        index++;
        const [requestId, observed] = entry;
        const body = JSON.parse((await command('Network.getResponseBody', {requestId}, session)).body);
        if (body.action === 'OBSERVE' && expectedAction !== 'OBSERVE') continue;
        assert.equal(observed.method, 'POST');
        assert.equal(observed.response.status, 200);
        assert.equal(body.action, expectedAction);
        return {body, nextIndex:index};
      }
      assert.fail('Checkout HTTP observation timed out for ' + expectedAction);
    };
    const {body:initial} = await checkoutResponse(beforeHandoff, 'OBSERVE');
    assert.equal(initial.attempt, null);
    const assertAttempt = ({attempt}, action, expectedStatus) => {
      assert.ok(attempt, 'Checkout response did not return an attempt');
      assert.equal(attempt.status, expectedStatus);
      attemptId ??= attempt.id;
      assert.equal(attempt.id, attemptId);
      const lines = attempt.lines.map(({productId, variantId, quantity}) => ({productId, variantId, quantity}));
      assert.deepEqual(lines, [{productId:id(0), variantId:variant, quantity:1}]);
      if (['INITIATED', 'CANCELLED'].includes(expectedStatus)) assert.equal(attempt.lines[0].basePrice, null);
      else assert.match(attempt.lines[0].basePrice, /^25(?:[.]0+)?$/);
      wireRows.push(['E4-Checkout', 'POST', JSON.stringify({action,attemptStatus:expectedStatus}),
        200, lines.map(line => line.productId + '/' + line.variantId).join(','), ''].join('\t'));
    };
    const observeCheckout = async (action, label, expectedStatus) => {
      const count = integratedCheckout.size;
      await press(label);
      const {body} = await checkoutResponse(count, action);
      assertAttempt(body, action, expectedStatus);
    };
    await waitFor('!!' + button('Begin Checkout') + ' && !' + button('Begin Checkout') + '.disabled');
    const count = integratedCheckout.size;
    await press('Begin Checkout');
    const initiated = await checkoutResponse(count, 'INITIATE');
    assertAttempt(initiated.body, 'INITIATE', 'INITIATED');
    const reviewed = await checkoutResponse(initiated.nextIndex, 'OBSERVE');
    assertAttempt(reviewed.body, 'OBSERVE', 'ACKNOWLEDGEMENT_REQUIRED');
    await observeCheckout('ACKNOWLEDGE', 'Acknowledge Base Prices', 'READY');
    await waitFor("document.querySelector('main').textContent.includes('Controlled readiness confirmed')");
    await screenshot('category-checkout');
    await observeCheckout('CANCEL', 'Cancel Checkout', 'CANCELLED');
    await waitFor("document.querySelector('main').textContent.includes('No unresolved holds remain')");
    return {product:id(0), variant, states:['INITIATED','ACKNOWLEDGEMENT_REQUIRED','READY','CANCELLED']};
  });
  await run('E3-C06', async () => {
    await openSearch();
    await waitFor(category + '.options.length === 3');
    await selectCategory('Coats');
    await type('query','pricebrowser');
    await request('E3-C06-current',apply,{categoryId:coats,q:'pricebrowser'},range(0,19));
    await toggle('category-withdraw','category-withdrawn');
    const count = integratedNavigation.size;
    await request('E3-C06-withdrawn',() => press('Show next products'),{categoryId:coats,q:'pricebrowser'},[],400);
    await navigation(count, 'E3-C06-refresh', 200);
    await waitFor("document.getElementById('search-feedback').textContent.includes('selected category is unavailable')");
    await waitFor('!!' + button('Remove category: Coats'));
    assert.deepEqual(await rendered(),[]);
    return {withdrawn:400,unchangedKeyword:await value('query'),staleItems:0};
  });
  await run('F-06-withdrawn-category-route', async () => {
    const before = integratedNavigation.size;
    const searches = integratedRequests.size;
    await command('Page.navigate', {url:base + routePath(coats)}, session);
    const body = await navigation(before, 'F-06-withdrawn', 200);
    assert.deepEqual(body.items.map(item => item.categoryId), [evening]);
    await waitFor("document.querySelector('main')?.textContent.includes('This category is unavailable')");
    assert.equal(await evaluate('location.pathname'), routePath(coats));
    assert.equal(integratedRequests.size, searches);
    assert.deepEqual(await rendered(),[]);
    assert.equal(await evaluate(menu + '.querySelectorAll("li a").length'),1);
    await screenshot('browse-withdrawn-mobile-320');
    return {routePreserved:true,remainingCategory:'Evening wear',broadenedRequests:0};
  });
  await run('B21', async () => {
    const unexpected = browserDiagnostics.filter(line => {
      const event = JSON.parse(line);
      return event.exceptionDetails || event.type === 'error' || event.type === 'assert';
    });
    assert.deepEqual(unexpected, []);
    return {consoleEvents:browserDiagnostics.length, unexpected:unexpected.length};
  });
}

try {
  const { targetId } = await command('Target.createTarget', { url: 'about:blank' });
  ({ sessionId: session } = await command('Target.attachToTarget', { targetId, flatten: true }));
  await command('Page.enable', {}, session);
  if (searchIntegrated) {
    await command('Network.enable', {}, session);
    await command('Runtime.enable', {}, session);
  }
  await command('Page.navigate', { url: base }, session);
  if (priceIntegrated) {
    await verifyIntegratedPrice();
  } else if (searchIntegrated) {
    await verifyIntegratedSearch();
  } else if (searchQualification) {
    assert.equal(demoUrl, undefined);
    await verifySearchQualification();
  } else if (demoUrl) {
    await verifyCommercialDemo();
    await verifyCartDemo();
  } else {
  await ready('Welcome to the storefront');
  assert.equal(await evaluate("Array.from(document.querySelectorAll('main a')).some(link => link.pathname === '/search')"), false);
  assert.equal(await evaluate(`document.querySelectorAll('main').length`), 1);
  assert.equal(await evaluate(`document.querySelector('nav a').getAttribute('aria-current')`), 'page');

  const branding = await evaluate(`(async () => {
    const root = document.documentElement;
    const action = document.querySelector('.catalogue-intro .store-action');
    const artwork = document.querySelector('.catalogue-editorial');
    const image = new Image();
    image.src = getComputedStyle(artwork).backgroundImage.slice(5, -2);
    await image.decode();
    const initial = getComputedStyle(action).backgroundColor;
    const controls = document.createElement('form');
    controls.style.cssText = 'position:absolute;visibility:hidden';
    const submit = document.createElement('button');
    submit.type = 'submit';
    const field = document.createElement('textarea');
    controls.append(field, submit);
    document.querySelector('main').append(controls);
    const inherited = getComputedStyle(submit).backgroundColor;
    const fieldFont = getComputedStyle(field).fontFamily;
    const storefrontFont = getComputedStyle(root).fontFamily;
    submit.disabled = true;
    const disabled = getComputedStyle(submit).backgroundColor;
    root.dataset.storefrontTheme = 'studio';
    const alternate = getComputedStyle(action).backgroundColor;
    root.dataset.storefrontTheme = 'unknown';
    const fallback = getComputedStyle(action).backgroundColor;
    delete root.dataset.storefrontTheme;
    controls.remove();
    return { width: image.naturalWidth, initial, alternate, fallback, inherited, disabled, fieldFont, storefrontFont };
  })()`);
  assert.ok(branding.width > 0);
  assert.notEqual(branding.initial, branding.alternate);
  assert.equal(branding.initial, branding.fallback);
  assert.equal(branding.inherited, branding.initial);
  assert.notEqual(branding.disabled, branding.inherited);
  assert.equal(branding.fieldFont, branding.storefrontFont);
  console.log('PASS: local artwork, alternate theme, fallback and unstyled native control inheritance');

  // Start keyboard traversal at the document, without fabricating keyboard DOM events.
  await evaluate(`document.body.tabIndex = -1; document.body.focus(); document.body.removeAttribute('tabindex');`);
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate('document.activeElement.className'), 'skip-link');
  await checkFocusedLink();
  assert.equal(await evaluate(`(() => { const r = document.activeElement.getBoundingClientRect(); const s = getComputedStyle(document.activeElement); return r.top >= 0 && r.bottom <= innerHeight && s.outlineStyle !== 'none'; })()`), true);
  await key('Enter', 'Enter', 13);
  assert.equal(await evaluate('document.activeElement.id'), 'main-content');
  console.log('PASS: native Tab/Enter bypass navigation and visible focus');

  await command('Page.navigate', { url: base + '/missing' }, session);
  await ready('Page not available');
  assert.equal(await evaluate(`document.querySelector('nav a').hasAttribute('aria-current')`), false);
  assert.equal(await evaluate('document.activeElement.id'), 'main-content');
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Return to the storefront');
  await key('Tab', 'Tab', 9, 8); // Shift+Tab returns to the header entry.
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Storefront');
  await key('Tab', 'Tab', 9);
  await key('Enter', 'Enter', 13);
  await ready('Welcome to the storefront');
  assert.equal(await evaluate('document.activeElement.id'), 'main-content');
  assert.equal(await evaluate('document.title'), 'Storefront');
  console.log('PASS: not-found context, forward/reverse keyboard order, Enter recovery and route focus');

  // Real browser history, not a mocked Location or Router event stream.
  await evaluate('history.back()');
  await checkContext('Page not available', 'Page not available', null);
  await evaluate('history.forward()');
  await checkContext('Welcome to the storefront', 'Storefront', 'page');
  console.log('PASS: browser Back/Forward restore route, title, main focus and current location');

  for (const path of ['/', '/missing', '/search']) {
    await command('Page.navigate', { url: base + path }, session);
    const heading = path === '/' ? 'Welcome to the storefront' : 'Page not available';
    const title = path === '/' ? 'Storefront' : 'Page not available';
    const current = path === '/' ? 'page' : null;
    await checkContext(heading, title, current);
    const loaded = nextEvent('Page.loadEventFired');
    await command('Page.reload', { ignoreCache: true }, session);
    await loaded;
    await checkContext(heading, title, current);
    console.log(`PASS: direct navigation and browser refresh at ${path}`);
  }

  // Fault a real lazy JS asset, not a backend API or a fabricated commerce response.
  let failedChunk;
  for (const name of await readdir(root)) {
    if (name.endsWith('.js') && (await readFile(join(root, name), 'utf8')).includes('app-page-not-found')) failedChunk = join(root, name);
  }
  assert.ok(failedChunk, 'The not-found lazy asset must exist');
  let started;
  let release;
  const requested = new Promise(resolve => { started = resolve; });
  assetFailure = { file: failedChunk, started, release: new Promise(resolve => { release = resolve; }) };
  await command('Network.enable', {}, session);
  await command('Network.setCacheDisabled', { cacheDisabled: true }, session);
  await command('Page.navigate', { url: base + '/asset-failure-check' }, session);
  await requested;
  await waitFor(`document.querySelector('[role="status"]')?.textContent === 'Opening page…'`);
  assert.equal(await evaluate(`document.querySelector('[role="alert"]').textContent`), '');
  release();
  await ready('Page could not open');
  await checkSemantics();
  assert.equal(await evaluate('document.title'), 'Page could not open');
  assert.equal(await evaluate('document.activeElement.id'), 'main-content');
  assert.equal(await evaluate(`document.querySelector('[role="alert"]').textContent`), 'The requested page could not open.');
  assert.equal(await evaluate(`document.querySelector('[role="status"]').textContent`), '');
  assert.equal(await evaluate(`document.body.textContent.includes('test-only asset failure detail')`), false);
  await key('Tab', 'Tab', 9, 8);
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Storefront');
  await checkFocusedLink();
  await key('Enter', 'Enter', 13);
  await checkContext('Welcome to the storefront', 'Storefront', 'page');
  await checkSemantics();
  console.log('PASS: real lazy-asset loading/failure, exclusive status markup and keyboard recovery');

  // 320x256 CSS pixels is the reflow viewport equivalent to 1280x1024 at 400%.
  // This tests the equivalent reflow condition, not the browser zoom control itself.
  const viewports = [
    { width: 1280, height: 900, type: 'landscapePrimary', angle: 90, label: 'wide viewport' },
    { width: 320, height: 256, type: 'landscapePrimary', angle: 90, label: '400%-equivalent reflow' },
    { width: 320, height: 640, type: 'portraitPrimary', angle: 0, label: 'portrait' },
    { width: 640, height: 320, type: 'landscapePrimary', angle: 90, label: 'landscape' },
  ];
  for (const path of ['/', '/missing']) {
    for (const viewport of viewports) {
      await command('Emulation.setDeviceMetricsOverride', {
        width: viewport.width, height: viewport.height, deviceScaleFactor: 1, mobile: false,
        screenOrientation: { type: viewport.type, angle: viewport.angle },
      }, session);
      // Reload each fixture so stress styles and content do not accumulate.
      const loaded = nextEvent('Page.loadEventFired');
      await command('Page.navigate', { url: base + path }, session);
      await loaded;
      await ready(path === '/' ? 'Welcome to the storefront' : 'Page not available');
      await checkSemantics();
      assert.equal(await evaluate(`screen.orientation.type`), viewport.type.replace('Primary', '-primary'));
      // WCAG 1.4.12 spacing conditions, plus separately identified text-size stress.
      await evaluate(`(() => {
        const style = document.createElement('style');
        style.textContent = 'html { font-size: 200% !important; } * { line-height: 1.5 !important; letter-spacing: .12em !important; word-spacing: .16em !important; } p { margin-bottom: 2em !important; }';
        document.head.append(style);
        document.querySelector('h1').textContent += ' ' + 'LongContent'.repeat(30);
        document.querySelector('nav a').textContent = 'Storefront entry navigation';
      })()`);
      assert.equal(await evaluate(`document.documentElement.scrollWidth <= innerWidth`), true);
      assert.equal(await evaluate(`[...document.querySelectorAll('main, nav, h1, p, a:not(.skip-link)')].every(el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.left >= 0 && r.right <= innerWidth; })`), true);
      // Test fixtures alter only text, never hrefs, application routes or business evidence.
      await evaluate(`document.body.tabIndex = -1; document.body.focus(); document.body.removeAttribute('tabindex');`);
      await key('Tab', 'Tab', 9);
      assert.equal(await evaluate('document.activeElement.className'), 'skip-link');
      await checkFocusedLink();
      await key('Tab', 'Tab', 9);
      assert.equal(await evaluate(`document.activeElement.closest('nav') !== null`), true);
      await checkFocusedLink();
      await key('Tab', 'Tab', 9, 8);
      assert.equal(await evaluate('document.activeElement.className'), 'skip-link');
      await key('Enter', 'Enter', 13);
      // Allow native fragment/popstate delivery and the following Angular render to settle.
      await evaluate('new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))');
      await waitFor(`document.activeElement.id === 'main-content' && document.querySelector('[role="status"]').textContent === ''`);
      assert.equal(await evaluate('location.pathname'), path);
      assert.equal(await evaluate('document.activeElement.id'), 'main-content');
      if (path === '/missing') {
        await key('Tab', 'Tab', 9);
        assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Return to the storefront');
        await checkFocusedLink();
        await key('Enter', 'Enter', 13);
        await checkContext('Welcome to the storefront', 'Storefront', 'page');
      }
      console.log(`PASS: ${path} ${viewport.label} ${viewport.width}x${viewport.height}, text spacing, long content, wrapped navigation, unobscured focus and keyboard bypass/recovery`);
    }
  }
  {
  catalogueFixture = { status: 200, body: { items: [], pageSize: 20, nextCursor: null } };
  let release;
  catalogueRelease = new Promise(resolve => { release = resolve; });
  await command('Page.navigate', { url: base }, session);
  await ready('Welcome to the storefront');
  await waitFor(`document.querySelector('section [role=status]')?.textContent === 'Checking catalogue…'`);
  assert.equal(await evaluate(`document.querySelector('section button').disabled`), false);
  release();
  catalogueRelease = undefined;
  await waitFor(`document.querySelector('section [role=status]')?.textContent.includes('No products are currently available')`);
  await checkSemantics();
  await waitFor(`document.activeElement.id === 'main-content'`);
  await evaluate('new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))');
  await evaluate(`document.querySelector('section button').focus()`);
  const beforeRecheck = catalogueRequestCount;
  catalogueFixture = { status: 503, body: { type: 'about:blank', title: 'Service Unavailable', status: 503, correlationId: 'browser-fixture' } };
  await key('Enter', 'Enter', 13);
  await waitFor(`document.querySelector('section [role=status]')?.textContent.includes('could not be confirmed')`);
  assert.equal(catalogueRequestCount, beforeRecheck + 1);
  assert.equal(await evaluate(`document.body.textContent.includes('No products are currently available')`), false);
  assert.equal(await evaluate(`document.body.textContent.includes('browser-fixture')`), false);
  assert.equal(await evaluate(`document.activeElement === document.querySelector('section button')`), true);
  assert.equal(await evaluate(`getComputedStyle(document.activeElement).outlineStyle !== 'none'`), true);
  catalogueFixture = { status: 200, body: { items: [{ productId: 'fixture-product', name: 'Synthetic accessory', description: 'Synthetic Product presentation fixture',
    family: 'Accessories', attributeStandardVersion: '1.0.0', variantDefiningAttributes: [],
    variants: [{ variantId: 'fixture-variant', attributes: {} }],
    media: [
      { mediaId: 'fixture-media', url: 'https://example.invalid/fixture.jpg', alternativeText: 'Synthetic accessory illustration' },
      { mediaId: 'variant-media', url: 'https://example.invalid/variant.jpg', alternativeText: 'Synthetic variant illustration', variantId: 'fixture-variant' },
    ] }], pageSize: 20, nextCursor: null } };
  await key('Enter', 'Enter', 13);
  await waitFor(`document.querySelector('section [role=status]')?.textContent.includes('1 products available')`);
  assert.equal(await evaluate(`document.querySelector('section article h3').textContent`), 'Synthetic accessory');
  assert.equal(await evaluate(`document.querySelector('section article p').textContent`), 'Synthetic Product presentation fixture');
  assert.equal(await evaluate(`document.querySelectorAll('section article').length`), 1);
  assert.equal(await evaluate(`document.body.textContent.includes('fixture-product')`), false);
  assert.equal(await evaluate(`document.body.textContent.includes('No products are currently available')`), false);
  await checkSemantics();
  console.log('PASS: synthetic catalogue loading, empty, unavailable, Product rendering, keyboard recheck and focus preservation');
  await evaluate(`document.querySelector('a[href="/products/fixture-product"]').focus()`);
  await key('Enter', 'Enter', 13);
  await waitFor(`location.pathname === '/products/fixture-product'
    && document.querySelector('main h1')?.textContent === 'Synthetic accessory'`);
  assert.equal(await evaluate(`document.activeElement === document.querySelector('main')`), true);
  assert.equal(await evaluate(`[...document.querySelectorAll('main [role=status]')]
    .some(status => status.textContent.trim() === 'Product details loaded.')`), true);
  assert.equal(await evaluate(`document.querySelector('label[for="product-variant"]').textContent`), 'Variant');
  await evaluate(`[...document.querySelectorAll('main a')].find(link => link.textContent === 'Back to Catalogue').focus()`);
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate(`document.activeElement.id`), 'product-variant');
  assert.equal(await evaluate(`document.querySelectorAll('main .media app-product-summary-image').length`), 1);
  // The headless DevTools session cannot operate the native macOS select popup.
  await evaluate(`(() => {
    const select = document.querySelector('#product-variant');
    select.value = 'fixture-variant';
    select.dispatchEvent(new Event('change', { bubbles: true }));
  })()`);
  await waitFor(`document.querySelector('#product-variant').value === 'fixture-variant'
    && document.querySelectorAll('main .media app-product-summary-image').length === 2`);
  await waitFor(`document.querySelector('.commercial [role=status]').textContent.includes('temporarily unavailable')`);
  await key('Tab', 'Tab', 9);
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Retry commercial details');
  await key('Enter', 'Enter', 13);
  await waitFor(`document.querySelector('.commercial [role=status]').textContent.includes('125,50')
    && document.querySelector('.commercial [role=status]').textContent.includes('Availability temporarily unavailable')`);
  assert.equal(await evaluate('document.activeElement.textContent.trim()'), 'Retry commercial details');
  console.log('PASS: commercial status, keyboard retry, partial recovery and focus retention (synthetic transport)');
  await evaluate(`[...document.querySelectorAll('main a')].find(link => link.textContent === 'Back to Catalogue').focus()`);
  await key('Enter', 'Enter', 13);
  await waitFor(`location.pathname === '/' && document.querySelector('section article h3')?.textContent === 'Synthetic accessory'`);
  console.log('PASS: synthetic Product detail keyboard navigation, route focus, variant keyboard focus, media update and return');
  }
  {
    catalogueFixture = { status: 200, body: { items: [], pageSize: 20, nextCursor: null } };
    await command('Page.navigate', { url: base }, session);
    await checkContext('Welcome to the storefront', 'Storefront', 'page');
    await waitFor(`document.querySelector('section [role=status]')?.textContent.includes('No products are currently available')`);
    await evaluate(`window.competingAnnouncements = false;
      window.announcementObserver = new MutationObserver(() => {
        const active = [...document.querySelectorAll('[role=status], [role=alert]')].filter(el => el.textContent.trim());
        if (active.length > 1) window.competingAnnouncements = true;
      });
      window.announcementObserver.observe(document.body, { subtree: true, childList: true, characterData: true });`);
    let started;
    let releaseAsset;
    const requested = new Promise(resolve => { started = resolve; });
    assetFailure = { file: failedChunk, started, release: new Promise(resolve => { releaseAsset = resolve; }) };
    // Existing wildcard destination only. Delay its real lazy asset; add no application routes.
    await evaluate(`history.pushState(null, '', '/pending-first'); dispatchEvent(new PopStateEvent('popstate'));`);
    await requested;
    await waitFor(`document.querySelector('[role=status]')?.textContent === 'Opening page…'`);
    assert.equal(await evaluate(`document.querySelector('section [role=status]').textContent`), '');
    await evaluate(`history.pushState(null, '', '/pending-second'); dispatchEvent(new PopStateEvent('popstate'));`);
    await waitFor(`document.querySelector('[role=status]')?.textContent === 'Opening page…'`);
    await evaluate(`document.querySelector('nav a').focus()`);
    await key('Enter', 'Enter', 13);
    await waitFor(`location.pathname === '/' && document.querySelector('section [role=status]')?.textContent.includes('No products are currently available')`);
    releaseAsset();
    await evaluate('new Promise(resolve => setTimeout(resolve, 100))');
    assert.equal(await evaluate(`document.querySelector('h1').textContent`), 'Welcome to the storefront');
    assert.equal(await evaluate(`document.activeElement.closest('nav') !== null`), true);

    let releaseOld;
    catalogueFixture = { status: 503, body: null }; // Retain malformed error coverage.
    catalogueRelease = new Promise(resolve => { releaseOld = resolve; });
    const before = catalogueRequestCount;
    await evaluate(`document.querySelector('section button').focus()`);
    await key('Enter', 'Enter', 13);
    // Ensure the old server fixture has been captured before issuing the newer intent.
    const deadline = Date.now() + 10000;
    while (catalogueRequestCount === before && Date.now() < deadline) await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(catalogueRequestCount, before + 1);
    catalogueRelease = undefined;
    catalogueFixture = { status: 200, body: { items: [], pageSize: 20, nextCursor: null } };
    await key('Enter', 'Enter', 13);
    await waitFor(`document.querySelector('section [role=status]')?.textContent.includes('No products are currently available')`);
    releaseOld();
    await evaluate('new Promise(resolve => setTimeout(resolve, 100))');
    assert.equal(await evaluate(`document.querySelector('section [role=status]').textContent`), 'No products are currently available to browse.');
    assert.equal(await evaluate('window.competingAnnouncements'), false);
    await evaluate('window.announcementObserver.disconnect()');
    await checkSemantics();
    console.log('PASS: overlapping wildcard navigation cancellation, exclusive announcements and obsolete catalogue suppression');
  }
  }
  console.log('These bounded checks do not certify WCAG conformance or replace manual assistive-technology/zoom review.');
} finally {
  chrome.kill();
  await new Promise(resolve => chrome.once('exit', resolve));
  server.close();
  await rm(profile, { recursive: true, force: true });
}
