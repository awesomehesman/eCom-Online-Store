import { Injectable, signal } from '@angular/core';
import { Subscription } from 'rxjs';
import { CategoryNavigation, ProductSearchClient } from './product-search-client';

@Injectable()
export class CategoryNavigationState {
  private readonly current = signal<CategoryNavigation | { readonly kind: 'loading' }>({ kind: 'loading' });
  readonly state = this.current.asReadonly();
  private flight?: Subscription;
  private generation = 0;
  private started = false;

  constructor(private readonly client: ProductSearchClient) {}

  ensureLoaded(): void {
    if (!this.started) this.refresh();
  }

  refresh(): void {
    this.started = true;
    const generation = ++this.generation;
    this.flight?.unsubscribe();
    this.current.set({ kind: 'loading' });
    this.flight = this.client.categories().subscribe(result => {
      if (this.generation === generation) this.current.set(result);
    });
  }

  ngOnDestroy(): void {
    this.generation++;
    this.flight?.unsubscribe();
  }
}
