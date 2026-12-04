import { provideHttpClient, withFetch } from '@angular/common/http';
import { Routes } from '@angular/router';
import { ProductSearchClient } from '../data-access/search/product-search-client';

export const searchEntry = '/search';
export const searchRoutes: Routes = [{
  path: 'search',
  title: 'Search products',
  providers: [provideHttpClient(withFetch()), ProductSearchClient],
  loadComponent: () => import('./features/search/storefront-search.component')
    .then(module => module.StorefrontSearchComponent),
}];
