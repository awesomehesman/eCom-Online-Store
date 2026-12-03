import { ChangeDetectionStrategy, Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Subject, distinctUntilChanged, filter, map, of, startWith, switchMap, tap } from 'rxjs';
import { CatalogueApiClient, CommercialObservation } from '../../../../../data-access/catalogue/catalogue-api-client';
import { ProductSummaryImageComponent } from '../../components/product-summary-image/product-summary-image.component';

import { formatZarBasePrice } from '../../../../../data-access/catalogue/commercial-contract';

import { CartClient } from '../../../../../data-access/cart/cart-client';

type CommercialState = CommercialObservation | { readonly kind: 'selection' | 'loading' };
const selectionRequired: CommercialState = { kind: 'selection' };
const loadingCommercial: CommercialState = { kind: 'loading' };

@Component({
  standalone: true,
  imports: [RouterLink, ProductSummaryImageComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './product-detail.component.html',
  styleUrl: './product-detail.component.scss',
})
export class ProductDetailComponent {
  protected readonly cart = inject(CartClient);
  private readonly route = inject(ActivatedRoute);
  private readonly api = inject(CatalogueApiClient);
  private readonly reload = new Subject<void>();
  private readonly heading = viewChild.required<ElementRef<HTMLHeadingElement>>('heading');
  private readonly selection = signal<string | null>(null);
  private readonly generation = signal(0);
  protected readonly formatBasePrice = formatZarBasePrice;
  protected readonly state = toSignal(this.route.paramMap.pipe(
    map(params => params.get('productId') ?? ''),
    distinctUntilChanged(),
    tap(() => this.selection.set(null)),
    switchMap(id => this.reload.pipe(startWith(undefined), switchMap(() => this.api.loadProduct(id).pipe(
      startWith({ kind: 'loading' } as const),
      tap(observation => {
        if (observation.kind === 'product'
            && !observation.product.variants.some(variant => variant.variantId === this.selection())) {
          this.selection.set(null);
        }
      }),
    )))),
  ), { initialValue: { kind: 'loading' } as const });
  protected readonly product = computed(() => {
    const state = this.state();
    return state.kind === 'product' ? state.product : null;
  });
  protected readonly selectedVariantId = computed(() => {
    const selected = this.selection();
    return this.product()?.variants.some(variant => variant.variantId === selected) ? selected : null;
  });
  private readonly commercialRequest = computed(() => {
    const productId = this.product()?.productId;
    const variantId = this.selectedVariantId();
    const generation = this.generation();
    return productId && variantId ? { productId, variantId, generation } : null;
  });

  private readonly commercialResponse = toSignal(toObservable(this.commercialRequest).pipe(
    switchMap(request => request === null ? of(null) : this.api.loadCommercial(request.productId, request.variantId).pipe(
      filter(() => request === this.commercialRequest()),
      tap(observation => {
        if (observation.kind === 'concealed') {
          // Reestablish Product visibility without treating Variant concealment as Product absence.
          this.heading().nativeElement.focus();
          this.selection.set(null);
          this.reload.next();
        }
      }),
      map(observation => ({ request, observation })),
    )),
  ));

  protected readonly commercialState = computed<CommercialState>(() => {
    const request = this.commercialRequest();
    if (request === null) return selectionRequired;
    const result = this.commercialResponse();
    return result?.request === request ? result.observation : loadingCommercial;
  });

  protected readonly canRetryCommercial = computed(() => {
    const state = this.commercialState();
    return state.kind === 'error' || state.kind === 'unavailable'
      || (state.kind === 'commercial' && (state.detail.basePrice.status === 'UNAVAILABLE'
        || state.detail.availability === 'UNAVAILABLE'));
  });

  protected readonly media = computed(() => {
    const product = this.product();
    const selected = this.selectedVariantId();
    return product?.media.filter(image => image.variantId === undefined || image.variantId === selected) ?? [];
  });

  constructor() { this.cart.refresh(); }

  protected addToCart(quantity: number): void {
    const productId = this.product()?.productId;
    const variantId = this.selectedVariantId();
    if (productId && variantId) this.cart.mutate('ADD', {productId, variantId}, quantity);
  }

  protected retry(): void {
    this.heading().nativeElement.focus();
    this.reload.next();
  }

  protected retryCommercial(): void {
    if (this.canRetryCommercial()) this.generation.update(value => value + 1);
  }

  protected select(variantId: string): void {
    const product = this.product();
    const next = product?.variants.some(variant => variant.variantId === variantId) ? variantId : null;
    if (this.selection() !== next) {
      this.selection.set(next);
      this.generation.update(value => value + 1);
    }
  }
}
