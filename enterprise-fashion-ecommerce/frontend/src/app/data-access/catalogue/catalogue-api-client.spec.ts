import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { CatalogueApiClient } from './catalogue-api-client';

describe('Catalogue API client', () => {
  const page = { items: [], pageSize: 20, nextCursor: null };
  let client: CatalogueApiClient;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    client = TestBed.inject(CatalogueApiClient);
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => http.verify());

  it('loads only the requested product and preserves product and variant media associations', () => {
    const media = { mediaId: 'front', url: 'https://example.invalid/front', alternativeText: 'Front' };
    const product = {
      productId: 'shirt', name: 'Shirt', description: 'Description', family: 'Apparel',
      attributeStandardVersion: '1.0.0', variantDefiningAttributes: [],
      variants: [{ variantId: 'variant', attributes: {} }],
      media: [media, { ...media, mediaId: 'back', variantId: 'variant' }],
    };
    for (const [body, kind] of [[product, 'product'], [{ ...product, productId: 'other' }, 'error'],
      [{ ...product, media: [{ ...media, variantId: null }] }, 'error']] as const) {
      let found: unknown;
      client.loadProduct('shirt').subscribe(value => found = value);
      http.expectOne('/api/v1/products/shirt').flush(body, { headers: {
        'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'test',
      } });
      expect(found).toEqual(jasmine.objectContaining({ kind }));
    }
  });

  it('distinguishes detail problem responses and transport failures', () => {
    for (const [status, title, kind] of [[404, 'Not Found', 'not-found'],
      [503, 'Service Unavailable', 'unavailable'], [503, 'Wrong title', 'error']] as const) {
      let found: unknown;
      client.loadProduct('shirt').subscribe(value => found = value);
      http.expectOne('/api/v1/products/shirt').flush({ type: 'about:blank', title, status, correlationId: 'test' },
        { status, statusText: title, headers: {
          'Content-Type': 'application/problem+json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'test',
        } });
      expect(found).toEqual(jasmine.objectContaining({ kind }));
    }
    let found: unknown;
    client.loadProduct('shirt').subscribe(value => found = value);
    http.expectOne('/api/v1/products/shirt').error(new ProgressEvent('error'));
    expect(found).toEqual({ kind: 'error', failure: 'network' });
  });

  it('requests an exact commercial subject and preserves decimal tokens beyond Number precision', () => {
    let found: unknown;
    client.loadCommercial('shirt', 'large').subscribe(value => found = value);
    const request = http.expectOne('/api/v1/products/shirt/variants/large/commercial-detail');
    expect(request.request.method).toBe('GET');
    expect(request.request.responseType).toBe('text');
    expect(request.request.params.keys()).toEqual([]);
    request.flush('{"productId":"shirt","variantId":"large","basePrice":{"status":"CURRENT","amount":9007199254740993.123456789,"currency":"ZAR"},"availability":"ZERO"}',
      { headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'test' } });
    expect(found).toEqual({ kind: 'commercial', detail: { productId: 'shirt', variantId: 'large',
      basePrice: { status: 'CURRENT', amount: '9007199254740993.123456789', currency: 'ZAR' }, availability: 'ZERO' } });
  });

  it('distinguishes a governed concealment from malformed problems and transport failures', () => {
    let found: unknown;
    const url = '/api/v1/products/shirt/variants/large/commercial-detail';
    const headers = {'Content-Type': 'application/problem+json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'test'};
    client.loadCommercial('shirt', 'large').subscribe(value => found = value);
    http.expectOne(url).flush('{"type":"about:blank","title":"Not Found","status":404,"correlationId":"test"}',
      { status: 404, statusText: 'Not Found', headers });
    expect(found).toEqual({kind: 'concealed'});
    client.loadCommercial('shirt', 'large').subscribe(value => found = value);
    http.expectOne(url).flush('{}', { status: 404, statusText: 'Not Found', headers });
    expect(found).toEqual({kind: 'error', failure: 'invalid-response'});
    client.loadCommercial('shirt', 'large').subscribe(value => found = value);
    http.expectOne(url).error(new ProgressEvent('error'));
    expect(found).toEqual({kind: 'error', failure: 'network'});
    client.loadCommercial('shirt/other', 'large').subscribe(value => found = value);
    expect(found).toEqual({kind: 'error', failure: 'invalid-response'});
  });

  function flush(body: unknown, status = 200, headers: Record<string, string> = {
    'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'test',
  }): void {
    http.expectOne(request => request.url === '/api/v1/products' && request.params.get('limit') === '20')
      .flush(body as never, { status, statusText: status === 200 ? 'OK' : 'Failure', headers });
  }

  it('requests and accepts a strictly validated empty page', () => {
    let result: unknown;
    client.loadPage().subscribe(value => result = value);
    const request = http.expectOne('/api/v1/products?limit=20');
    expect(request.request.method).toBe('GET');
    expect(request.request.withCredentials).toBeFalse();
    expect(request.request.headers.get('Accept')).toBe('application/json');
    request.flush(page, { headers: {
      'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'test',
    } });
    expect(result).toEqual(jasmine.objectContaining({ kind: 'page' }));
  });

  it('binds continuation requests to the original page size', () => {
    client.loadPage(20, 'Opaque_next').subscribe();
    const request = http.expectOne('/api/v1/products?limit=20&cursor=Opaque_next');
    expect(request.request.method).toBe('GET');
    request.flush(page, { headers: {
      'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'test',
    } });
  });

  it('maps 503 to unavailable without treating it as empty', () => {
    let result: unknown;
    client.loadPage().subscribe(value => result = value);
    flush({ type: 'about:blank', title: 'Service Unavailable', status: 503, correlationId: 'test' }, 503, {
      'Content-Type': 'application/problem+json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'test',
    });
    expect(result).toEqual({ kind: 'unavailable' });
  });

  it('rejects malformed 503 responses instead of claiming evidence unavailability', () => {
    for (const body of [null, {}, { type: 'about:blank', title: 'Service Unavailable', status: 503, correlationId: 'wrong' }]) {
      let result: unknown;
      client.loadPage().subscribe(value => result = value);
      flush(body, 503, {
        'Content-Type': 'application/problem+json', 'Cache-Control': 'no-store', 'X-Correlation-ID': 'test',
      });
      expect(result).toEqual({ kind: 'error', failure: 'invalid-response' });
    }
  });

  it('requires the exact no-store response directive', () => {
    for (const cacheControl of ['no-cache, no-store', 'no-store, private', 'max-age=0']) {
      let result: unknown;
      client.loadPage().subscribe(value => result = value);
      flush(page, 200, {
        'Content-Type': 'application/json', 'Cache-Control': cacheControl, 'X-Correlation-ID': 'test',
      });
      expect(result).toEqual({ kind: 'error', failure: 'invalid-response' });
    }
  });

  it('cancels the underlying HTTP request when its subscriber leaves', () => {
    const subscription = client.loadPage().subscribe();
    const request = http.expectOne('/api/v1/products?limit=20');
    expect(request.cancelled).toBeFalse();
    subscription.unsubscribe();
    expect(request.cancelled).toBeTrue();
  });

  for (const status of [400, 404, 500]) {
    it(`maps HTTP ${status} to an error`, () => {
      let result: unknown;
      client.loadPage().subscribe(value => result = value);
      flush(null, status);
      expect(result).toEqual({ kind: 'error', failure: 'server' });
    });
  }

  it('distinguishes network failure', () => {
    let result: unknown;
    client.loadPage().subscribe(value => result = value);
    http.expectOne('/api/v1/products?limit=20').error(new ProgressEvent('network'));
    expect(result).toEqual({ kind: 'error', failure: 'network' });
  });

  it('rejects malformed and unsupported response bodies', () => {
    let malformed: unknown;
    client.loadPage().subscribe(value => malformed = value);
    flush('not-json');
    expect(malformed).toEqual({ kind: 'error', failure: 'invalid-response' });

    let unsupported: unknown;
    client.loadPage().subscribe(value => unsupported = value);
    flush({ ...page, extra: true });
    expect(unsupported).toEqual({ kind: 'error', failure: 'invalid-response' });
  });

  it('requires contract response headers and the requested page size', () => {
    let missingHeaders: unknown;
    client.loadPage().subscribe(value => missingHeaders = value);
    flush(page, 200, {});
    expect(missingHeaders).toEqual({ kind: 'error', failure: 'invalid-response' });

    let wrongSize: unknown;
    client.loadPage().subscribe(value => wrongSize = value);
    flush({ ...page, pageSize: 10 });
    expect(wrongSize).toEqual({ kind: 'error', failure: 'invalid-response' });
  });

  it('rejects invalid local pagination without making a request', async () => {
    expect(await client.loadPage(0).toPromise()).toEqual({ kind: 'error', failure: 'invalid-response' });
    expect(await client.loadPage(20, 'bad cursor').toPromise()).toEqual({ kind: 'error', failure: 'invalid-response' });
  });
});
