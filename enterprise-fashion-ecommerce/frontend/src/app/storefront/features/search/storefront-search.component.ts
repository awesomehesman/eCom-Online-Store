import { ChangeDetectionStrategy, Component, computed, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';

import {
  ProductSearchClient, ProductSearchCriteria, SearchFamily, SearchObservation, SearchSize, SearchSort, productSearchSizes,
} from '../../../data-access/search/product-search-client';

type SearchState = SearchObservation | { readonly kind: 'initial' | 'loading' | 'invalid-input' };
const pageSize = 20;
const whitespace = /\p{White_Space}+/gu;
const messages = {
  'invalid-input': 'Enter a search term using up to eight words and 320 UTF-8 bytes, or choose a filter.',
  invalid: 'Use 2 to 80 characters and up to eight words, then search again.',
  restart: 'Search results have changed. Restart Search to see current products.',
  throttled: 'Search is busy. Wait a moment before trying again.',
  unavailable: 'Search is temporarily unavailable. Try again later.',
  error: 'Search could not be completed. Try again.',
} as const;

@Component({
  standalone: true,
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './storefront-search.component.html',
  styleUrl: './storefront-search.component.css',
})
export class StorefrontSearchComponent {
  private readonly client = inject(ProductSearchClient);
  private readonly input = viewChild.required<ElementRef<HTMLInputElement>>('query');
  private readonly resultsHeading = viewChild.required<ElementRef<HTMLElement>>('resultsHeading');
  private inFlight?: Subscription;
  private generation = 0;
  private readonly seenProductIds = new Set<string>();
  private requestedCursor: string | null = null;

  protected readonly draftKeyword = signal('');
  protected readonly draftFamily = signal<SearchFamily | ''>('');
  protected readonly draftSize = signal<SearchSize | ''>('');
  protected readonly draftColour = signal<'' | 'BLACK'>('');
  protected readonly draftSort = signal<SearchSort>('product-id-asc');
  protected readonly applied = signal<Readonly<ProductSearchCriteria> | null>(null);
  protected readonly sizes = computed<readonly SearchSize[]>(() => {
    const family = this.draftFamily();
    return family === '' ? [] : productSearchSizes[family];
  });
  private lastProductId: string | null = null;

  protected readonly state = signal<SearchState>({ kind: 'initial' });

  constructor() {
    inject(DestroyRef).onDestroy(() => this.abandon());
  }

  protected submit(event: Event): void {
    event.preventDefault();
    const query = this.draftKeyword();
    const size = this.draftSize();
    const colour = this.draftColour();
    const sort = this.draftSort();
    if ((query !== '' && !this.validInput(query)) || (query === '' && size === '' && colour === '')) {
      this.abandon();
      this.state.set({ kind: 'invalid-input' });
      this.input().nativeElement.focus();
      return;
    }
    this.apply({
      ...(query !== '' ? { query } : {}),
      ...(size !== '' ? { size } : {}),
      ...(colour !== '' ? { colour } : {}),
      ...(sort === 'name-asc' ? { sort } : {}),
    });
  }

  protected changeFamily(value: string): void {
    if (value !== '' && value !== 'Apparel' && value !== 'Footwear' && value !== 'Accessories') return;
    this.draftFamily.set(value);
    const size = this.draftSize();
    if (size !== '' && !this.sizes().includes(size)) this.draftSize.set('');
  }

  protected changeSize(value: string): void {
    this.draftSize.set(this.sizes().find(size => size === value) ?? '');
  }

  protected sizeLabel(size: SearchSize): string {
    if (size === 'Accessories:ONE_SIZE') return 'One size';
    return size.startsWith('Footwear:') ? 'UK ' + size.split(':')[2] : size.split(':')[1];
  }

  protected removeFilter(filter: 'size' | 'colour'): void {
    const current = this.applied();
    if (!current || current[filter] === undefined) return;
    const remaining = { ...current };
    delete remaining[filter];
    if (filter === 'size' && this.draftSize() === current.size) this.draftSize.set('');
    if (filter === 'colour' && this.draftColour() === current.colour) this.draftColour.set('');
    if (!remaining.query && !remaining.size && !remaining.colour) {
      this.abandon();
      this.input().nativeElement.focus();
      return;
    }
    this.apply(remaining);
  }

  private apply(criteria: ProductSearchCriteria): void {
    this.abandon();
    this.applied.set(Object.freeze({ ...criteria }));
    this.resultsHeading().nativeElement.focus();
    this.load(null);
  }

  private abandon(): void {
    this.generation++;
    this.inFlight?.unsubscribe();
    this.inFlight = undefined;
    this.applied.set(null);
    this.resetContinuation();
    this.state.set({ kind: 'initial' });
  }

  protected clear(): void {
    this.abandon();
    this.draftKeyword.set('');
    this.draftFamily.set('');
    this.draftSize.set('');
    this.draftColour.set('');
    this.draftSort.set('product-id-asc');
    this.input().nativeElement.focus();
  }

  protected next(): void {
    const current = this.state();
    if (current.kind !== 'page' || current.page.nextCursor === null) return;
    this.resultsHeading().nativeElement.focus();
    this.load(current.page.nextCursor);
  }

  protected retry(): void {
    if (!this.applied() || this.state().kind === 'loading') return;
    this.resultsHeading().nativeElement.focus();
    this.load(this.requestedCursor);
  }

  protected restart(): void {
    if (!this.applied() || this.state().kind === 'loading') return;
    this.resetContinuation();
    this.resultsHeading().nativeElement.focus();
    this.load(null);
  }

  private resetContinuation(): void {
    this.lastProductId = null;
    this.requestedCursor = null;
    this.seenProductIds.clear();
  }

  protected feedback(kind: SearchState['kind']): string {
    return kind === 'initial' || kind === 'loading' || kind === 'page' ? '' : messages[kind];
  }

  protected status(current: SearchState): string {
    if (current.kind === 'loading') return this.requestedCursor === null
      ? 'Loading search results.' : 'Loading next products.';
    if (current.kind !== 'page') return '';
    const count = current.page.items.length;
    if (count === 0) return this.applied()?.size || this.applied()?.colour
      ? 'No products match the applied filters.' : 'No products match this search.';
    return count === 1 ? '1 product on this page.' : `${count} products on this page.`;
  }

  private validInput(query: string): boolean {
    if (query.length > 320 || new TextEncoder().encode(query).length > 320
        || /[\p{Cf}\p{Cs}]/u.test(query)) return false;
    const words = query.replace(whitespace, ' ').replace(/^ | $/g, '');
    return words !== '' && !/\p{Cc}/u.test(words) && words.split(' ').length <= 8;
  }

  private load(cursor: string | null): void {
    const criteria = this.applied();
    if (!criteria) return;

    const request = ++this.generation;
    this.inFlight?.unsubscribe();
    this.requestedCursor = cursor;
    this.state.set({ kind: 'loading' });
    this.inFlight = this.client.search({ ...criteria, pageSize, cursor }).subscribe(observed => {
      if (this.generation !== request) return;
      const result = this.checkedPage(observed, cursor, criteria.sort);
      if (result.kind === 'page') {
        for (const item of result.page.items) this.seenProductIds.add(item.productId);
        this.lastProductId = result.page.items.at(-1)?.productId ?? this.lastProductId;
      }
      this.state.set(result);
    });
  }

  private checkedPage(observation: SearchObservation, cursor: string | null, sort: SearchSort | undefined): SearchObservation {
    if (observation.kind !== 'page') return observation;
    const { items, nextCursor } = observation.page;
    if (cursor !== null && (items.length === 0 || this.lastProductId === null || nextCursor === cursor
        || (sort !== 'name-asc' && items[0].productId <= this.lastProductId))) return { kind: 'error' };
    const pageIds = new Set<string>();
    for (const item of items) {
      if (this.seenProductIds.has(item.productId) || pageIds.has(item.productId)) return { kind: 'error' };
      pageIds.add(item.productId);
    }
    // The controlled source can inspect at most 100 candidates across a result set.
    if (this.seenProductIds.size + pageIds.size > 100) return { kind: 'error' };
    return observation;
  }
}
