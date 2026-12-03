import { HttpHeaders } from '@angular/common/http';
import { checkoutHeadersValid, parseCheckoutResponse } from './checkout-client';

describe('Controlled Checkout response', () => {
  const cartId = '1368ac3a-9a25-4d48-8d29-4ebfca3f3481';
  const id = '022f345b-43b5-44ac-9b72-6efa744d67e0';
  const quote = '10de49ac-f309-4729-ae5c-a824dbc2d73b';
  const command = {action: 'ACKNOWLEDGE', cartId, checkoutId: id, revision: 1, quote, initiationId: cartId} as const;
  const body = {cartId, action: command.action, requestRevision: 1, requestQuote: quote,
    attempt: {id, initiationId: cartId, cartRevision: 1, revision: 5, status: 'READY', reason: null, quote, lines: [
    {productId: 'coat', variantId: 'medium', quantity: 2, basePrice: '123.456789000000123'},
  ]}};

  it('accepts an exact response and preserves the Pricing decimal string', () => {
    expect(parseCheckoutResponse(JSON.stringify(body), command)?.lines[0].basePrice).toBe('123.456789000000123');
  });

  it('rejects a substituted owner scope or attempt, duplicate fields and an unsupported numeric token', () => {
    const json = JSON.stringify(body);
    for (const value of [
      json.replace(cartId, id),
      json.replace(id, quote),
      json.replace('"status":', '"\\u0073tatus":"READY","status":'),
      json.replace('"status":',  '"status":"BLOCKED","status":'),
      json.replace('"quantity":2', '"quantity":2.00000000000000001'),
      json.replace('"basePrice":', '"currency":"ZAR","basePrice":'),
      json + ' '.repeat(32768),
    ]) expect(parseCheckoutResponse(value, command)).toBeUndefined();
  });

  it('withholds ambiguous readiness and allows a confirmed empty observation only for an observe request', () => {
    const none = JSON.stringify({cartId, action: 'OBSERVE', requestRevision: null, requestQuote: null, attempt: null});
    expect(parseCheckoutResponse(none, command)).toBeUndefined();
    expect(parseCheckoutResponse(none, {action: 'OBSERVE', cartId})).toBeNull();
    expect(parseCheckoutResponse(JSON.stringify({...body, attempt: {...body.attempt, quote: null}}), command))
      .toBeUndefined();
  });

  it('requires one exact value for every required response header', () => {
    const headers = new HttpHeaders({'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'trace-1'});
    expect(checkoutHeadersValid(headers)).toBeTrue();
    for (const key of headers.keys()) {
      expect(checkoutHeadersValid(headers.append(key, headers.get(key)!))).toBeFalse();
      expect(checkoutHeadersValid(headers.set(key, headers.get(key)! + ', ' + headers.get(key)!))).toBeFalse();
    }
  });

  it('rejects malformed or mismatched acknowledgement outcomes and checks cancellation semantics', () => {
    for (const changes of [{revision: 1}, {quote: id}, {status: 'UNSUPPORTED'}, {initiationId: id}]) {
      expect(parseCheckoutResponse(JSON.stringify({...body, attempt: {...body.attempt, ...changes}}), command))
        .toBeUndefined();
    }
    expect(parseCheckoutResponse(JSON.stringify({...body, requestQuote: id}), command)).toBeUndefined();
    expect(parseCheckoutResponse(JSON.stringify(body).slice(0, -1), command)).toBeUndefined();

    const cancel = {action: 'CANCEL', cartId, checkoutId: id, initiationId: cartId, revision: 1} as const;
    const cancelled = {...body, action: cancel.action, requestQuote: null, attempt: {
      ...body.attempt, status: 'CANCELLED', reason: 'CUSTOMER_CANCELLED', quote: null,
      lines: [{...body.attempt.lines[0], basePrice: null}],
    }};
    expect(parseCheckoutResponse(JSON.stringify(cancelled), cancel)?.status).toBe('CANCELLED');
    for (const changes of [{status: 'READY'}, {status: 'INVALIDATED', reason: 'CART_CHANGED'}, {reason: 'PRICE_CHANGED'}]) {
      expect(parseCheckoutResponse(JSON.stringify({...cancelled, attempt: {...cancelled.attempt, ...changes}}), cancel))
        .toBeUndefined();
    }
  });

  it('accepts only the correlated historical initiation and exact scoped observation', () => {
    const initiate = {action: 'INITIATE', cartId, operationId: cartId, revision: 1} as const;
    const initiated = {...body, action: initiate.action, requestQuote: null, attempt: {
      ...body.attempt, status: 'INITIATED', revision: 0, quote: null,
      lines: [{...body.attempt.lines[0], basePrice: null}],
    }};
    expect(parseCheckoutResponse(JSON.stringify(initiated), initiate)?.status).toBe('INITIATED');
    expect(parseCheckoutResponse(JSON.stringify(initiated), {...initiate, operationId: id})).toBeUndefined();
    expect(parseCheckoutResponse(JSON.stringify(initiated), {...initiate, revision: 2})).toBeUndefined();
    const observe = {action: 'OBSERVE', cartId, checkoutId: id, initiationId: cartId} as const;
    const current = {...body, action: observe.action, requestQuote: null, requestRevision: null};
    expect(parseCheckoutResponse(JSON.stringify(current), observe)?.status).toBe('READY');
    expect(parseCheckoutResponse(JSON.stringify(current), {...observe, checkoutId: quote})).toBeUndefined();
    expect(parseCheckoutResponse(JSON.stringify(current), {...observe, initiationId: quote})).toBeUndefined();
  });
});
