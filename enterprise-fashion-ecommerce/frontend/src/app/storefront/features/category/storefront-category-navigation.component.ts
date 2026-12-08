import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { CategoryNavigationState } from '../../../data-access/search/category-navigation-state';

@Component({
  standalone: true,
  imports: [RouterLink, RouterLinkActive],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <nav aria-label="Storefront discovery">
      <a routerLink="/search" routerLinkActive="current-location" ariaCurrentWhenActive="page">Search</a>
      <a routerLink="/cart" routerLinkActive="current-location" ariaCurrentWhenActive="page">Cart</a>
      <details #menu>
        <summary>Categories</summary>
        @let current = navigation.state();
        @switch (current.kind) {
          @case ('available') {
            <ul>
              @for (category of current.items; track category.categoryId) {
                <li>
                  <a [routerLink]="['/categories', category.categoryId]" routerLinkActive="current-location"
                     ariaCurrentWhenActive="page" (click)="menu.open = false">{{ category.label }}</a>
                </li>
              }
            </ul>
          }
          @case ('loading') { <p role="status">Loading categories.</p> }
          @case ('empty') { <p role="status">No categories are available.</p> }
          @default {
            <p role="status">{{ current.kind === 'malformed'
              ? 'Categories could not be loaded.' : 'Categories are temporarily unavailable.' }}</p>
            <button type="button" (click)="navigation.refresh()">Try categories again</button>
          }
        }
      </details>
    </nav>
  `,
  styles: `
    nav { display: flex; align-items: start; flex-wrap: wrap; gap: var(--store-space-compact); }
    a, summary { display: inline-block; padding: 0.5rem; color: var(--store-ink); }
    summary { display: list-item; cursor: pointer; }
    ul { margin: 0; padding-inline-start: 1rem; }
    li { overflow-wrap: anywhere; }
    p { margin: var(--store-space-compact) 0; }
  `,
})
export class StorefrontCategoryNavigationComponent {
  protected readonly navigation = inject(CategoryNavigationState);

  constructor() {
    this.navigation.ensureLoaded();
  }
}
