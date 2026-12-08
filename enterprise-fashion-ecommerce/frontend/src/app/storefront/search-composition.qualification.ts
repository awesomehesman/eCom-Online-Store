import { provideHttpClient, withFetch } from '@angular/common/http';
import { Routes } from '@angular/router';
import { ProductSearchClient } from '../data-access/search/product-search-client';

import { CategoryNavigationState } from '../data-access/search/category-navigation-state';
import { StorefrontCategoryNavigationComponent } from './features/category/storefront-category-navigation.component';

export const categoryNavigationComponent = StorefrontCategoryNavigationComponent;
export const storefrontHttp = provideHttpClient(withFetch());
export const searchProviders = [ProductSearchClient, CategoryNavigationState];

export const searchEntry = '/search';
export const searchRoutes: Routes = [{
  path: 'search',
  title: 'Search products',
  loadComponent: () => import('./features/search/storefront-search.component')
    .then(module => module.StorefrontSearchComponent),
}, {
  path: 'categories/:categoryId',
  title: 'Browse category',
  loadComponent: () => import('./features/category/category-browse.component')
    .then(module => module.CategoryBrowseComponent),
}];
