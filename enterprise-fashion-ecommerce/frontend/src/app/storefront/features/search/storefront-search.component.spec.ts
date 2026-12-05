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

  it('submits explicitly and rejects blank, oversized or excessive terms locally', () => {
    expect(host.querySelector('label')!.htmlFor).toBe(host.querySelector('input')!.id);
    for (const invalid of [' \u0085 ', '界'.repeat(107), 'a b c d e f g h i', 'ab\u200b']) {
      enter(invalid);
      submit();
      expect(host.querySelector('[role=alert]')!.textContent).toContain('Enter a search term');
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
    click('Clear');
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
      expect(host.querySelector('[role=alert]')!.textContent).toContain(message);
    }
  });

  it('omits Search from the default route registry', () => {
    expect(routes.some(route => route.path === 'search')).toBeFalse();
  });
});
