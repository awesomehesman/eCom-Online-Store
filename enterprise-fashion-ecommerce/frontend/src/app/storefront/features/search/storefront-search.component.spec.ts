import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Subject } from 'rxjs';

import { routes } from '../../../app.routes';
import {
  ProductSearchClient, ProductSearchRequest, SearchObservation,
} from '../../../data-access/search/product-search-client';
import { StorefrontSearchComponent } from './storefront-search.component';

describe('Storefront keyword Search', () => {
  let fixture: ComponentFixture<StorefrontSearchComponent>;
  let host: HTMLElement;
  let requests: { request: ProductSearchRequest; response: Subject<SearchObservation> }[];

  beforeEach(() => {
    requests = [];
    TestBed.configureTestingModule({
      imports: [StorefrontSearchComponent],
      providers: [provideRouter([]), { provide: ProductSearchClient, useValue: {
        search: (request: ProductSearchRequest) => {
          const response = new Subject<SearchObservation>();
          requests.push({ request, response });
          return response;
        },
      } }],
    });
    fixture = TestBed.createComponent(StorefrontSearchComponent);
    fixture.detectChanges();
    host = fixture.nativeElement;
  });

  function enter(value: string): void {
    const input = host.querySelector('input')!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function submit(): void {
    host.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
    fixture.detectChanges();
  }

  function reply(index: number, result: SearchObservation): void {
    requests[index].response.next(result);
    requests[index].response.complete();
    fixture.detectChanges();
  }

  function click(label: string): void {
    Array.from(host.querySelectorAll('button')).find(button => button.textContent === label)!.click();
    fixture.detectChanges();
  }

  function page(id: string, cursor: string | null = null, name = 'Linen'): SearchObservation {
    return { kind: 'page', page: { items: [{ productId: id, name }], nextCursor: cursor } };
  }

  function select(field: string, value: string): void {
    const control = host.querySelector<HTMLSelectElement>('#product-search-' + field)!;
    control.value = value;
    control.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  function values(field: string): string[] {
    return Array.from(host.querySelectorAll<HTMLOptionElement>('#product-search-' + field + ' option'),
      option => option.value);
  }

  function remove(label: string): void {
    const button = Array.from(host.querySelectorAll('button'))
      .find(candidate => candidate.textContent?.trim() === label)!;
    button.click();
    fixture.detectChanges();
  }

  it('offers the complete family-scoped Size vocabulary without sending draft changes', () => {
    const size = host.querySelector<HTMLSelectElement>('#product-search-size')!;
    expect(size.disabled).toBeTrue();
    for (const field of ['family', 'size', 'colour', 'sort']) {
      expect(host.querySelector('label[for="product-search-' + field + '"]')).not.toBeNull();
    }
    select('family', 'Apparel');
    expect(values('size')).toEqual(['', ...['XS', 'S', 'M', 'L', 'XL', 'XXL', 'XXXL'].map(code => 'Apparel:' + code)]);
    select('size', 'Apparel:M');
    select('family', 'Footwear');
    expect(size.value).toBe('');
    expect(values('size')).toEqual(['', ...Array.from({ length: 21 }, (_, i) => 'Footwear:UK:' + (3 + i / 2))]);
    select('family', 'Accessories');
    expect(values('size')).toEqual(['', 'Accessories:ONE_SIZE']);
    select('size', 'Accessories:ONE_SIZE');
    expect(requests).toEqual([]);
    click('Apply Filters');
    expect(requests[0].request).toEqual({ size: 'Accessories:ONE_SIZE', pageSize: 20, cursor: null });
    expect(document.activeElement?.id).toBe('search-results-heading');
    reply(0, { kind: 'page', page: { items: [], nextCursor: null } });
    expect(host.querySelector('[role=status]')!.textContent).toContain('No products match the applied filters');
    remove('Remove size: Accessories One size');
    expect(requests.length).toBe(1);
    expect(host.querySelector('[role=status]')!.textContent?.trim()).toBe('');
    expect(document.activeElement?.id).toBe('product-search-query');
    select('colour', 'BLACK');
    click('Apply Filters');
    expect(requests[1].request).toEqual({ colour: 'BLACK', pageSize: 20, cursor: null });
    remove('Remove colour: Black');
    expect(requests.length).toBe(2);
    expect(requests[1].response.observed).toBeFalse();
    expect(host.querySelector('.applied-criteria')).toBeNull();
  });

  it('uses applied criteria for next, retry, restart and removal despite unrelated draft edits', () => {
    enter('linen');
    select('family', 'Apparel');
    select('size', 'Apparel:M');
    select('colour', 'BLACK');
    select('sort', 'name-asc');
    click('Apply Filters');
    const applied = { query: 'linen', size: 'Apparel:M', colour: 'BLACK', sort: 'name-asc', pageSize: 20 } as const;
    expect(requests[0].request).toEqual({ ...applied, cursor: null });
    reply(0, page('Z', 'page_two'));
    enter('unapplied');
    select('family', 'Footwear');
    select('size', 'Footwear:UK:7.5');
    select('sort', 'product-id-asc');
    expect(host.textContent).toContain('Sorted by Name A–Z');
    expect(requests.length).toBe(1);
    click('Show next products');
    expect(requests[1].request).toEqual({ ...applied, cursor: 'page_two' });
    expect(host.querySelector('[role=status]')!.textContent).toContain('Loading next products');
    reply(1, { kind: 'unavailable' });
    click('Try Search again');
    expect(requests[2].request).toEqual({ ...applied, cursor: 'page_two' });
    reply(2, page('A', 'page_three'));
    expect(host.querySelector('ul a')?.getAttribute('href')).toBe('/products/A');
    click('Show next products');
    reply(3, { kind: 'restart' });
    click('Restart Search');
    expect(requests[4].request).toEqual({ ...applied, cursor: null });
    remove('Remove size: Apparel M');
    expect(requests[4].response.observed).toBeFalse();
    expect(requests[5].request).toEqual({ query: 'linen', colour: 'BLACK', sort: 'name-asc', pageSize: 20, cursor: null });
    expect(host.querySelector<HTMLSelectElement>('#product-search-size')!.value).toBe('Footwear:UK:7.5');
    reply(4, page('obsolete'));
    expect(host.querySelector('ul')).toBeNull();
    expect(document.activeElement?.id).toBe('search-results-heading');
    click('Reset All');
    expect(requests[5].response.observed).toBeFalse();
    expect(host.querySelector('input')!.value).toBe('');
    for (const key of ['family', 'size', 'colour', 'sort']) {
      expect(host.querySelector<HTMLSelectElement>('#product-search-' + key)!.value)
        .toBe(key === 'sort' ? 'product-id-asc' : '');
    }
    expect(host.querySelector('.applied-criteria')).toBeNull();
    expect(document.activeElement?.id).toBe('product-search-query');
  });

  it('rejects a non-adjacent replay across Name A–Z pages and duplicate IDs within a page', () => {
    select('colour', 'BLACK');
    select('sort', 'name-asc');
    submit();
    reply(0, page('Z', 'two'));
    click('Show next products');
    reply(1, page('A', 'three'));
    click('Show next products');
    reply(2, page('Z'));
    expect(host.querySelector('#search-feedback')!.textContent).toContain('could not be completed');
    expect(host.querySelector('ul')).toBeNull();
    submit();
    reply(3, { kind: 'page', page: {
      items: [{ productId: 'A', name: 'Alpha' }, { productId: 'A', name: 'Zulu' }], nextCursor: null,
    } });
    expect(host.querySelector('#search-feedback')!.textContent).toContain('could not be completed');
  });

  it('submits explicitly and rejects blank, oversized or excessive terms locally', () => {
    expect(host.querySelector('label')!.htmlFor).toBe(host.querySelector('input')!.id);
    for (const invalid of [' \u0085 ', '界'.repeat(107), 'a b c d e f g h i', 'ab\u200b']) {
      enter(invalid);
      submit();
      expect(host.querySelector('#search-feedback')!.textContent).toContain('Enter a search term');
      expect(host.querySelector('input')!.getAttribute('aria-invalid')).toBe('true');
    }
    enter('linen');
    expect(requests.length).toBe(0);
    submit();
    expect(requests[0].request).toEqual({ query: 'linen', pageSize: 20, cursor: null });
    expect(host.querySelector('[role=status]')!.textContent).toContain('Loading');
  });

  it('suppresses obsolete responses on replacement, clear, and destruction', () => {
    enter('old term');
    submit();
    enter('new term');
    submit();
    expect(requests[0].response.observed).toBeFalse();
    reply(0, page('old'));
    expect(host.querySelector('[role=status]')!.textContent).toContain('Loading');
    reply(1, page('new'));
    expect(host.querySelector('ul a')!.getAttribute('href')).toBe('/products/new');
    enter('another term');
    submit();
    click('Reset All');
    expect(requests[2].response.observed).toBeFalse();
    expect(host.querySelector('input')!.value).toBe('');
    expect(host.querySelector('ul')).toBeNull();
    enter('finish');
    submit();
    fixture.destroy();
    expect(requests[3].response.observed).toBeFalse();
  });

  it('pages exactly once, rejects replayed Products, and restarts without the obsolete cursor', () => {
    enter('synthetic-query');
    submit();
    reply(0, page('A', 'synthetic_cursor'));
    const next = Array.from(host.querySelectorAll('button')).find(button => button.textContent === 'Show next products')!;
    next.click();
    next.click();
    fixture.detectChanges();
    expect(requests.length).toBe(2);
    expect(requests[1].request).toEqual({ query: 'synthetic-query', pageSize: 20, cursor: 'synthetic_cursor' });
    expect(document.activeElement?.id).toBe('search-results-heading');
    reply(1, { kind: 'restart' });
    expect(host.textContent).toContain('Search results have changed');
    click('Restart Search');
    expect(requests[2].request).toEqual({ query: 'synthetic-query', pageSize: 20, cursor: null });
    reply(2, page('A', 'new_cursor'));
    click('Show next products');
    reply(3, page('A', 'other_cursor'));
    expect(host.textContent).toContain('Search could not be completed');
    expect(host.querySelector('ul')).toBeNull();
    expect(TestBed.inject(Router).url).not.toContain('synthetic');
    expect(localStorage.getItem('synthetic-query')).toBeNull();
    expect(sessionStorage.getItem('synthetic_cursor')).toBeNull();
  });

  it('renders safe Product detail links and distinguishes empty and unavailable from failure', () => {
    enter('linen');
    submit();
    reply(0, page('linen', null, '<img src=x onerror=bad()>'));
    expect(host.querySelector('ul a')!.textContent).toBe('<img src=x onerror=bad()>');
    expect(host.querySelector('ul img')).toBeNull();
    expect(host.querySelector('ul a')!.getAttribute('href')).toBe('/products/linen');
    submit();
    reply(1, { kind: 'page', page: { items: [], nextCursor: null } });
    expect(host.querySelector('[role=status]')!.textContent).toContain('No products match');
    for (const [kind, message] of [
      ['invalid', '80 characters'], ['throttled', 'Search is busy'],
      ['unavailable', 'temporarily unavailable'], ['error', 'could not be completed'],
    ] as const) {
      submit();
      reply(requests.length - 1, { kind });
      expect(host.querySelector('[role=status]')!.textContent).toBe('');
      expect(host.querySelector('#search-feedback')!.textContent).toContain(message);
    }
  });

  it('omits Search from the default route registry', () => {
    expect(routes.some(route => route.path === 'search')).toBeFalse();
  });
});


describe('Storefront Price Filtering', () => {
  let fixture: ComponentFixture<StorefrontSearchComponent>;
  let host: HTMLElement;
  let requests: { request: ProductSearchRequest; response: Subject<SearchObservation> }[];

  beforeEach(() => {
    requests = [];
    TestBed.configureTestingModule({
      imports: [StorefrontSearchComponent],
      providers: [provideRouter([]), { provide: ProductSearchClient, useValue: {
        search: (request: ProductSearchRequest) => {
          const response = new Subject<SearchObservation>();
          requests.push({ request, response });
          return response;
        },
      } }],
    });
    fixture = TestBed.createComponent(StorefrontSearchComponent);
    fixture.detectChanges();
    host = fixture.nativeElement;
  });

  function enterPrice(field: 'min-price' | 'max-price', value: string): void {
    const input = host.querySelector<HTMLInputElement>('#product-search-' + field)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function submit(): void {
    host.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
    fixture.detectChanges();
  }

  function reply(index: number, result: SearchObservation): void {
    requests[index].response.next(result);
    requests[index].response.complete();
    fixture.detectChanges();
  }

  function page(id: string, cursor: string | null = null): SearchObservation {
    return { kind: 'page', page: { items: [{ productId: id, name: 'Product ' + id }], nextCursor: cursor } };
  }

  function click(label: string): void {
    Array.from(host.querySelectorAll('button')).find(button => button.textContent === label)!.click();
    fixture.detectChanges();
  }

  function remove(label: string): void {
    const button = Array.from(host.querySelectorAll('button'))
      .find(candidate => candidate.textContent?.trim() === label)!;
    button.click();
    fixture.detectChanges();
  }

  // F01: Price input fields exist with correct labels
  it('F01: displays price input fields with accessible labels', () => {
    const minPriceLabel = host.querySelector('label[for="product-search-min-price"]')!;
    const maxPriceLabel = host.querySelector('label[for="product-search-max-price"]')!;
    expect(minPriceLabel.textContent).toContain('Minimum price');
    expect(maxPriceLabel.textContent).toContain('Maximum price');
    expect(host.querySelector('#product-search-min-price')).not.toBeNull();
    expect(host.querySelector('#product-search-max-price')).not.toBeNull();
  });

  // F02: Price inputs use type="text" with inputmode="decimal"
  it('F02: uses text inputs with decimal inputmode to avoid floating-point normalization', () => {
    const minInput = host.querySelector<HTMLInputElement>('#product-search-min-price')!;
    const maxInput = host.querySelector<HTMLInputElement>('#product-search-max-price')!;
    expect(minInput.type).toBe('text');
    expect(maxInput.type).toBe('text');
    expect(minInput.inputMode).toBe('decimal');
    expect(maxInput.inputMode).toBe('decimal');
  });

  // F03–F05: Valid integer prices (currency added by ProductSearchClient, not tested here)
  it('F03: accepts valid integer minPrice and sends canonical form', () => {
    enterPrice('min-price', '100');
    submit();
    expect(requests[0].request).toEqual({ minPrice: '100', pageSize: 20, cursor: null });
  });

  it('F04: accepts valid integer maxPrice and sends canonical form', () => {
    enterPrice('max-price', '500');
    submit();
    expect(requests[0].request).toEqual({ maxPrice: '500', pageSize: 20, cursor: null });
  });

  it('F05: accepts both min and max price bounds', () => {
    enterPrice('min-price', '25');
    enterPrice('max-price', '100');
    submit();
    expect(requests[0].request).toEqual({ minPrice: '25', maxPrice: '100', pageSize: 20, cursor: null });
  });

  // F06–F08: Valid decimal prices
  it('F06: accepts decimal minPrice and canonicalizes trailing zeros', () => {
    enterPrice('min-price', '25.00');
    submit();
    expect(requests[0].request).toEqual({ minPrice: '25', pageSize: 20, cursor: null });
  });

  it('F07: accepts decimal maxPrice preserving significant decimals', () => {
    enterPrice('max-price', '99.99');
    submit();
    expect(requests[0].request).toEqual({ maxPrice: '99.99', pageSize: 20, cursor: null });
  });

  it('F08: canonicalizes both price bounds with decimal handling', () => {
    enterPrice('min-price', '10.50');
    enterPrice('max-price', '50.00');
    submit();
    expect(requests[0].request).toEqual({ minPrice: '10.5', maxPrice: '50', pageSize: 20, cursor: null });
  });

  // F09–F11: Edge cases for valid prices
  it('F09: accepts zero as a valid minPrice', () => {
    enterPrice('min-price', '0');
    submit();
    expect(requests[0].request).toEqual({ minPrice: '0', pageSize: 20, cursor: null });
  });

  it('F10: accepts 0.01 as minimum non-zero decimal', () => {
    enterPrice('min-price', '0.01');
    submit();
    expect(requests[0].request).toEqual({ minPrice: '0.01', pageSize: 20, cursor: null });
  });

  it('F11: accepts large integer within 30-digit envelope', () => {
    const large = '123456789012345678901234567890';
    enterPrice('max-price', large);
    submit();
    expect(requests[0].request.maxPrice).toBe(large);
  });

  // F12–F17: Invalid price formats
  it('F12: rejects negative price values', () => {
    enterPrice('min-price', '-10');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
    expect(host.querySelector('#product-search-min-price')!.getAttribute('aria-invalid')).toBe('true');
  });

  it('F13: rejects non-numeric characters', () => {
    enterPrice('min-price', '10abc');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });

  it('F14: rejects multiple decimal points', () => {
    enterPrice('max-price', '10.50.25');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
    expect(host.querySelector('#product-search-max-price')!.getAttribute('aria-invalid')).toBe('true');
  });

  it('F15: rejects leading zeros on integer part', () => {
    enterPrice('min-price', '0100');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });

  it('F16: rejects scientific notation', () => {
    enterPrice('max-price', '1e5');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });

  it('F17: rejects currency symbols', () => {
    enterPrice('min-price', 'R100');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });

  // F18–F20: Bounds validation
  it('F18: rejects when minPrice exceeds maxPrice', () => {
    enterPrice('min-price', '100');
    enterPrice('max-price', '50');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('greater than or equal');
    expect(host.querySelector('#product-search-min-price')!.getAttribute('aria-invalid')).toBe('true');
    expect(host.querySelector('#product-search-max-price')!.getAttribute('aria-invalid')).toBe('true');
  });

  it('F19: accepts equal min and max prices', () => {
    enterPrice('min-price', '50');
    enterPrice('max-price', '50');
    submit();
    expect(requests[0].request).toEqual({ minPrice: '50', maxPrice: '50', pageSize: 20, cursor: null });
  });

  it('F20: validates bounds with decimal comparison (10.5 > 10.25)', () => {
    enterPrice('min-price', '10.25');
    enterPrice('max-price', '10.5');
    submit();
    expect(requests[0].request).toEqual({ minPrice: '10.25', maxPrice: '10.5', pageSize: 20, cursor: null });
  });

  // F21–F23: Price bounds presence (currency=ZAR is added by ProductSearchClient internally)
  it('F21: sends minPrice when present', () => {
    enterPrice('min-price', '25');
    submit();
    expect(requests[0].request.minPrice).toBe('25');
    expect(requests[0].request.maxPrice).toBeUndefined();
  });

  it('F22: sends maxPrice when present', () => {
    enterPrice('max-price', '100');
    submit();
    expect(requests[0].request.maxPrice).toBe('100');
    expect(requests[0].request.minPrice).toBeUndefined();
  });

  it('F23: omits price fields when no price bounds', () => {
    const colourSelect = host.querySelector<HTMLSelectElement>('#product-search-colour')!;
    colourSelect.value = 'BLACK';
    colourSelect.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    submit();
    expect(requests[0].request.minPrice).toBeUndefined();
    expect(requests[0].request.maxPrice).toBeUndefined();
  });

  // F24–F26: Filter removal
  it('F24: removes minPrice filter via button and re-searches', () => {
    enterPrice('min-price', '25');
    enterPrice('max-price', '100');
    submit();
    reply(0, page('A'));
    remove('Remove min price: R25');
    expect(requests[1].request).toEqual({ maxPrice: '100', pageSize: 20, cursor: null });
  });

  it('F25: removes maxPrice filter via button and re-searches', () => {
    enterPrice('min-price', '25');
    enterPrice('max-price', '100');
    submit();
    reply(0, page('A'));
    remove('Remove max price: R100');
    expect(requests[1].request).toEqual({ minPrice: '25', pageSize: 20, cursor: null });
  });

  it('F26: abandons search when removing last filter', () => {
    enterPrice('min-price', '25');
    submit();
    reply(0, page('A'));
    remove('Remove min price: R25');
    expect(requests.length).toBe(1);
    expect(host.querySelector('.applied-criteria')).toBeNull();
    expect(document.activeElement?.id).toBe('product-search-query');
  });

  // F27–F29: Combination with other filters
  it('F27: combines price with keyword search', () => {
    const keywordInput = host.querySelector<HTMLInputElement>('input[type="search"]')!;
    keywordInput.value = 'linen';
    keywordInput.dispatchEvent(new Event('input'));
    enterPrice('min-price', '50');
    submit();
    expect(requests[0].request).toEqual({ query: 'linen', minPrice: '50', pageSize: 20, cursor: null });
  });

  it('F28: combines price with size filter', () => {
    const familySelect = host.querySelector<HTMLSelectElement>('#product-search-family')!;
    familySelect.value = 'Apparel';
    familySelect.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    const sizeSelect = host.querySelector<HTMLSelectElement>('#product-search-size')!;
    sizeSelect.value = 'Apparel:M';
    sizeSelect.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    enterPrice('max-price', '200');
    submit();
    expect(requests[0].request).toEqual({ size: 'Apparel:M', maxPrice: '200', pageSize: 20, cursor: null });
  });

  it('F29: combines price with colour filter', () => {
    const colourSelect = host.querySelector<HTMLSelectElement>('#product-search-colour')!;
    colourSelect.value = 'BLACK';
    colourSelect.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    enterPrice('min-price', '100');
    enterPrice('max-price', '300');
    submit();
    expect(requests[0].request).toEqual({ colour: 'BLACK', minPrice: '100', maxPrice: '300', pageSize: 20, cursor: null });
  });

  // F30: Price-only search is valid
  it('F30: allows price-only search without keyword or other filters', () => {
    enterPrice('min-price', '10');
    enterPrice('max-price', '50');
    submit();
    expect(requests[0].request).toEqual({ minPrice: '10', maxPrice: '50', pageSize: 20, cursor: null });
    reply(0, page('P1'));
    expect(host.querySelector('[role=status]')!.textContent).toContain('1 product');
  });

  // F31: Clear resets price fields
  it('F31: Reset All clears price inputs', () => {
    enterPrice('min-price', '25');
    enterPrice('max-price', '100');
    submit();
    reply(0, page('A'));
    click('Reset All');
    expect(host.querySelector<HTMLInputElement>('#product-search-min-price')!.value).toBe('');
    expect(host.querySelector<HTMLInputElement>('#product-search-max-price')!.value).toBe('');
    expect(host.querySelector('.applied-criteria')).toBeNull();
  });

  // F32: Draft price changes don't affect applied criteria
  it('F32: draft price edits do not affect applied criteria on next page', () => {
    enterPrice('min-price', '10');
    enterPrice('max-price', '100');
    submit();
    const applied = { minPrice: '10', maxPrice: '100', pageSize: 20 };
    expect(requests[0].request).toEqual({ ...applied, cursor: null });
    reply(0, page('A', 'next_cursor'));
    // Edit draft without submitting
    enterPrice('min-price', '999');
    enterPrice('max-price', '9999');
    // Click next page — should use original applied criteria
    click('Show next products');
    expect(requests[1].request).toEqual({ ...applied, cursor: 'next_cursor' });
  });
});


describe('FE-V04: Applied filter removal with canonical comparison', () => {
  let fixture: ComponentFixture<StorefrontSearchComponent>;
  let host: HTMLElement;
  let requests: { request: ProductSearchRequest; response: Subject<SearchObservation> }[];

  beforeEach(() => {
    requests = [];
    TestBed.configureTestingModule({
      imports: [StorefrontSearchComponent],
      providers: [provideRouter([]), { provide: ProductSearchClient, useValue: {
        search: (request: ProductSearchRequest) => {
          const response = new Subject<SearchObservation>();
          requests.push({ request, response });
          return response;
        },
      } }],
    });
    fixture = TestBed.createComponent(StorefrontSearchComponent);
    fixture.detectChanges();
    host = fixture.nativeElement;
  });

  function enterPrice(field: 'min-price' | 'max-price', value: string): void {
    const input = host.querySelector<HTMLInputElement>('#product-search-' + field)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function submit(): void {
    host.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
    fixture.detectChanges();
  }

  function reply(index: number): void {
    requests[index].response.next({ kind: 'page', page: { items: [{ productId: 'A', name: 'Product' }], nextCursor: null } });
    requests[index].response.complete();
    fixture.detectChanges();
  }

  function remove(label: string): void {
    const button = Array.from(host.querySelectorAll('button'))
      .find(candidate => candidate.textContent?.trim() === label)!;
    button.click();
    fixture.detectChanges();
  }

  // FE-V04-01: Removing applied price 25 clears equivalent draft 25.00
  it('clears draft 25.00 when removing applied minPrice 25', () => {
    enterPrice('min-price', '25.00');
    submit();
    // Applied value will be canonical: 25
    expect(requests[0].request.minPrice).toBe('25');
    reply(0);
    // Draft is still 25.00 in the input
    expect(host.querySelector<HTMLInputElement>('#product-search-min-price')!.value).toBe('25.00');
    remove('Remove min price: R25');
    // After removal, draft should be cleared (canonical match)
    expect(host.querySelector<HTMLInputElement>('#product-search-min-price')!.value).toBe('');
  });

  // FE-V04-02: Removing applied maxPrice clears equivalent canonical draft
  it('clears draft 100.0 when removing applied maxPrice 100', () => {
    enterPrice('max-price', '100.0');
    submit();
    expect(requests[0].request.maxPrice).toBe('100');
    reply(0);
    expect(host.querySelector<HTMLInputElement>('#product-search-max-price')!.value).toBe('100.0');
    remove('Remove max price: R100');
    expect(host.querySelector<HTMLInputElement>('#product-search-max-price')!.value).toBe('');
  });

  // FE-V04-03: Preserves genuinely different unapplied draft
  it('preserves different draft when removing applied filter', () => {
    enterPrice('min-price', '25');
    enterPrice('max-price', '100');
    submit();
    reply(0);
    // Change draft to different value without submitting
    enterPrice('min-price', '50');
    // Remove minPrice filter — should NOT clear draft because 50 != 25
    remove('Remove min price: R25');
    expect(host.querySelector<HTMLInputElement>('#product-search-min-price')!.value).toBe('50');
  });

  // FE-V04-04: Removing last price filter does not cause invalid empty search
  it('abandons search when removing last filter without sending empty request', () => {
    enterPrice('min-price', '25');
    submit();
    reply(0);
    expect(requests.length).toBe(1);
    remove('Remove min price: R25');
    // Should not send another request
    expect(requests.length).toBe(1);
    // Should show no applied criteria
    expect(host.querySelector('.applied-criteria')).toBeNull();
    // Focus should return to query input
    expect(document.activeElement?.id).toBe('product-search-query');
  });

  // FE-V04-05: Removing non-price filter preserves applied price criteria
  it('removing size preserves applied price criteria', () => {
    const familySelect = host.querySelector<HTMLSelectElement>('#product-search-family')!;
    familySelect.value = 'Apparel';
    familySelect.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    const sizeSelect = host.querySelector<HTMLSelectElement>('#product-search-size')!;
    sizeSelect.value = 'Apparel:M';
    sizeSelect.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    enterPrice('min-price', '50');
    enterPrice('max-price', '200');
    submit();
    expect(requests[0].request).toEqual({ size: 'Apparel:M', minPrice: '50', maxPrice: '200', pageSize: 20, cursor: null });
    reply(0);
    // Remove size, price should be preserved
    const removeButton = Array.from(host.querySelectorAll('button'))
      .find(candidate => candidate.textContent?.trim().startsWith('Remove size:'))!;
    removeButton.click();
    fixture.detectChanges();
    expect(requests[1].request).toEqual({ minPrice: '50', maxPrice: '200', pageSize: 20, cursor: null });
  });
});

describe('FE-V05: Validation and accessibility', () => {
  let fixture: ComponentFixture<StorefrontSearchComponent>;
  let host: HTMLElement;
  let requests: { request: ProductSearchRequest; response: Subject<SearchObservation> }[];

  beforeEach(() => {
    requests = [];
    TestBed.configureTestingModule({
      imports: [StorefrontSearchComponent],
      providers: [provideRouter([]), { provide: ProductSearchClient, useValue: {
        search: (request: ProductSearchRequest) => {
          const response = new Subject<SearchObservation>();
          requests.push({ request, response });
          return response;
        },
      } }],
    });
    fixture = TestBed.createComponent(StorefrontSearchComponent);
    fixture.detectChanges();
    host = fixture.nativeElement;
  });

  function enterPrice(field: 'min-price' | 'max-price', value: string): void {
    const input = host.querySelector<HTMLInputElement>('#product-search-' + field)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function submit(): void {
    host.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
    fixture.detectChanges();
  }

  // FE-V05-01: Invalid minimum price shows accessible error
  it('shows accessible error for invalid minPrice with aria-invalid', () => {
    enterPrice('min-price', '-10');
    submit();
    expect(host.querySelector('#product-search-min-price')!.getAttribute('aria-invalid')).toBe('true');
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
    expect(host.querySelector('#price-feedback')!.getAttribute('role')).toBe('alert');
  });

  // FE-V05-02: Invalid maximum price shows accessible error
  it('shows accessible error for invalid maxPrice with aria-invalid', () => {
    enterPrice('max-price', '10.5.5');
    submit();
    expect(host.querySelector('#product-search-max-price')!.getAttribute('aria-invalid')).toBe('true');
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });

  // FE-V05-03: Reversed bounds shows appropriate error on both inputs
  it('shows reversed bounds error on both price inputs', () => {
    enterPrice('min-price', '100');
    enterPrice('max-price', '50');
    submit();
    expect(host.querySelector('#product-search-min-price')!.getAttribute('aria-invalid')).toBe('true');
    expect(host.querySelector('#product-search-max-price')!.getAttribute('aria-invalid')).toBe('true');
    expect(host.querySelector('#price-feedback')!.textContent).toContain('greater than or equal');
  });

  // FE-V05-04: Validation message is cleared after valid submission
  it('clears validation error after successful correction', () => {
    enterPrice('min-price', '-10');
    submit();
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
    // Correct the error
    enterPrice('min-price', '10');
    submit();
    expect(host.querySelector('#price-feedback')!.textContent).toBe('');
    expect(host.querySelector('#product-search-min-price')!.getAttribute('aria-invalid')).toBeNull();
  });

  // FE-V05-05: Price inputs have aria-describedby for hints
  it('price inputs have accessible hint descriptions', () => {
    const minInput = host.querySelector('#product-search-min-price')!;
    const maxInput = host.querySelector('#product-search-max-price')!;
    expect(minInput.getAttribute('aria-describedby')).toContain('price-hint');
    expect(maxInput.getAttribute('aria-describedby')).toContain('price-hint');
  });

  // FE-V05-06: Explicit Apply behaviour preserved
  it('requires explicit Apply to send search request', () => {
    enterPrice('min-price', '25');
    enterPrice('max-price', '100');
    // No request sent yet
    expect(requests.length).toBe(0);
    submit();
    // Now request is sent
    expect(requests.length).toBe(1);
  });

  // FE-V05-07: Rejects whitespace in price input
  it('rejects whitespace in price values', () => {
    enterPrice('min-price', ' 100');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });

  // FE-V05-08: Rejects plus sign in price input
  it('rejects explicit positive sign in price values', () => {
    enterPrice('min-price', '+100');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });

  // FE-V05-09: Rejects comma as decimal separator
  it('rejects comma as decimal separator', () => {
    enterPrice('min-price', '10,50');
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });

  // FE-V05-10: Rejects excess precision beyond 61 bytes
  it('rejects values exceeding 61 byte limit', () => {
    const tooLong = '1'.repeat(62);
    enterPrice('min-price', tooLong);
    submit();
    expect(requests.length).toBe(0);
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });
});

// FINAL-02: Actual focus management tests (not aria-invalid substitutions)
describe('FINAL-02: Invalid price actual focus management', () => {
  let fixture: ComponentFixture<StorefrontSearchComponent>;
  let host: HTMLElement;
  let requests: { request: ProductSearchRequest; response: Subject<SearchObservation> }[];

  beforeEach(() => {
    requests = [];
    TestBed.configureTestingModule({
      imports: [StorefrontSearchComponent],
      providers: [provideRouter([]), { provide: ProductSearchClient, useValue: {
        search: (request: ProductSearchRequest) => {
          const response = new Subject<SearchObservation>();
          requests.push({ request, response });
          return response;
        },
      } }],
    });
    fixture = TestBed.createComponent(StorefrontSearchComponent);
    fixture.detectChanges();
    host = fixture.nativeElement;
  });

  function enterPrice(field: 'min-price' | 'max-price', value: string): void {
    const input = host.querySelector<HTMLInputElement>('#product-search-' + field)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function submit(): void {
    host.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
    fixture.detectChanges();
  }

  // FINAL-02-01: Invalid minimum price focuses the minimum price input
  it('focuses minimum price input when minPrice is invalid', () => {
    enterPrice('min-price', '-10');
    submit();
    expect(document.activeElement?.id).toBe('product-search-min-price');
    // aria-invalid is also set but focus is the actual requirement
    expect(host.querySelector('#product-search-min-price')!.getAttribute('aria-invalid')).toBe('true');
  });

  // FINAL-02-02: Invalid maximum price focuses the maximum price input
  it('focuses maximum price input when maxPrice is invalid', () => {
    enterPrice('max-price', 'abc');
    submit();
    expect(document.activeElement?.id).toBe('product-search-max-price');
    expect(host.querySelector('#product-search-max-price')!.getAttribute('aria-invalid')).toBe('true');
  });

  // FINAL-02-03: Reversed bounds focuses minimum price input
  it('focuses minimum price input when bounds are reversed', () => {
    enterPrice('min-price', '100');
    enterPrice('max-price', '50');
    submit();
    expect(document.activeElement?.id).toBe('product-search-min-price');
    // Both inputs should have aria-invalid
    expect(host.querySelector('#product-search-min-price')!.getAttribute('aria-invalid')).toBe('true');
    expect(host.querySelector('#product-search-max-price')!.getAttribute('aria-invalid')).toBe('true');
  });

  // FINAL-02-04: Invalid minPrice with leading zeros focuses minimum
  it('focuses minimum price input when minPrice has leading zeros', () => {
    enterPrice('min-price', '0100');
    submit();
    // Leading zeros make the input invalid
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
    expect(document.activeElement?.id).toBe('product-search-min-price');
  });

  // FINAL-02-05: Invalid maxPrice with scientific notation focuses maximum
  it('focuses maximum price input when maxPrice uses scientific notation', () => {
    enterPrice('max-price', '1e5');
    submit();
    // Scientific notation is invalid
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
    expect(document.activeElement?.id).toBe('product-search-max-price');
  });

  // FINAL-02-06: Validation messages remain correctly associated
  it('validation messages remain associated via aria-describedby', () => {
    enterPrice('min-price', '-10');
    submit();
    const minInput = host.querySelector('#product-search-min-price')!;
    expect(minInput.getAttribute('aria-describedby')).toContain('price-feedback');
    expect(host.querySelector('#price-feedback')!.textContent).toContain('valid');
  });

  // FINAL-02-07: Validation feedback uses role="alert" for accessibility
  it('validation feedback uses role="alert" for screen reader announcement', () => {
    enterPrice('min-price', '-10');
    submit();
    const priceFeedback = host.querySelector('#price-feedback')!;
    expect(priceFeedback.getAttribute('role')).toBe('alert');
    expect(priceFeedback.textContent).toContain('valid');
  });
});
