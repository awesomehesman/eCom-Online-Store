import { afterRenderEffect, ChangeDetectionStrategy, Component, computed, inject, linkedSignal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { Title } from '@angular/platform-browser';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { map } from 'rxjs';
import { CategoryNavigationState } from '../../../data-access/search/category-navigation-state';
import { validateCategoryId } from '../../../data-access/search/product-search-client';
import { StorefrontSearchComponent } from '../search/storefront-search.component';

@Component({
  standalone: true,
  imports: [RouterLink, StorefrontSearchComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <nav aria-label="Category browsing">
      <a routerLink="/">Storefront</a>
      <span aria-hidden="true"> / </span>
      <a routerLink="/search">Search all products</a>
    </nav>
    @if (category(); as current) {
      <h1>{{ current.label }}</h1>
      @if (rejectedId() === current.categoryId) {
        <p role="status">This category is unavailable. Try again or choose another category.</p>
        <button type="button" (click)="retry()">Try category again</button>
      } @else {
        @for (scope of [current]; track scope.categoryId) {
          <app-storefront-search [fixedCategory]="scope" (categoryRejected)="reject(scope.categoryId)" />
        }
      }
    } @else {
      <h1>Browse category</h1>
      <p role="status">{{ feedback() }}</p>
      @if (validId() && navigation.state().kind !== 'loading') {
        <button type="button" (click)="retry()">Try category again</button>
      }
    }
  `,
})
export class CategoryBrowseComponent {
  protected readonly navigation = inject(CategoryNavigationState);
  private readonly title = inject(Title);
  private readonly route = inject(ActivatedRoute);
  private readonly id = toSignal(this.route.paramMap.pipe(map(params => params.get('categoryId') ?? '')), {
    initialValue: this.route.snapshot.paramMap.get('categoryId') ?? '',
  });
  protected readonly rejectedId = linkedSignal<string, string | null>({ source: this.id, computation: () => null });
  protected readonly validId = computed(() => {
    const id = this.id();
    return id.length === 36 && id === id.toLowerCase() && validateCategoryId(id);
  });
  protected readonly category = computed(() => {
    const result = this.navigation.state();
    return this.validId() && result.kind === 'available'
      ? result.items.find(item => item.categoryId === this.id()) : undefined;
  });

  constructor() {
    this.navigation.ensureLoaded();
    afterRenderEffect(() => {
      const category = this.category();
      this.title.setTitle(category ? category.label + ' | Storefront' : 'Browse category');
    });
  }

  protected feedback(): string {
    if (!this.validId()) return 'This category link is invalid. Choose a category from storefront navigation.';
    switch (this.navigation.state().kind) {
      case 'loading': return 'Loading category.';
      case 'malformed':
      case 'unavailable': return 'Category information could not be confirmed. Try again.';
      default: return 'This category is unavailable. Choose another category.';
    }
  }

  protected reject(id: string): void {
    if (id !== this.id()) return;
    this.rejectedId.set(id);
    this.navigation.refresh();
  }

  protected retry(): void {
    this.rejectedId.set(null);
    this.navigation.refresh();
  }
}
