import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { forkJoin, map, of, startWith, switchMap } from 'rxjs';
import { CartClient, CartSubject } from '../../../data-access/cart/cart-client';
import { CatalogueApiClient } from '../../../data-access/catalogue/catalogue-api-client';
import { formatZarBasePrice } from '../../../data-access/catalogue/commercial-contract';
import { ProductSummaryImageComponent } from '../catalogue/components/product-summary-image/product-summary-image.component';

@Component({
  standalone: true,
  imports: [RouterLink, ProductSummaryImageComponent],
  templateUrl: './cart-page.component.html',
  styleUrl: './cart-page.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CartPageComponent {
  protected readonly cart = inject(CartClient);
  private readonly products = inject(CatalogueApiClient);
  protected readonly format = formatZarBasePrice;
  protected readonly access = signal('');
  private readonly generation = signal(0);
  private readonly request = computed(() => ({cart: this.cart.snapshot(), generation: this.generation()}));
  private readonly facts = toSignal(toObservable(this.request).pipe(switchMap(request => {
    const items = request.cart?.items ?? [];
    if (!items.length) return of(null);
    return forkJoin(items.map(item => {
      const {productId, variantId} = item.subject;
      return this.products.loadProduct(productId).pipe(switchMap(product => {
        if (product.kind !== 'product' || !product.product.variants.some(variant => variant.variantId === variantId)) {
          return of({item, product: null, detail: null});
        }
        return this.products.loadCommercial(productId, variantId).pipe(map(observation => ({
          item,
          product: observation.kind === 'commercial' ? product.product : null,
          detail: observation.kind === 'commercial' ? observation.detail : null,
        })));
      }));
    })).pipe(map(lines => ({request, lines})), startWith(null));
  })));
  protected readonly lines = computed(() => {
    const request = this.request();
    const result = this.facts();
    return result?.request === request ? result.lines : (request.cart?.items ?? []).map(item => ({
      item, product: null, detail: null,
    }));
  });

  constructor() { this.cart.refresh(); }

  protected connect(event: Event): void {
    event.preventDefault();
    const code = this.access();
    this.access.set('');
    this.cart.connect(code);
  }

  protected remove(subject: CartSubject, heading: HTMLElement): void {
    heading.focus();
    this.cart.mutate('REMOVE', subject, 0);
  }
  protected refresh(): void {
    this.generation.update(value => value + 1);
    this.cart.refresh();
  }
}
