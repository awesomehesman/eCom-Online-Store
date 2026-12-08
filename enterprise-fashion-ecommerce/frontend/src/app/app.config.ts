import { ApplicationConfig } from '@angular/core';
import { provideRouter } from '@angular/router';
import { searchProviders, storefrontHttp } from './storefront/search-composition';
import { routes } from './app.routes';

export const appConfig: ApplicationConfig = { providers: [storefrontHttp, ...searchProviders, provideRouter(routes)] };
