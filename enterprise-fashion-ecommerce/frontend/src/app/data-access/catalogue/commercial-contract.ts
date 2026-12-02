export type BasePrice =
  | { readonly status: 'CURRENT'; readonly amount: string; readonly currency: 'ZAR' }
  | { readonly status: 'NOT_ESTABLISHED' | 'UNAVAILABLE' };

export type Availability = 'POSITIVE' | 'ZERO' | 'NOT_ESTABLISHED' | 'UNAVAILABLE';
export interface CommercialDetail {
  readonly productId: string;
  readonly variantId: string;
  readonly basePrice: BasePrice;
  readonly availability: Availability;
}

type WireObject = Record<string, unknown>;
class DecimalToken {
  constructor(readonly text: string) {}
}

/** This contract contains only objects, string values and one exact decimal token. */
function readWireObject(source: string): WireObject {
  const token = /[ \t\r\n]*(?:"(?:[^"\\\u0000-\u001f]|\\(?:["\\/bfnrt]|u[\da-fA-F]{4}))*"|[{}:,]|-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?)/y;
  let position = 0;
  const next = (): string => {
    token.lastIndex = position;
    const result = token.exec(source);
    if (!result) throw new Error('Invalid commercial JSON token');
    position = token.lastIndex;
    return result[0].trim();
  };
  const read = (depth: number): WireObject => {
    const result: WireObject = Object.create(null);
    let key = next();
    if (key === '}') return result;
    for (;;) {
      if (!key.startsWith('"')) throw new Error('Expected commercial field');
      const name = JSON.parse(key) as string;
      if (Object.hasOwn(result, name) || next() !== ':') throw new Error('Invalid commercial field');
      const value = next();
      if (value === '{' && depth === 0) result[name] = read(1);
      else if (value.startsWith('"')) result[name] = JSON.parse(value) as string;
      else if (/^-?\d/.test(value)) result[name] = new DecimalToken(value);
      else throw new Error('Invalid commercial field value');
      const delimiter = next();
      if (delimiter === '}') return result;
      if (delimiter !== ',') throw new Error('Invalid commercial delimiter');
      key = next();
    }
  };
  if (next() !== '{') throw new Error('Expected commercial object');
  const result = read(0);
  if (!/^[ \t\r\n]*$/.test(source.slice(position))) throw new Error('Trailing commercial input');
  return result;
}

function exactDecimal(token: string): string | null {
  const match = /^(\d+)(?:\.(\d+))?(?:[eE]([+-]?\d{1,3}))?$/.exec(token);
  if (!match) return null;
  const [, whole, fraction = '', exponent = '0'] = match;
  const digits = whole + fraction;
  const point = whole.length + Number(exponent);
  // Bound presentation length. Preserve all supported digits, including fractional precision.
  if (!/[1-9]/.test(digits) || digits.length > 128 || point > 128 || digits.length - point > 128) return null;
  const integer = (point > 0 ? digits.slice(0, point).padEnd(point, '0') : '0').replace(/^0+(?=\d)/, '');
  const decimals = point <= 0 ? '0'.repeat(-point) + digits : digits.slice(point);
  return decimals ? `${integer}.${decimals}` : integer;
}

function isShape(value: unknown, keys: readonly string[]): value is WireObject {
  return value !== null && typeof value === 'object' && Object.getPrototypeOf(value) === null
    && Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
}

export function validateCommercialDetail(body: string | null, productId: string, variantId: string): CommercialDetail | null {
  if (typeof body !== 'string' || !body.length || body.length > 4096) return null;
  try {
    const value = readWireObject(body);
    const availability = value['availability'];
    if (!isShape(value, ['productId', 'variantId', 'basePrice', 'availability'])
        || value['productId'] !== productId || value['variantId'] !== variantId
        || (availability !== 'POSITIVE' && availability !== 'ZERO'
            && availability !== 'NOT_ESTABLISHED' && availability !== 'UNAVAILABLE')) return null;
    const raw = value['basePrice'];
    if (isShape(raw, ['status']) && (raw['status'] === 'NOT_ESTABLISHED' || raw['status'] === 'UNAVAILABLE')) {
      return { productId, variantId, availability, basePrice: { status: raw['status'] } };
    }
    if (!isShape(raw, ['status', 'amount', 'currency']) || raw['status'] !== 'CURRENT'
        || raw['currency'] !== 'ZAR' || !(raw['amount'] instanceof DecimalToken)) return null;
    const amount = exactDecimal(raw['amount'].text);
    return amount === null ? null : { productId, variantId, availability, basePrice: { status: 'CURRENT', amount, currency: 'ZAR' } };
  } catch {
    return null;
  }
}

/** Group the decimal digits directly rather than converting exact Money to a JS number. */
export function formatZarBasePrice(amount: string): string {
  const [whole, fraction = ''] = amount.split('.');
  return `R ${whole.replace(/\B(?=(\d{3})+(?!\d))/g, '\u00a0')},${fraction.padEnd(2, '0')}`;
}
