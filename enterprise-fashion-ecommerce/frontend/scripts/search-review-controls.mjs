// Local operator controls for the disposable interactive Search qualification fixture.
import { createHash, X509Certificate } from 'node:crypto';
import { readFile, realpath, rm, stat, writeFile } from 'node:fs/promises';
import { request } from 'node:https';
import { basename, join } from 'node:path';
import { checkServerIdentity } from 'node:tls';
import { setTimeout as delay } from 'node:timers/promises';

async function main() {
  const [directory, action, ...extra] = process.argv.slice(2);
  const actions = ['chrome', 'withdraw', 'prepare-filters', 'withdraw-filter', 'block', 'release', 'status', 'hold-release', 'privacy'];
  if (!directory || extra.length || !actions.includes(action)) {
    throw new Error('Usage: node scripts/search-review-controls.mjs "$SEARCH_STATE" ' + actions.join('|'));
  }
  const state = await realpath(directory);
  const info = await stat(state);
  if (!basename(state).startsWith('storefront-search-review-') || !info.isDirectory()
      || (info.mode & 0o777) !== 0o700 || info.uid !== process.getuid()) {
    throw new Error('Expected the current private Search review directory');
  }
  const path = name => join(state, name);
  const { url, pin } = JSON.parse(await readFile(path('review.json'), 'utf8'));
  if (!/^https:\/\/127\.0\.0\.1:\d{1,5}$/.test(url) || !/^[A-Za-z0-9+/]{43}=$/.test(pin)) {
    throw new Error('Invalid loopback review metadata');
  }
  const read = name => readFile(path(name), 'utf8').catch(failure => {
    if (failure.code === 'ENOENT') return null;
    throw failure;
  });
  const signal = name => writeFile(path(name), '', { flag: 'wx', mode: 0o600 });
  const wait = async name => {
    const deadline = performance.now() + 10000;
    while (performance.now() < deadline) {
      const evidence = await read(name);
      if (evidence !== null) return evidence;
      await delay(30);
    }
    throw new Error('Expected fixture evidence did not arrive');
  };
  const perform = async (command, checkpoint) => {
    await signal(command);
    return wait(checkpoint);
  };
  const occupancy = async () => {
    const expiry = Number(await read('search-blocked'));
    return Number.isSafeInteger(expiry) && expiry > Date.now() && await read('search-released') === null;
  };

  switch (action) {
    case 'chrome':
      await signal('launch-chrome');
      console.log('Pinned disposable Chrome launch requested.');
      break;
    case 'withdraw':
      if (await read('search-first-withdrawn') === null) {
        await perform('withdraw-search-first', 'search-first-withdrawn');
      }
      console.log('Governed withdrawal confirmed. Restart the fixture to restore the original Product set.');
      break;
    case 'prepare-filters':
      if (await read('search-filters-ready') === null) {
        await perform('prepare-search-filters', 'search-filters-ready');
      }
      console.log('Filtering fixtures are ready. Restart the fixture to restore the keyword population.');
      break;
    case 'withdraw-filter':
      if (await read('filter-product-withdrawn') === null) {
        await perform('withdraw-filter-product', 'filter-product-withdrawn');
      }
      console.log('Governed withdrawal of filter-coat-21 confirmed.');
      break;
    case 'privacy':
      await rm(path('search-privacy-verified'), { force: true });
      await perform('verify-search-privacy', 'search-privacy-verified');
      console.log('Fixture query verified no Spring sessions or Search persistence.');
      break;
    case 'hold-release': {
      const trial = await read('search-held');
      if (!/^\d+$/.test(trial ?? '') || await read('search-hold-finished-' + trial) !== null) {
        throw new Error('No active delayed Search response');
      }
      const outcome = await perform('release-search-' + trial, 'search-hold-finished-' + trial);
      if (!['delivered', 'cancelled'].includes(outcome)) throw new Error('Invalid relay evidence');
      console.log('Held response finished: ' + outcome);
      break;
    }
    case 'status':
      if (await occupancy()) console.log('Both permits occupied. Cleanup still pending.');
      else console.log(await read('search-released') ?? 'No confirmed two-permit hold.');
      break;
    case 'release': {
      const existing = await read('search-released');
      console.log(existing ?? await perform('release-search', 'search-released'));
      break;
    }
    case 'block':
      await signal('probe-helper-active');
      try {
        if (await occupancy() || (await read('search-block-armed') !== null && await read('search-released') === null)) {
          throw new Error('Finish the current hold before starting another');
        }
        const ca = await readFile(path('cert.pem'));
        const digest = key => createHash('sha256').update(key).digest('base64');
        if (digest(new X509Certificate(ca).publicKey.export({ type: 'spki', format: 'der' })) !== pin) {
          throw new Error('Fixture certificate pin mismatch');
        }
        const probe = () => new Promise((resolve, reject) => {
          const call = request(url + '/api/v1/search/products?q=fixture+blocking', {
            ca, agent: false, headers: { 'Cache-Control': 'no-store' },
            checkServerIdentity: (host, peer) => checkServerIdentity(host, peer)
              ?? (digest(peer.pubkey) === pin ? undefined : new Error('Fixture TLS pin mismatch')),
          }, reply => {
            reply.on('error', reject);
            reply.resume();
            reply.on('end', () => resolve(reply.statusCode));
          });
          call.setTimeout(5000, () => call.destroy(new Error('Search probe timed out')));
          call.on('error', reject);
          call.end();
        });
        await rm(path('search-block-armed'), { force: true });
        await perform('block-search', 'search-block-armed');
        const responses = Promise.allSettled([probe(), probe()]);
        console.log('Two actual Search requests started.');
        const completed = await responses;
        if (!completed.every(response => response.status === 'fulfilled' && response.value === 503)) {
          throw new Error('Both probes did not receive HTTP 503');
        }
        console.log('Both probe HTTP responses expired (503).');
        await wait('search-blocked');
        if (!await occupancy()) throw new Error('No current two-permit hold confirmed');
        console.log('Both permits occupied. Cleanup still pending. Submit a third Search in Chrome to observe HTTP 429.');
      } finally {
        await rm(path('probe-helper-active'), { force: true });
      }
      break;
  }
}

main().catch(error => {
  console.error(error.code ? 'Search control could not access the local fixture (' + error.code + ')' : error.message);
  process.exitCode = 1;
});
