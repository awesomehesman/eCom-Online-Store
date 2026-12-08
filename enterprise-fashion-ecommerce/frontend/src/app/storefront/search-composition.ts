import { provideHttpClient } from '@angular/common/http';
import type { Type, Provider, EnvironmentProviders } from '@angular/core';
import { Routes } from '@angular/router';

export const searchEntry: string | null = null;
export const searchRoutes: Routes = [];

export const categoryNavigationComponent: Type<unknown> | null = null;
export const searchProviders: (Provider | EnvironmentProviders)[] = [];
export const storefrontHttp = provideHttpClient();
