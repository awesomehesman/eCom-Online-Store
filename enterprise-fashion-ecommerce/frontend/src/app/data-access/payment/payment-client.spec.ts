import { parsePurchaseResponse, PurchaseCommand } from './payment-client';

describe('Controlled purchase response', () => {
  const cartId = '1368ac3a-9a25-4d48-8d29-4ebfca3f3481';
  const checkoutId = '022f345b-43b5-44ac-9b72-6efa744d67e0';
  const operationId = '10de49ac-f309-4729-ae5c-a824dbc2d73b';
  const command: PurchaseCommand = {action: 'OBSERVE', cartId, checkoutId, operationId};
  const response = {...command, revision: null, acknowledgement: null, review: null,
    result: {outcome: 'CONFIRMED', orderId: checkoutId, amount: '125.50', currency: 'ZAR'}} as const;

  it('accepts an exact scoped confirmed Order and preserves decimal money', () => {
    expect(parsePurchaseResponse(JSON.stringify(response), command)).toEqual({result: response.result});
  });

  it('rejects substituted operations, unknown fields, duplicate escaped members and unsupported amounts', () => {
    const json = JSON.stringify(response);
    for (const invalid of [
      JSON.stringify({...response, operationId: checkoutId}),
      JSON.stringify({...response, result: {...response.result, extra: true}}),
      json.replace('"outcome":', '"\\u006futcome":"CONFIRMED","outcome":'),
      json.replace('"125.50"', '"125.501"'),
      json + ' '.repeat(4096),
    ]) expect(parsePurchaseResponse(invalid, command)).toBeUndefined();
  });

  it('never accepts an Order reference from a pending outcome', () => {
    expect(parsePurchaseResponse(JSON.stringify({...response, result: {...response.result, outcome: 'PENDING'}}),
      command)).toBeUndefined();
    const pending = {...response.result, outcome: 'PENDING', orderId: null} as const;
    expect(parsePurchaseResponse(JSON.stringify({...response, result: pending}), command)).toEqual({result: pending});
  });
});
