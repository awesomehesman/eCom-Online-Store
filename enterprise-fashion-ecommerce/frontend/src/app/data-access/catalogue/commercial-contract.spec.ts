import { formatZarBasePrice, validateCommercialDetail } from './commercial-contract';

describe('Commercial detail contract', () => {
  const price = '{"status":"CURRENT","amount":125.50,"currency":"ZAR"}';
  const wire = (basePrice = price, availability = 'POSITIVE') =>
    `{"productId":"p","variantId":"v","basePrice":${basePrice},"availability":"${availability}"}`;

  it('retains exact decimals, including exponent notation and fractional precision', () => {
    const detail = validateCommercialDetail(wire(price.replace('125.50', '1.123456789012345678901E+2')), 'p', 'v');
    expect(detail?.basePrice).toEqual({ status: 'CURRENT', amount: '112.3456789012345678901', currency: 'ZAR' });
    expect(formatZarBasePrice('1234567.999')).toBe('R\u00a01\u00a0234\u00a0567,999');
  });

  it('rejects substituted, duplicate, open, malformed and unsupported observations', () => {
    for (const body of [
      wire().replace('"p"', '"other"'), wire().replace('"v"', '"other"'),
      wire().replace('"variantId":"v",', ''), wire().replace('"variantId":', '"variantId":"v","variantId":'),
      wire().replace('"availability":', '"quantity":12,"availability":'), wire(undefined, 'MAYBE'),
      wire('{"status":"UNKNOWN"}'), wire('{"status":"UNAVAILABLE","amount":12}'),
      wire(price.replace('125.50', '"125.50"')), wire(price.replace('125.50', '0')),
      wire(price.replace('125.50', '-1')), wire(price.replace('125.50', '1e10000')),
      wire(price.replace('ZAR', 'USD')), wire().slice(0, -1), wire() + '{}',
    ]) expect(validateCommercialDetail(body, 'p', 'v')).withContext(body).toBeNull();
  });

  it('retains unconfirmed price and confirmed zero independently', () => {
    expect(validateCommercialDetail(wire('{"status":"NOT_ESTABLISHED"}', 'ZERO'), 'p', 'v')).toEqual({
      productId: 'p', variantId: 'v', basePrice: {status: 'NOT_ESTABLISHED'}, availability: 'ZERO',
    });
  });
});
