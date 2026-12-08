import { ChangeDetectionStrategy, Component, computed, DestroyRef, ElementRef, effect, inject, input, OnInit, output, signal, untracked, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { CategoryNavigationState } from '../../../data-access/search/category-navigation-state';

import {
  ProductSearchClient, ProductSearchCriteria, SearchFamily, SearchObservation, SearchSize, SearchSort, productSearchSizes,
  SearchCategoryOption, validatePriceInput, canonicalizePriceInput, validatePriceBounds,
} from '../../../data-access/search/product-search-client';

type SearchState = SearchObservation | { readonly kind: 'initial' | 'loading' | 'invalid-input' | 'invalid-price' | 'category-stale' };
const pageSize = 20;
const whitespace = /\p{White_Space}+/gu;
const messages = {
  'invalid-input': 'Enter a search term using up to eight words and 320 UTF-8 bytes, or choose a filter.',
  'invalid-price': 'Enter a valid price. Use digits and an optional decimal point.',
  'category-stale': 'The selected category is unavailable. Retry or remove the category filter.',
  invalid: 'Use 2 to 80 characters and up to eight words, then search again.',
  restart: 'Search results have changed. Restart Search to see current products.',
  throttled: 'Search is busy. Wait a moment before trying again.',
  unavailable: 'Search is temporarily unavailable. Try again later.',
  error: 'Search could not be completed. Try again.',
} as const;

/** Price validation error types */
type PriceValidationError = 'invalid-min' | 'invalid-max' | 'reversed-bounds' | null;

@Component({
  selector: 'app-storefront-search',
  standalone: true,
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './storefront-search.component.html',
  styleUrl: './storefront-search.component.css',
})
export class StorefrontSearchComponent implements OnInit {
  readonly fixedCategory = input<SearchCategoryOption | null>(null);
  readonly categoryRejected = output<void>();
  private readonly sharedNavigation = inject(CategoryNavigationState, { optional: true });
  private readonly client = inject(ProductSearchClient);
  private readonly input = viewChild.required<ElementRef<HTMLInputElement>>('query');
  private readonly minPriceInput = viewChild.required<ElementRef<HTMLInputElement>>('minPrice');
  private readonly maxPriceInput = viewChild.required<ElementRef<HTMLInputElement>>('maxPrice');
  private readonly resultsHeading = viewChild.required<ElementRef<HTMLElement>>('resultsHeading');
  private inFlight?: Subscription;
  private generation = 0;
  private readonly categoryNavigation = this.sharedNavigation ?? new CategoryNavigationState(this.client);
  private readonly seenProductIds = new Set<string>();
  private requestedCursor: string | null = null;

  protected readonly draftKeyword = signal('');
  protected readonly draftFamily = signal<SearchFamily | ''>('');
  protected readonly draftSize = signal<SearchSize | ''>('');
  protected readonly draftColour = signal<'' | 'BLACK'>('');
  protected readonly draftSort = signal<SearchSort>('product-id-asc');
  protected readonly draftMinPrice = signal('');
  protected readonly draftMaxPrice = signal('');
  protected readonly draftCategoryId = signal('');
  protected readonly priceValidationError = signal<PriceValidationError>(null);
  protected readonly categorySelectionUnavailable = signal(false);
  protected readonly appliedCategoryLabel = signal('');
  protected readonly navigation = this.categoryNavigation.state;
  protected readonly categoryOptions = computed(() => {
    const state = this.navigation();
    return state.kind === 'available' ? state.items : [];
  });
  protected readonly applied = signal<Readonly<ProductSearchCriteria> | null>(null);
  protected readonly draftCategoryUnavailable = computed(() => {
    const id = this.draftCategoryId();
    return id !== '' && !this.categoryOptions().some(option => option.categoryId === id);
  });
  protected readonly sizes = computed<readonly SearchSize[]>(() => {
    const family = this.draftFamily();
    return family === '' ? [] : productSearchSizes[family];
  });
  private lastProductId: string | null = null;

  protected readonly state = signal<SearchState>({ kind: 'initial' });

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.abandon();
      if (!this.sharedNavigation) this.categoryNavigation.ngOnDestroy();
    });
    effect(() => {
      const navigation = this.navigation();
      const selected = untracked(this.applied)?.categoryId;
      if (!this.fixedCategory() && selected && navigation.kind !== 'loading'
          && !this.categoryOptions().some(option => option.categoryId === selected)) {
        this.generation++;
        this.inFlight?.unsubscribe();
        this.resetContinuation();
        this.state.set({ kind: 'category-stale' });
      }
    });
    this.categoryNavigation.ensureLoaded();
  }

  ngOnInit(): void {
    const category = this.fixedCategory();
    if (category) this.apply({ categoryId: category.categoryId }, category.label, false);
  }

  protected submit(event: Event): void {
    event.preventDefault();
    const query = this.draftKeyword();
    const size = this.draftSize();
    const colour = this.draftColour();
    const sort = this.draftSort();
    const minPriceRaw = this.draftMinPrice();
    const maxPriceRaw = this.draftMaxPrice();
    const categoryIdRaw = this.fixedCategory()?.categoryId ?? this.draftCategoryId();

    // Validate price inputs with actual focus management (FINAL-02)
    this.priceValidationError.set(null);
    this.categorySelectionUnavailable.set(false);
    if (minPriceRaw !== '' && !validatePriceInput(minPriceRaw)) {
      this.abandon();
      this.priceValidationError.set('invalid-min');
      this.state.set({ kind: 'invalid-price' });
      this.minPriceInput().nativeElement.focus();
      return;
    }
    if (maxPriceRaw !== '' && !validatePriceInput(maxPriceRaw)) {
      this.abandon();
      this.priceValidationError.set('invalid-max');
      this.state.set({ kind: 'invalid-price' });
      this.maxPriceInput().nativeElement.focus();
      return;
    }
    if (!validatePriceBounds(minPriceRaw || undefined, maxPriceRaw || undefined)) {
      this.abandon();
      this.priceValidationError.set('reversed-bounds');
      this.state.set({ kind: 'invalid-price' });
      this.minPriceInput().nativeElement.focus();
      return;
    }

    const category = this.fixedCategory() ?? this.categoryOptions().find(option => option.categoryId === categoryIdRaw);
    if (categoryIdRaw !== '' && category === undefined) {
      this.categorySelectionUnavailable.set(true);
      return;
    }

    // Canonicalize valid price bounds
    const minPrice = minPriceRaw !== '' ? canonicalizePriceInput(minPriceRaw) : null;
    const maxPrice = maxPriceRaw !== '' ? canonicalizePriceInput(maxPriceRaw) : null;
    const hasPrice = minPrice !== null || maxPrice !== null;
    const categoryId = category?.categoryId;

    // Check for valid search criteria (keyword OR size OR colour OR price OR category)
    const hasNonPriceCriteria = query !== '' || size !== '' || colour !== '' || categoryId !== undefined;
    if (!hasNonPriceCriteria && !hasPrice) {
      this.abandon();
      this.state.set({ kind: 'invalid-input' });
      this.input().nativeElement.focus();
      return;
    }

    // Validate keyword if present
    if (query !== '' && !this.validInput(query)) {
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
      ...(minPrice !== null ? { minPrice } : {}),
      ...(maxPrice !== null ? { maxPrice } : {}),
      ...(categoryId !== undefined ? { categoryId } : {}),
    }, category?.label);
  }

  protected changeCategory(value: string): void {
    if (value !== '' && !this.categoryOptions().some(option => option.categoryId === value)) return;
    this.draftCategoryId.set(value);
    this.categorySelectionUnavailable.set(false);
  }

  protected refreshCategories(): void {
    this.categoryNavigation.refresh();
  }

  protected categoryFeedback(): string {
    if (this.categorySelectionUnavailable()) return 'Choose an available category before applying filters.';
    switch (this.navigation().kind) {
      case 'loading': return 'Loading categories.';
      case 'empty': return 'No categories are available.';
      case 'unavailable': return 'Categories are temporarily unavailable.';
      case 'malformed': return 'Categories could not be loaded.';
      default: return '';
    }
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

  protected removeFilter(filter: 'size' | 'colour' | 'minPrice' | 'maxPrice' | 'categoryId'): void {
    const current = this.applied();
    if (!current || current[filter] === undefined || (filter === 'categoryId' && this.fixedCategory())) return;
    const remaining = { ...current };
    delete remaining[filter];
    if (filter === 'size' && this.draftSize() === current.size) this.draftSize.set('');
    if (filter === 'colour' && this.draftColour() === current.colour) this.draftColour.set('');
    // Use canonical comparison for price fields: 25.00 should match applied 25
    if (filter === 'minPrice') {
      const draftCanonical = canonicalizePriceInput(this.draftMinPrice());
      if (draftCanonical === current.minPrice) this.draftMinPrice.set('');
    }
    if (filter === 'maxPrice') {
      const draftCanonical = canonicalizePriceInput(this.draftMaxPrice());
      if (draftCanonical === current.maxPrice) this.draftMaxPrice.set('');
    }
    if (filter === 'categoryId' && this.draftCategoryId() === current.categoryId) this.draftCategoryId.set('');
    if (!remaining.query && !remaining.size && !remaining.colour && !remaining.minPrice && !remaining.maxPrice && !remaining.categoryId) {
      this.abandon();
      this.input().nativeElement.focus();
      return;
    }
    this.apply(remaining);
  }

  private apply(criteria: ProductSearchCriteria, categoryLabel = this.appliedCategoryLabel(), focus = true): void {
    this.abandon();
    this.appliedCategoryLabel.set(criteria.categoryId ? categoryLabel : '');
    this.applied.set(Object.freeze({ ...criteria }));
    if (focus) this.resultsHeading().nativeElement.focus();
    this.load(null);
  }

  private abandon(): void {
    this.generation++;
    this.inFlight?.unsubscribe();
    this.inFlight = undefined;
    this.applied.set(null);
    this.appliedCategoryLabel.set('');
    this.resetContinuation();
    this.priceValidationError.set(null);
    this.categorySelectionUnavailable.set(false);
    this.state.set({ kind: 'initial' });
  }

  protected clear(): void {
    this.abandon();
    this.draftKeyword.set('');
    this.draftFamily.set('');
    this.draftSize.set('');
    this.draftColour.set('');
    this.draftSort.set('product-id-asc');
    this.draftMinPrice.set('');
    this.draftMaxPrice.set('');
    this.draftCategoryId.set('');
    this.priceValidationError.set(null);
    this.categorySelectionUnavailable.set(false);
    const category = this.fixedCategory();
    if (category) this.apply({ categoryId: category.categoryId }, category.label, false);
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

  protected priceErrorMessage(): string {
    const error = this.priceValidationError();
    switch (error) {
      case 'invalid-min': return 'Enter a valid minimum price.';
      case 'invalid-max': return 'Enter a valid maximum price.';
      case 'reversed-bounds': return 'Maximum price must be greater than or equal to minimum price.';
      default: return '';
    }
  }

  protected isMinPriceInvalid(): boolean {
    const error = this.priceValidationError();
    return error === 'invalid-min' || error === 'reversed-bounds';
  }

  protected isMaxPriceInvalid(): boolean {
    const error = this.priceValidationError();
    return error === 'invalid-max' || error === 'reversed-bounds';
  }

  /** Returns applied price range description for display */
  protected appliedPriceDescription(): string | null {
    const criteria = this.applied();
    if (!criteria) return null;
    const min = criteria.minPrice;
    const max = criteria.maxPrice;
    if (min !== undefined && max !== undefined) {
      return `R${min} – R${max}`;
    } else if (min !== undefined) {
      return `R${min} or more`;
    } else if (max !== undefined) {
      return `R${max} or less`;
    }
    return null;
  }

  protected status(current: SearchState): string {
    if (current.kind === 'loading') return this.requestedCursor === null
      ? 'Loading search results.' : 'Loading next products.';
    if (current.kind !== 'page') return '';
    const count = current.page.items.length;
    if (count === 0) return this.applied()?.size || this.applied()?.colour || this.applied()?.categoryId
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
      if (criteria.categoryId && result.kind === 'invalid') {
        this.resetContinuation();
        this.state.set({ kind: 'category-stale' });
        if (this.fixedCategory()) this.categoryRejected.emit();
        else this.refreshCategories();
      } else {
        if (this.fixedCategory() && (result.kind === 'unavailable' || result.kind === 'restart')) {
          this.resetContinuation();
        }
        this.state.set(result);
      }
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
