import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import {
  CategoryNavigation, ProductSearchClient, SearchObservation, productSearchSizes,
  validatePriceInput, canonicalizePriceInput, compareDecimalStrings, validatePriceBounds,
} from './product-search-client';

const path = '/api/v1/search/products';
const headers = { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'synthetic-id' };
const page = {
  items: [{ productId: 'Product_A', name: '<b>Shirt</b>' }], pageSize: 1, nextCursor: 'synthetic_cursor',
  source: 'PRODUCT', coverage: 'COMPLETE', currentness: 'REVALIDATED_FOR_RESPONSE',
};

describe('ProductSearchClient', () => {
  let client: ProductSearchClient;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), ProductSearchClient] });
    client = TestBed.inject(ProductSearchClient);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function request(body: string, status = 200, responseHeaders = headers): SearchObservation | undefined {
    let result: SearchObservation | undefined;
    client.search({ query: 'linen', pageSize: 1, cursor: null }).subscribe(value => result = value);
    http.expectOne(req => req.url === path).flush(body, { status, statusText: 'Fixture', headers: responseHeaders });
    return result;
  }

  const category = { categoryId: '00000000-0000-4000-8000-000000000009', label: 'Coats' };
  const categoryHeaders = { ...headers, 'Referrer-Policy': 'no-referrer' };

  function readCategories(body: string, status = 200, responseHeaders = categoryHeaders): CategoryNavigation | undefined {
    let result: CategoryNavigation | undefined;
    client.categories().subscribe(value => result = value);
    const pending = http.expectOne('/api/v1/search/categories');
    expect(pending.request.method).toBe('GET');
    expect(pending.request.credentials).toBe('omit');
    expect(pending.request.cache).toBe('no-store');
    pending.flush(body, {status, statusText: 'Fixture', headers: responseHeaders});
    return result;
  }

  it('requires a complete, bounded navigation response and distinguishes empty and unavailable', () => {
    expect(readCategories(JSON.stringify({items: [category], coverage: 'COMPLETE'})))
      .toEqual({kind: 'available', items: [category]});
    expect(readCategories('{"items":[],"coverage":"COMPLETE"}')).toEqual({kind: 'empty'});
    expect(readCategories(JSON.stringify({type: 'about:blank', title: 'Service Unavailable', status: 503,
      code: 'CATEGORY_NAVIGATION_UNAVAILABLE', correlationId: 'synthetic-id'}), 503,
      {...categoryHeaders, 'Content-Type': 'application/problem+json'})).toEqual({kind: 'unavailable'});
  });

  it('rejects malformed, duplicate, oversized and contradictory Category evidence as a whole', () => {
    const malformed: string[] = [
      JSON.stringify({items: [category, category], coverage: 'COMPLETE'}),
      JSON.stringify({items: [{...category, categoryId: ''}], coverage: 'COMPLETE'}),
      JSON.stringify({items: [{...category, categoryId: category.categoryId + '\n'}], coverage: 'COMPLETE'}),
      JSON.stringify({items: [{...category, categoryId: category.categoryId.replace('4000', '1000')}], coverage: 'COMPLETE'}),
      JSON.stringify({items: [{categoryId: category.categoryId}], coverage: 'COMPLETE'}),
      JSON.stringify({items: [{...category, label: '  '}], coverage: 'COMPLETE'}),
      JSON.stringify({items: [{...category, revision: 1}], coverage: 'COMPLETE'}),
      JSON.stringify({items: Array.from({length: 101}, () => category), coverage: 'COMPLETE'}),
      '{"items":[],"coverage":"PARTIAL"}',
      '{"items":[],"items":[],"coverage":"COMPLETE"}',
    ];
    for (const body of malformed) expect(readCategories(body)).toEqual({kind: 'malformed'});
  });

  it('serializes the exact Category identifier alongside combined criteria and a frozen cursor', () => {
    client.search({categoryId: category.categoryId, query: 'coat', size: 'Apparel:M', colour: 'BLACK',
      minPrice: '25', maxPrice: '80', sort: 'name-asc', pageSize: 1, cursor: 'kept'}).subscribe();
    const pending = http.expectOne(req => req.url === path);
    expect(pending.request.params.getAll('categoryId')).toEqual([category.categoryId]);
    expect(pending.request.params.get('cursor')).toBe('kept');
    expect(pending.request.params.get('currency')).toBe('ZAR');
    expect(pending.request.urlWithParams).not.toContain(category.label);
    pending.flush(JSON.stringify(page), {headers});
  });

  it('uses the exact GET boundary, encodes literal criteria and omits credentials and referrers', () => {
    let result: SearchObservation | undefined;
    client.search({ query: ' a+é & b% ', pageSize: 1, cursor: 'synthetic_cursor' }).subscribe(value => result = value);
    const pending = http.expectOne(req => req.url === path);
    const { request } = pending;
    expect(request.method).toBe('GET');
    expect(request.urlWithParams).toBe(path + '?q=%20a%2B%C3%A9%20%26%20b%25%20&pageSize=1&cursor=synthetic_cursor');
    expect(request.credentials).toBe('omit');
    expect(request.cache).toBe('no-store');
    expect(request.headers.get('Cache-Control')).toBe('no-store');
    pending.flush(JSON.stringify(page), { headers });
    expect(result).toEqual({ kind: 'page', page: { items: page.items, nextCursor: page.nextCursor } });
  });

  it('encodes each canonical Size for filter-only browsing and omits absent criteria', () => {
    const sizes = Object.values(productSearchSizes).flat();
    expect(new Set(sizes).size).toBe(29);
    for (const size of sizes) {
      client.search({ size, pageSize: 1, cursor: null }).subscribe();
      const pending = http.expectOne(req => req.url === path);
      expect(pending.request.urlWithParams).toBe(path + '?size=' + size + '&pageSize=1');
      pending.flush(JSON.stringify(page), { headers });
    }
    client.search({
      query: 'linen & silk', size: 'Apparel:M', colour: 'BLACK', sort: 'name-asc', pageSize: 1, cursor: 'kept',
    }).subscribe();
    const pending = http.expectOne(req => req.url === path);
    expect(pending.request.urlWithParams).toBe(path
      + '?q=linen%20%26%20silk&size=Apparel:M&colour=BLACK&sort=name-asc&pageSize=1&cursor=kept');
    pending.flush(JSON.stringify(page), { headers });
  });

  it('preserves Name A–Z server order and rejects duplicates in either order mode', () => {
    const items = [{ productId: 'Z', name: 'Alpha' }, { productId: 'A', name: 'Zulu' }];
    const observations: SearchObservation[] = [];
    for (const [sort, results] of [
      ['name-asc', items], ['name-asc', [items[0], items[0]]], ['product-id-asc', items],
    ] as const) {
      client.search({ colour: 'BLACK', sort, pageSize: 2, cursor: null }).subscribe(result => observations.push(result));
      const req = http.expectOne(req => req.url === path);
      expect(req.request.params.get('sort')).toBe(sort);
      req.flush(JSON.stringify({ ...page, items: results, pageSize: 2, nextCursor: null }), { headers });
    }
    expect(observations).toEqual([{ kind: 'page', page: { items, nextCursor: null } }, { kind: 'error' }, { kind: 'error' }]);
  });

  it('accepts a verified empty page only with coherent metadata and headers', () => {
    const empty = { ...page, items: [], nextCursor: null };
    expect(request(JSON.stringify(empty))).toEqual({ kind: 'page', page: { items: [], nextCursor: null } });
    expect(request(JSON.stringify(empty), 200, { ...headers, 'Cache-Control': 'public' })).toEqual({ kind: 'error' });
    expect(request(JSON.stringify({ ...empty, coverage: 'PARTIAL' }))).toEqual({ kind: 'error' });
  });

  it('rejects malformed, oversized, duplicate, open, out-of-order and uncorrelated results', () => {
    const invalid = [
      'invalid JSON',
      JSON.stringify({ ...page, pageSize: 2 }),
      JSON.stringify({ ...page, items: [], nextCursor: 'invalid_empty' }),
      JSON.stringify({ ...page, items: [{ ...page.items[0], price: 20 }] }),
      JSON.stringify({ ...page, items: [{ productId: '../path', name: 'Unsafe' }] }),
      JSON.stringify({ ...page, items: [{ productId: 'A', name: '界'.repeat(22000) }] }),
      JSON.stringify(page).replace('"source":', '"s\\u006furce":"PRODUCT","source":'),
      JSON.stringify(page).replace('"name":', '"name":"Duplicate","name":'),
    ];
    for (const body of invalid) expect(request(body)).toEqual({ kind: 'error' });
    for (const productIds of [['B', 'A'], ['A', 'A']]) {
      let result: SearchObservation | undefined;
      client.search({ query: 'linen', pageSize: 2, cursor: null }).subscribe(value => result = value);
      http.expectOne(req => req.url === path).flush(JSON.stringify({
        ...page, pageSize: 2, items: productIds.map(id => ({ productId: id, name: 'Linen' })),
      }), { headers });
      expect(result).toEqual({ kind: 'error' });
    }
  });

  it('maps only correlated contract Problems and never returns raw diagnostics', () => {
    const problemHeaders = { ...headers, 'Content-Type': 'application/problem+json' };
    for (const [status, code, kind] of [[400, 'INVALID_SEARCH_REQUEST', 'invalid'],
      [409, 'SEARCH_RESTART_REQUIRED', 'restart'], [429, 'SEARCH_THROTTLED', 'throttled'],
      [500, 'SEARCH_ERROR', 'error'], [503, 'SEARCH_UNAVAILABLE', 'unavailable']] as const) {
      const body = { type: 'about:blank', title: 'synthetic diagnostic marker', status, code, correlationId: 'synthetic-id' };
      expect(request(JSON.stringify(body), status, problemHeaders)).toEqual({ kind });
      expect(request(JSON.stringify({ ...body, correlationId: 'another-id' }), status, problemHeaders))
        .toEqual({ kind: 'error' });
    }
  });

  it('withholds a success classification on transport failure without retrying', () => {
    let result: SearchObservation | undefined;
    client.search({ query: 'linen', pageSize: 1, cursor: null }).subscribe(value => result = value);
    http.expectOne(req => req.url === path).error(new ProgressEvent('error'));
    expect(result).toEqual({ kind: 'error' });
    http.expectNone(req => req.url === path);
  });
});


