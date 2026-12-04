import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';

import { ProductSearchClient, SearchMatch, SearchObservation } from '../../../data-access/search/product-search-client';

type SearchState = SearchObservation | { readonly kind: 'initial' | 'loading' | 'invalid-input' };
const pageSize = 20;
const whitespace = /\p{White_Space}+/gu;
const messages = {
  'invalid-input': 'Enter a search term using up to eight words and 320 UTF-8 bytes.',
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
  private submitted: string | null = null;
  private lastProductId: string | null = null;

  protected readonly state = signal<SearchState>({ kind: 'initial' });

  constructor() {
    inject(DestroyRef).onDestroy(() => this.abandon());
  }

  protected submit(event: Event): void {
    event.preventDefault();
    const query = this.input().nativeElement.value;
    this.abandon();
    if (!this.validInput(query)) {
      this.state.set({ kind: 'invalid-input' });
      this.input().nativeElement.focus();
      return;
    }
    this.submitted = query;
    this.load(null);
  }

  protected abandon(): void {
    this.generation++;
    this.inFlight?.unsubscribe();
    this.inFlight = undefined;
    this.submitted = null;
    this.lastProductId = null;
    this.state.set({ kind: 'initial' });
  }

  protected clear(): void {
    this.abandon();
    this.input().nativeElement.value = '';
    this.input().nativeElement.focus();
  }

  protected next(): void {
    const current = this.state();
    if (current.kind !== 'page' || current.page.nextCursor === null) return;
    this.resultsHeading().nativeElement.focus();
    this.load(current.page.nextCursor);
  }

  protected restart(): void {
    if (this.submitted === null || this.state().kind === 'loading') return;
    this.input().nativeElement.value = this.submitted;
    this.lastProductId = null;
    this.resultsHeading().nativeElement.focus();
    this.load(null);
  }

  protected feedback(kind: SearchState['kind']): string {
    return kind === 'initial' || kind === 'loading' || kind === 'page' ? '' : messages[kind];
  }

  protected status(current: SearchState): string {
    if (current.kind === 'loading') return 'Loading search results.';
    if (current.kind !== 'page') return '';
    const count = current.page.items.length;
    if (count === 0) return 'No products match this search.';
    return count === 1 ? '1 product on this page.' : `${count} products on this page.`;
  }

  private validInput(query: string): boolean {
    if (query.length > 320 || new TextEncoder().encode(query).length > 320
        || /[\p{Cf}\p{Cs}]/u.test(query)) return false;
    const words = query.replace(whitespace, ' ').replace(/^ | $/g, '');
    return words !== '' && !/\p{Cc}/u.test(words) && words.split(' ').length <= 8;
  }

  private load(cursor: string | null): void {
    if (this.submitted === null) return;

    const request = ++this.generation;
    this.state.set({ kind: 'loading' });
    this.inFlight = this.client.search({ query: this.submitted, pageSize, cursor }).subscribe(observed => {
      if (this.generation !== request) return;
      const result = this.checkedContinuation(observed, cursor);
      this.state.set(result);
      if (result.kind === 'page') {
        this.lastProductId = result.page.items.at(-1)?.productId ?? this.lastProductId;
      }
    });
  }

  private checkedContinuation(observation: SearchObservation, cursor: string | null): SearchObservation {
    if (cursor === null || observation.kind !== 'page') return observation;
    const first: SearchMatch | undefined = observation.page.items[0];
    if (!first || this.lastProductId === null || first.productId <= this.lastProductId
        || observation.page.nextCursor === cursor) return { kind: 'error' };
    return observation;
  }
}
