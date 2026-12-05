import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ProductSearchClient, SearchObservation, productSearchSizes } from './product-search-client';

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
