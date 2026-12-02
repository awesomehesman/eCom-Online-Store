import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { CartClient, validateCart } from './cart-client';

describe('Controlled Cart client', () => {
  const base = '/api/v1/cart';
  const cartId = 'e33ff100-9e32-42a4-9cff-c2b94d58f044';
  const otherCart = '49998320-3667-4908-9ed0-c7fbbaf5dbfa';
  const hintKey = 'cart-operation:' + cartId;
  const subject = {productId: 'coat', variantId: 'medium'};
  const headers = {'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'cart-test'};
  let client: CartClient;
  let http: HttpTestingController;

  beforeEach(() => {
    sessionStorage.removeItem(hintKey);
    TestBed.configureTestingModule({providers: [provideHttpClient(), provideHttpClientTesting()]});
    client = TestBed.inject(CartClient);
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => {
    http.verify();
    sessionStorage.removeItem(hintKey);
  });

  function snapshot(id = cartId, revision = 0): void {
    http.expectOne(base).flush(JSON.stringify({cartId: id, revision, items: []}), {headers});
  }

  function outcome(operationId: string, state: string, id = cartId): string {
    return JSON.stringify({cartId: id, operationId, outcome: state});
  }

  function uncertainChange(): Record<string, unknown> {
    client.refresh();
    snapshot();
    client.mutate('ADD', subject, 2);
    const request = http.expectOne(base + '/operations');
    request.error(new ProgressEvent('network'));
    snapshot();
    return request.request.body as Record<string, unknown>;
  }

  it('rejects extra fields, duplicate subjects and unsupported quantities', () => {
    const item = {subject, quantity: 1};
    const body = {cartId, revision: 2, items: [item]};
    expect(validateCart(body)).toEqual(body);
    expect(validateCart({...body, total: 100})).toBeNull();
    expect(validateCart({...body, items: [item, item]})).toBeNull();
    for (const quantity of [0, -1, 1.5, '1', 100]) {
      expect(validateCart({...body, items: [{subject, quantity}]})).toBeNull();
    }
  });

  it('rejects a fractional wire quantity even if JavaScript would round it to an integer', () => {
    client.refresh();
    http.expectOne(base).flush(
      `{"cartId":"${cartId}","revision":0,"items":[{"subject":{"productId":"coat","variantId":"medium"},"quantity":1.000000000000000001}]}`,
      {headers},
    );
    expect(client.status()).toBe('error');
    expect(client.snapshot()).toBeNull();
  });

  it('holds uncertain intent, reconciles the original operation and renders only persisted state', () => {
    client.refresh();
    http.expectOne(base).flush(JSON.stringify({cartId, revision: 0, items: []}), {headers});
    client.mutate('ADD', subject, 2);
    const first = http.expectOne(base + '/operations');
    const original = first.request.body as {operationId: string};
    expect(client.snapshot()?.items).toEqual([]);
    client.mutate('ADD', subject, 3);
    http.expectNone(base + '/operations');
    first.error(new ProgressEvent('network'));
    http.expectOne(base).flush(JSON.stringify({cartId, revision: 0, items: []}), {headers});
    expect(client.uncertain()?.operationId).toBe(original.operationId);
    client.reconcile();
    const observation = http.expectOne(base + '/reconcile');
    expect(observation.request.body).toEqual(original);
    observation.flush(outcome(original.operationId, 'ABSENT'), {headers});
    const replay = http.expectOne(base + '/operations');
    expect(replay.request.body).toEqual(original);
    replay.flush(outcome(original.operationId, 'COMMITTED'), {headers});
    http.expectOne(base).flush(JSON.stringify({cartId, revision: 1, items: [{subject, quantity: 2}]}), {headers});
    expect(client.uncertain()).toBeNull();
    expect(client.snapshot()?.items).toEqual([{subject, quantity: 2}]);
  });

  it('discards uncertain recovery when the authorized Cart identity changes', () => {
    const original = uncertainChange();
    expect(client.uncertain()?.operationId).toBe(original['operationId'] as string);
    client.refresh();
    snapshot(otherCart);
    expect(client.uncertain()).toBeNull();
    expect(client.message()).toBe('');
    expect(sessionStorage.getItem(hintKey)).toBeNull();
    client.reconcile();
    http.expectNone(base + '/reconcile');
  });

  it('clears stored and in-memory recovery on verified concealment', () => {
    uncertainChange();
    client.refresh();
    http.expectOne(base).flush('{"type":"about:blank","title":"Not Found","status":404,"correlationId":"cart-test"}', {
      status: 404, statusText: 'Not Found', headers: {...headers, 'Content-Type': 'application/problem+json'},
    });
    expect(client.status()).toBe('concealed');
    expect(client.snapshot()).toBeNull();
    expect(client.uncertain()).toBeNull();
    expect(sessionStorage.getItem(hintKey)).toBeNull();
    client.reconcile();
    http.expectNone(base + '/reconcile');
  });

  it('rejects cross-Cart and ambiguous hints and never turns a stored hint into an automatic mutation', () => {
    const intent = {productId: 'coat', variantId: 'large', action: 'ADD', quantity: 3, revision: 0,
      operationId: '8d405ee1-aa1a-4c3d-8233-ed4480142ffe'};
    for (const hint of [
      JSON.stringify({cartId: otherCart, intent}),
      JSON.stringify({cartId, intent: {...intent, extra: true}}),
      JSON.stringify({cartId, intent}).replace('"quantity":3', '"quantity":2,"quantity":3'),
    ]) {
      sessionStorage.setItem(hintKey, hint);
      client.refresh();
      snapshot();
      expect(client.uncertain()).toBeNull();
    }
    sessionStorage.setItem(hintKey, JSON.stringify({cartId, intent}));
    client.refresh();
    snapshot();
    expect(client.uncertain()?.operationId).toBe(intent.operationId);
    client.reconcile();
    const check = http.expectOne(base + '/reconcile');
    expect(check.request.body).toEqual({...intent, cartId});
    check.flush(outcome(intent.operationId, 'ABSENT'), {headers});
    http.expectNone(base + '/operations');
    snapshot();
    expect(client.uncertain()).toBeNull();
  });

  it('preserves the original operation in memory when tab storage is unavailable', () => {
    spyOn(Storage.prototype, 'setItem').and.throwError('Unavailable storage');
    spyOn(Storage.prototype, 'getItem').and.throwError('Unavailable storage');
    const original = uncertainChange();
    client.refresh();
    snapshot();
    client.reconcile();
    const request = http.expectOne(base + '/reconcile');
    expect(request.request.body).toEqual(original);
    request.flush(outcome(original['operationId'] as string, 'COMMITTED'), {headers});
    snapshot(cartId, 1);
    expect(client.uncertain()).toBeNull();
  });

  it('restores the same operation for observation after recreating the client during uncertainty', () => {
    const original = uncertainChange();
    const reloaded = TestBed.runInInjectionContext(() => new CartClient());
    reloaded.refresh();
    snapshot(cartId, 1);
    expect(reloaded.uncertain()?.operationId).toBe(original['operationId'] as string);
    reloaded.reconcile();
    const request = http.expectOne(base + '/reconcile');
    expect(request.request.body).toEqual(original);
    request.flush(outcome(original['operationId'] as string, 'COMMITTED'), {headers});
    snapshot(cartId, 1);
    expect(reloaded.uncertain()).toBeNull();
  });

  it('rejects duplicate members and over-limit reads, including escaped member aliases', () => {
    for (const invalid of [
      `{"cartId":"${cartId}","revision":0,"revision":1,"items":[]}`,
      `{"cartId":"${cartId}","revision":0,"items":[{"subject":{"productId":"coat","variantId":"s","\\u0076ariantId":"m"},"quantity":1}]}`,
      JSON.stringify({cartId, revision: 0, items: []}) + ' '.repeat(32_769),
    ]) {
      client.refresh();
      http.expectOne(base).flush(invalid, {headers});
      expect(client.status()).toBe('error');
      expect(client.snapshot()).toBeNull();
    }
  });

  it('never confirms a mutation from an ambiguous initial reply', () => {
    client.refresh();
    snapshot();
    client.mutate('ADD', subject, 2);
    const request = http.expectOne(base + '/operations');
    const id = (request.request.body as {operationId: string}).operationId;
    request.flush(outcome(id, 'COMMITTED').replace('"outcome":', '"outcome":"CONFLICT","outcome":'), {headers});
    expect(client.uncertain()?.operationId).toBe(id);
    expect(client.message()).toContain('unconfirmed');
    expect(client.snapshot()?.revision).toBe(0);
    http.expectNone(base);
  });

  it('keeps uncertainty on ambiguous, oversized, substituted or open operation responses', () => {
    const original = uncertainChange();
    const id = original['operationId'] as string;
    for (const invalid of [
      outcome(id, 'COMMITTED').replace('"outcome":', '"outcome":"ABSENT","outcome":'),
      outcome(id, 'COMMITTED', otherCart),
      outcome(cartId, 'COMMITTED'),
      outcome(id, 'COMMITTED') + ' '.repeat(4097),
      JSON.stringify({cartId, operationId: id, outcome: 'COMMITTED', extra: true}),
    ]) {
      client.reconcile();
      const check = http.expectOne(base + '/reconcile');
      expect(check.request.body).toEqual(original);
      check.flush(invalid, {headers});
      expect(client.uncertain()?.operationId).toBe(id);
      expect(client.message()).toContain('unconfirmed');
      http.expectNone(base + '/operations');
      http.expectNone(base);
    }
  });

  it('does not treat a duplicate-member Problem as verified concealment', () => {
    const original = uncertainChange();
    client.refresh();
    http.expectOne(base).flush(
      '{"type":"about:blank","title":"Not Found","status":404,"status":404,"correlationId":"cart-test"}',
      {status: 404, statusText: 'Not Found', headers: {...headers, 'Content-Type': 'application/problem+json'}},
    );
    expect(client.status()).toBe('error');
    expect(client.uncertain()).toBeNull();
    client.refresh();
    snapshot();
    expect(client.uncertain()?.operationId).toBe(original['operationId'] as string);
  });
});
