import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Subject } from 'rxjs';
import { CategoryNavigationState } from '../../../data-access/search/category-navigation-state';
import {
  CategoryNavigation, ProductSearchClient, ProductSearchRequest, SearchObservation,
} from '../../../data-access/search/product-search-client';
import { CategoryBrowseComponent } from './category-browse.component';
import { StorefrontCategoryNavigationComponent } from './storefront-category-navigation.component';
import { Title } from '@angular/platform-browser';

const coats = { categoryId: '00000000-0000-4000-8000-000000000001', label: 'Coats' };
const linen = { categoryId: '00000000-0000-4000-8000-000000000002', label: 'Linen' };
const path = (id: string) => '/categories/' + id;

describe('Controlled storefront Category browsing', () => {
  let loads: Subject<CategoryNavigation>[];
  let searches: { criteria: ProductSearchRequest; result: Subject<SearchObservation> }[];

  beforeEach(() => {
    loads = [];
    searches = [];
    TestBed.configureTestingModule({ providers: [
      provideRouter([{ path: 'categories/:categoryId', component: CategoryBrowseComponent }]),
      CategoryNavigationState,
      { provide: ProductSearchClient, useValue: {
        categories: () => {
          const response = new Subject<CategoryNavigation>();
          loads.push(response);
          return response;
        },
        search: (criteria: ProductSearchRequest) => {
          const result = new Subject<SearchObservation>();
          searches.push({ criteria, result });
          return result;
        },
      } },
    ] });
  });

  function available(index = 0): void {
    loads[index].next({ kind: 'available', items: [coats, linen] });
  }

  function page(index: number, items = [{ productId: 'fixture-product', name: 'Fixture Product' }],
                nextCursor: string | null = null): void {
    searches[index].result.next({ kind: 'page', page: { items, nextCursor } });
  }

  it('renders actual ordered Category links and reuses one observation when the route opens', async () => {
    const fixture = TestBed.createComponent(StorefrontCategoryNavigationComponent);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Loading categories');
    const router = await RouterTestingHarness.create();
    available();
    fixture.detectChanges();
    const links = [...fixture.nativeElement.querySelectorAll('li a')] as HTMLAnchorElement[];
    expect(links.map(link => [link.textContent?.trim(), link.pathname]))
      .toEqual([['Coats', path(coats.categoryId)], ['Linen', path(linen.categoryId)]]);
    links[0].click();
    await fixture.whenStable();
    router.detectChanges();
    expect(TestBed.inject(Router).url).toBe(path(coats.categoryId));
    expect(router.routeNativeElement?.querySelector('h1')?.textContent).toBe('Coats');
    expect(loads).toHaveSize(1);
    expect(searches[0].criteria).toEqual({ categoryId: coats.categoryId, pageSize: 20, cursor: null });
  });

  it('opens a directly addressed Category and handles a complete empty Product page', async () => {
    const router = await RouterTestingHarness.create(path(linen.categoryId));
    expect(router.routeNativeElement?.textContent).toContain('Loading category');
    expect(searches).toHaveSize(0);
    available();
    router.detectChanges();
    expect(router.routeNativeElement?.querySelector('h1')?.textContent).toBe('Linen');
    expect(TestBed.inject(Title).getTitle()).toContain('Linen');
    expect(searches[0].criteria).toEqual({ categoryId: linen.categoryId, pageSize: 20, cursor: null });
    page(0, []);
    router.detectChanges();
    expect(router.routeNativeElement?.textContent).toContain('No products match');
    expect(router.routeNativeElement?.querySelector('select#product-search-category-id')).toBeNull();
  });

  it('keeps Category fixed for combined criteria, continuation, individual removal and reset', async () => {
    const router = await RouterTestingHarness.create(path(coats.categoryId));
    available();
    router.detectChanges();
    const host = router.routeNativeElement!;
    function change(name: string, value: string, event: 'change' | 'input'): void {
      const control = host.querySelector<HTMLInputElement>('#product-search-' + name)!;
      control.value = value;
      control.dispatchEvent(new Event(event));
      router.detectChanges();
    }
    function click(label: string): void {
      Array.from(host.querySelectorAll('button')).find(button => button.textContent?.trim() === label)!.click();
      router.detectChanges();
    }
    change('query', 'coat', 'input');
    change('family', 'Apparel', 'change');
    change('size', 'Apparel:M', 'change');
    change('colour', 'BLACK', 'change');
    change('sort', 'name-asc', 'change');
    change('min-price', '25', 'input');
    change('max-price', '80', 'input');
    expect(searches).toHaveSize(1);
    click('Apply Filters');
    const combined: ProductSearchRequest = { categoryId: coats.categoryId, query: 'coat', size: 'Apparel:M',
      colour: 'BLACK', sort: 'name-asc', minPrice: '25', maxPrice: '80', pageSize: 20, cursor: null };
    expect(searches[1].criteria).toEqual(combined);
    page(1, undefined, 'context-cursor');
    router.detectChanges();
    expect(host.querySelector('main ul a, section ul a')?.getAttribute('href')).toBe('/products/fixture-product');
    click('Show next products');
    expect(searches[2].criteria).toEqual({ ...combined, cursor: 'context-cursor' });
    click('Remove colour: Black');
    const { colour: _, ...remaining } = combined;
    expect(searches[3].criteria).toEqual(remaining);
    expect(host.textContent).not.toContain('Remove category:');
    click('Reset All');
    expect(searches[4].criteria).toEqual({ categoryId: coats.categoryId, pageSize: 20, cursor: null });
  });

  it('cancels obsolete Product results and cursors when the router changes Category', async () => {
    const router = await RouterTestingHarness.create(path(coats.categoryId));
    available();
    router.detectChanges();
    page(0, undefined, 'coats-cursor');
    router.detectChanges();
    router.routeNativeElement!.querySelector<HTMLButtonElement>('section > button')!.click();
    expect(searches[1].criteria.cursor).toBe('coats-cursor');
    await router.navigateByUrl(path(linen.categoryId), CategoryBrowseComponent);
    expect(searches[1].result.observed).toBeFalse();
    page(1, [{ productId: 'obsolete', name: 'Obsolete result' }]);
    page(2, [{ productId: 'linen', name: 'Linen result' }]);
    router.detectChanges();
    expect(searches[2].criteria).toEqual({ categoryId: linen.categoryId, pageSize: 20, cursor: null });
    expect(router.routeNativeElement?.textContent).toContain('Linen result');
    expect(router.routeNativeElement?.textContent).not.toContain('Obsolete result');
    await router.navigateByUrl(path(coats.categoryId), CategoryBrowseComponent);
    expect(searches[3].criteria.cursor).toBeNull();
    expect(searches[3].criteria.categoryId).toBe(coats.categoryId);
  });

  it('clears withdrawn results and keeps failed, malformed and unknown URLs scoped', async () => {
    const router = await RouterTestingHarness.create(path(coats.categoryId));
    available();
    router.detectChanges();
    page(0, undefined, 'coats-cursor');
    router.detectChanges();
    router.routeNativeElement!.querySelector<HTMLButtonElement>('section > button')!.click();
    searches[1].result.next({ kind: 'invalid' });
    loads[1].next({ kind: 'available', items: [linen] });
    router.detectChanges();
    expect(router.routeNativeElement?.textContent).toContain('This category is unavailable');
    expect(router.routeNativeElement?.textContent).not.toContain('Fixture Product');
    expect(TestBed.inject(Router).url).toBe(path(coats.categoryId));
    expect(searches).toHaveSize(2);
    await router.navigateByUrl(path('malformed'), CategoryBrowseComponent);
    expect(router.routeNativeElement?.textContent).toContain('This category link is invalid');
    await router.navigateByUrl(path('00000000-0000-4000-8000-000000000003'), CategoryBrowseComponent);
    expect(router.routeNativeElement?.textContent).toContain('This category is unavailable');
    expect(searches).toHaveSize(2);
  });

  it('distinguishes empty, unavailable and malformed navigation and cancels superseded observations', () => {
    const fixture = TestBed.createComponent(StorefrontCategoryNavigationComponent);
    fixture.detectChanges();
    const state = TestBed.inject(CategoryNavigationState);
    loads[0].next({ kind: 'unavailable' });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('temporarily unavailable');
    fixture.nativeElement.querySelector('button').click();
    state.refresh();
    expect(loads[1].observed).toBeFalse();
    loads[1].next({ kind: 'available', items: [coats] });
    loads[2].next({ kind: 'malformed' });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('could not be loaded');
    expect(fixture.nativeElement.textContent).not.toContain('Coats');
    fixture.nativeElement.querySelector('button').click();
    loads[3].next({ kind: 'empty' });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('No categories are available');
  });
});
