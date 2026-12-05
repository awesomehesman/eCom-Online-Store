import { Routes } from '@angular/router';
import { searchRoutes } from './storefront/search-composition';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'Storefront',
    loadComponent: () => import('./storefront/features/catalogue/pages/catalogue-page/catalogue-page.component')
      .then(m => m.CataloguePageComponent),
  },
  {
    path: 'products/:productId',
    title: 'Product details',
    loadComponent: () => import('./storefront/features/catalogue/pages/product-detail/product-detail.component')
      .then(m => m.ProductDetailComponent),
  },
  {
    path: 'cart',
    title: 'Cart',
    loadComponent: () => import('./storefront/features/cart/cart-page.component').then(m => m.CartPageComponent),
  },
  {
    path: 'checkout',
    title: 'Controlled Checkout',
    loadComponent: () => import('./storefront/features/checkout/checkout-page.component')
      .then(m => m.CheckoutPageComponent),
  },
  ...searchRoutes,
  {
    path: '**',
    title: 'Page not available',
    loadComponent: () => import('./pages/not-found/page-not-found.component').then(m => m.PageNotFound),
  },
];