describe('ProductSearchClient Price HTTP Serialization', () => {
  let client: ProductSearchClient;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), ProductSearchClient] });
    client = TestBed.inject(ProductSearchClient);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const headers = { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'price-test-id' };
  const page = {
    items: [{ productId: 'Product_A', name: 'Test Product' }], pageSize: 20, nextCursor: null,
    source: 'PRODUCT', coverage: 'COMPLETE', currentness: 'REVALIDATED_FOR_RESPONSE',
  };

  // FE-V02-01: Minimum Price only serialization
  it('serializes minPrice only with currency=ZAR exactly once', () => {
    client.search({ minPrice: '25', pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('minPrice')).toBe('25');
    expect(req.request.params.get('maxPrice')).toBeNull();
    expect(req.request.params.get('currency')).toBe('ZAR');
    expect(req.request.params.getAll('currency')?.length).toBe(1);
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-02: Maximum Price only serialization
  it('serializes maxPrice only with currency=ZAR exactly once', () => {
    client.search({ maxPrice: '100', pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('maxPrice')).toBe('100');
    expect(req.request.params.get('minPrice')).toBeNull();
    expect(req.request.params.get('currency')).toBe('ZAR');
    expect(req.request.params.getAll('currency')?.length).toBe(1);
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-03: Both Price bounds serialization
  it('serializes both minPrice and maxPrice with currency=ZAR exactly once', () => {
    client.search({ minPrice: '25', maxPrice: '100', pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('minPrice')).toBe('25');
    expect(req.request.params.get('maxPrice')).toBe('100');
    expect(req.request.params.get('currency')).toBe('ZAR');
    expect(req.request.params.getAll('currency')?.length).toBe(1);
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-04: Zero price serialization
  it('serializes zero minPrice correctly', () => {
    client.search({ minPrice: '0', pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('minPrice')).toBe('0');
    expect(req.request.params.get('currency')).toBe('ZAR');
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-05: Equal bounds serialization
  it('serializes equal minPrice and maxPrice correctly', () => {
    client.search({ minPrice: '50', maxPrice: '50', pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('minPrice')).toBe('50');
    expect(req.request.params.get('maxPrice')).toBe('50');
    expect(req.request.params.get('currency')).toBe('ZAR');
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-06: Canonical equivalent decimals (component should canonicalize before sending)
  it('preserves exact decimal strings without floating-point conversion', () => {
    // Client receives already-canonical values from the component
    client.search({ minPrice: '25.1', maxPrice: '99.99', pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('minPrice')).toBe('25.1');
    expect(req.request.params.get('maxPrice')).toBe('99.99');
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-07: Maximum supported decimal precision (30 integral + 30 fractional)
  it('serializes maximum precision decimals without truncation', () => {
    const maxIntegral = '123456789012345678901234567890';
    const maxFractional = '0.123456789012345678901234567890';
    client.search({ minPrice: maxFractional, maxPrice: maxIntegral, pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('minPrice')).toBe(maxFractional);
    expect(req.request.params.get('maxPrice')).toBe(maxIntegral);
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-08: Combined Keyword, Size, Colour, Price and Sort
  it('serializes all criteria including price with correct parameter order', () => {
    client.search({
      query: 'linen', size: 'Apparel:M', colour: 'BLACK', sort: 'name-asc',
      minPrice: '50', maxPrice: '200', pageSize: 20, cursor: null,
    }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('q')).toBe('linen');
    expect(req.request.params.get('size')).toBe('Apparel:M');
    expect(req.request.params.get('colour')).toBe('BLACK');
    expect(req.request.params.get('sort')).toBe('name-asc');
    expect(req.request.params.get('minPrice')).toBe('50');
    expect(req.request.params.get('maxPrice')).toBe('200');
    expect(req.request.params.get('currency')).toBe('ZAR');
    expect(req.request.params.get('pageSize')).toBe('20');
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-09: Price-specific continuation
  it('serializes price bounds with continuation cursor', () => {
    const pageWithCursor = { ...page, nextCursor: 'price_cursor_v3' };
    client.search({ minPrice: '25', maxPrice: '100', pageSize: 20, cursor: 'price_cursor_v3' }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('minPrice')).toBe('25');
    expect(req.request.params.get('maxPrice')).toBe('100');
    expect(req.request.params.get('currency')).toBe('ZAR');
    expect(req.request.params.get('cursor')).toBe('price_cursor_v3');
    req.flush(JSON.stringify(pageWithCursor), { headers });
  });

  // FE-V02-10: No currency or Price parameters for Price-free Search
  it('omits currency and price parameters for price-free search', () => {
    client.search({ query: 'cotton', pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('q')).toBe('cotton');
    expect(req.request.params.get('minPrice')).toBeNull();
    expect(req.request.params.get('maxPrice')).toBeNull();
    expect(req.request.params.get('currency')).toBeNull();
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-11: Existing Price-free serialization compatibility
  it('maintains existing size-only serialization without price parameters', () => {
    client.search({ size: 'Apparel:M', pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('size')).toBe('Apparel:M');
    expect(req.request.params.get('minPrice')).toBeNull();
    expect(req.request.params.get('maxPrice')).toBeNull();
    expect(req.request.params.get('currency')).toBeNull();
    expect(req.request.params.get('pageSize')).toBe('20');
    req.flush(JSON.stringify(page), { headers });
  });

  // FE-V02-12: Colour-only search without price
  it('maintains existing colour-only serialization without price parameters', () => {
    client.search({ colour: 'BLACK', pageSize: 20, cursor: null }).subscribe();
    const req = http.expectOne(r => r.url === '/api/v1/search/products');
    expect(req.request.params.get('colour')).toBe('BLACK');
    expect(req.request.params.get('minPrice')).toBeNull();
    expect(req.request.params.get('maxPrice')).toBeNull();
    expect(req.request.params.get('currency')).toBeNull();
    req.flush(JSON.stringify(page), { headers });
  });
});

describe('Price Validation Utilities', () => {
  // Unit tests for exact decimal validation functions

  describe('validatePriceInput', () => {
    it('accepts empty string as absent bound', () => {
      expect(validatePriceInput('')).toBeTrue();
    });

    it('accepts zero', () => {
      expect(validatePriceInput('0')).toBeTrue();
    });

    it('accepts positive integers', () => {
      expect(validatePriceInput('1')).toBeTrue();
      expect(validatePriceInput('123')).toBeTrue();
      expect(validatePriceInput('999999')).toBeTrue();
    });

    it('accepts decimals with fractional parts', () => {
      expect(validatePriceInput('0.01')).toBeTrue();
      expect(validatePriceInput('25.99')).toBeTrue();
      expect(validatePriceInput('100.5')).toBeTrue();
    });

    it('accepts 30-digit integer envelope', () => {
      const thirtyDigits = '123456789012345678901234567890';
      expect(thirtyDigits.length).toBe(30);
      expect(validatePriceInput(thirtyDigits)).toBeTrue();
    });

    it('accepts 30-digit fractional envelope', () => {
      const thirtyFractional = '0.' + '1'.repeat(30);
      expect(validatePriceInput(thirtyFractional)).toBeTrue();
    });

    it('rejects negative values', () => {
      expect(validatePriceInput('-1')).toBeFalse();
      expect(validatePriceInput('-0.01')).toBeFalse();
    });

    it('rejects leading zeros on integers', () => {
      expect(validatePriceInput('01')).toBeFalse();
      expect(validatePriceInput('007')).toBeFalse();
      expect(validatePriceInput('00')).toBeFalse();
    });

    it('rejects scientific notation', () => {
      expect(validatePriceInput('1e5')).toBeFalse();
      expect(validatePriceInput('1E5')).toBeFalse();
      expect(validatePriceInput('1.5e2')).toBeFalse();
    });

    it('rejects currency symbols', () => {
      expect(validatePriceInput('R100')).toBeFalse();
      expect(validatePriceInput('$50')).toBeFalse();
      expect(validatePriceInput('€25')).toBeFalse();
    });

    it('rejects whitespace', () => {
      expect(validatePriceInput(' 100')).toBeFalse();
      expect(validatePriceInput('100 ')).toBeFalse();
      expect(validatePriceInput(' ')).toBeFalse();
    });

    it('rejects multiple decimal points', () => {
      expect(validatePriceInput('10.5.5')).toBeFalse();
      expect(validatePriceInput('1..5')).toBeFalse();
    });

    it('rejects non-numeric characters', () => {
      expect(validatePriceInput('10abc')).toBeFalse();
      expect(validatePriceInput('abc')).toBeFalse();
    });

    it('rejects explicit positive sign', () => {
      expect(validatePriceInput('+100')).toBeFalse();
    });

    it('rejects values exceeding 61 bytes', () => {
      const tooLong = '1'.repeat(62);
      expect(validatePriceInput(tooLong)).toBeFalse();
    });

    // FINAL-01: Terminal character rejection tests (strict end-of-input validation)
    it('rejects terminal LF (U+000A)', () => {
      expect(validatePriceInput('100\n')).toBeFalse();
      expect(validatePriceInput('25.99\n')).toBeFalse();
    });

    it('rejects terminal CR (U+000D)', () => {
      expect(validatePriceInput('100\r')).toBeFalse();
      expect(validatePriceInput('25.99\r')).toBeFalse();
    });

    it('rejects terminal CRLF', () => {
      expect(validatePriceInput('100\r\n')).toBeFalse();
      expect(validatePriceInput('25.99\r\n')).toBeFalse();
    });

    it('rejects terminal U+2028 (LINE SEPARATOR)', () => {
      expect(validatePriceInput('100\u2028')).toBeFalse();
      expect(validatePriceInput('25.99\u2028')).toBeFalse();
    });

    it('rejects terminal U+2029 (PARAGRAPH SEPARATOR)', () => {
      expect(validatePriceInput('100\u2029')).toBeFalse();
      expect(validatePriceInput('25.99\u2029')).toBeFalse();
    });

    it('accepts valid 30 integer digits after strict pattern fix', () => {
      const thirtyDigits = '123456789012345678901234567890';
      expect(thirtyDigits.length).toBe(30);
      expect(validatePriceInput(thirtyDigits)).toBeTrue();
    });

    it('accepts valid 30 fractional digits after strict pattern fix', () => {
      const thirtyFractional = '0.' + '9'.repeat(30);
      expect(thirtyFractional.length).toBe(32); // "0." + 30 digits
      expect(validatePriceInput(thirtyFractional)).toBeTrue();
    });
  });

  describe('canonicalizePriceInput', () => {
    it('returns null for empty string', () => {
      expect(canonicalizePriceInput('')).toBeNull();
    });

    it('returns null for invalid input', () => {
      expect(canonicalizePriceInput('-10')).toBeNull();
      expect(canonicalizePriceInput('abc')).toBeNull();
    });

    it('preserves integers unchanged', () => {
      expect(canonicalizePriceInput('0')).toBe('0');
      expect(canonicalizePriceInput('100')).toBe('100');
      expect(canonicalizePriceInput('999')).toBe('999');
    });

    it('removes trailing zeros from decimals', () => {
      expect(canonicalizePriceInput('25.00')).toBe('25');
      expect(canonicalizePriceInput('25.10')).toBe('25.1');
      expect(canonicalizePriceInput('25.100')).toBe('25.1');
    });

    it('preserves significant fractional digits', () => {
      expect(canonicalizePriceInput('25.01')).toBe('25.01');
      expect(canonicalizePriceInput('25.99')).toBe('25.99');
      expect(canonicalizePriceInput('0.001')).toBe('0.001');
    });

    it('handles decimal point with only zeros', () => {
      expect(canonicalizePriceInput('100.0')).toBe('100');
      expect(canonicalizePriceInput('100.000')).toBe('100');
    });
  });

  describe('compareDecimalStrings', () => {
    it('compares equal integers', () => {
      expect(compareDecimalStrings('100', '100')).toBe(0);
      expect(compareDecimalStrings('0', '0')).toBe(0);
    });

    it('compares different length integers', () => {
      expect(compareDecimalStrings('9', '10')).toBe(-1);
      expect(compareDecimalStrings('100', '99')).toBe(1);
    });

    it('compares same length integers lexicographically', () => {
      expect(compareDecimalStrings('50', '60')).toBe(-1);
      expect(compareDecimalStrings('60', '50')).toBe(1);
    });

    it('compares decimals correctly', () => {
      expect(compareDecimalStrings('10.5', '10.25')).toBe(1);
      expect(compareDecimalStrings('10.25', '10.5')).toBe(-1);
      expect(compareDecimalStrings('10.5', '10.5')).toBe(0);
    });

    it('compares decimal vs integer', () => {
      expect(compareDecimalStrings('10', '10.1')).toBe(-1);
      expect(compareDecimalStrings('10.1', '10')).toBe(1);
    });

    it('handles high precision comparison', () => {
      expect(compareDecimalStrings('0.000000000000000001', '0.000000000000000002')).toBe(-1);
      expect(compareDecimalStrings('0.1', '0.09999999999999999999')).toBe(1);
    });
  });

  describe('validatePriceBounds', () => {
    it('accepts both undefined', () => {
      expect(validatePriceBounds(undefined, undefined)).toBeTrue();
    });

    it('accepts min undefined', () => {
      expect(validatePriceBounds(undefined, '100')).toBeTrue();
    });

    it('accepts max undefined', () => {
      expect(validatePriceBounds('50', undefined)).toBeTrue();
    });

    it('accepts empty strings', () => {
      expect(validatePriceBounds('', '')).toBeTrue();
      expect(validatePriceBounds('50', '')).toBeTrue();
      expect(validatePriceBounds('', '100')).toBeTrue();
    });

    it('accepts min <= max', () => {
      expect(validatePriceBounds('50', '100')).toBeTrue();
      expect(validatePriceBounds('10', '10')).toBeTrue();
      expect(validatePriceBounds('0', '100')).toBeTrue();
    });

    it('rejects min > max', () => {
      expect(validatePriceBounds('100', '50')).toBeFalse();
      expect(validatePriceBounds('10.1', '10')).toBeFalse();
    });

    it('handles decimal comparison correctly', () => {
      expect(validatePriceBounds('10.25', '10.5')).toBeTrue();
      expect(validatePriceBounds('10.5', '10.25')).toBeFalse();
    });

    it('rejects invalid inputs', () => {
      expect(validatePriceBounds('-10', '100')).toBeFalse();
      expect(validatePriceBounds('50', 'abc')).toBeFalse();
    });
  });
});
