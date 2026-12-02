import { HttpClient, HttpErrorResponse, HttpHeaders, HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, of } from 'rxjs';

import { CommercialDetail, validateCommercialDetail } from './commercial-contract';
import { CatalogueProduct, ValidatedCataloguePage, validateCataloguePage, validateCatalogueProduct } from './catalogue-contract';

export type CatalogueFailure = 'network' | 'server' | 'invalid-response';
export type CatalogueObservation =
  | { readonly kind: 'page'; readonly page: ValidatedCataloguePage }
  | { readonly kind: 'unavailable' }
  | { readonly kind: 'error'; readonly failure: CatalogueFailure };

const correlation = /^[A-Za-z0-9._-]{1,128}$/;
export type ProductObservation =
  | { readonly kind: 'product'; readonly product: CatalogueProduct }
  | { readonly kind: 'not-found' | 'unavailable' }
  | { readonly kind: 'error'; readonly failure: CatalogueFailure };

export type CommercialObservation =
  | { readonly kind: 'commercial'; readonly detail: CommercialDetail }
  | { readonly kind: 'concealed' | 'unavailable' }
  | { readonly kind: 'error'; readonly failure: CatalogueFailure };

function validHeaders(headers: HttpHeaders): boolean {
  return headers.get('Content-Type')?.split(';')[0].trim().toLowerCase() === 'application/json'
    && headers.get('Cache-Control')?.trim().toLowerCase() === 'no-store'
    && correlation.test(headers.get('X-Correlation-ID') ?? '');
}

function validProblem(failure: HttpErrorResponse, status: number, title: string): boolean {
  const body = failure.error as unknown;
  const headerCorrelation = failure.headers.get('X-Correlation-ID');
  return failure.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase() === 'application/problem+json'
    && failure.headers.get('Cache-Control')?.trim().toLowerCase() === 'no-store'
    && correlation.test(headerCorrelation ?? '')
    && body !== null && typeof body === 'object' && !Array.isArray(body)
    && Reflect.ownKeys(body).length === 4
    && (body as Record<string, unknown>)['type'] === 'about:blank'
    && (body as Record<string, unknown>)['title'] === title
    && (body as Record<string, unknown>)['status'] === status
    && (body as Record<string, unknown>)['correlationId'] === headerCorrelation;
}

/** Anonymous, read-only client. A valid response remains presentation data, never visibility authority. */
@Injectable({ providedIn: 'root' })
export class CatalogueApiClient {
  private readonly http = inject(HttpClient);

  loadProduct(productId: string): Observable<ProductObservation> {
    if (!/^[A-Za-z0-9_-]{1,128}$/.test(productId) || /\s/.test(productId)) {
      return of({ kind: 'error', failure: 'invalid-response' });
    }
    return this.http.get<unknown>(`/api/v1/products/${productId}`, {
      observe: 'response', headers: { Accept: 'application/json', 'Cache-Control': 'no-store' },
    }).pipe(
      map((response): ProductObservation => {
        const product = response.status === 200 && validHeaders(response.headers)
          ? validateCatalogueProduct(response.body) : null;
        return product?.productId === productId
          ? { kind: 'product', product } : { kind: 'error', failure: 'invalid-response' };
      }),
      catchError((failure: unknown): Observable<ProductObservation> => {
        if (failure instanceof HttpErrorResponse) {
          if (failure.status === 404 || failure.status === 503) {
            const absent = failure.status === 404;
            return of(validProblem(failure, failure.status, absent ? 'Not Found' : 'Service Unavailable')
              ? { kind: absent ? 'not-found' : 'unavailable' }
              : { kind: 'error', failure: 'invalid-response' });
          }
          if (failure.status === 0) return of({ kind: 'error', failure: 'network' });
          if (failure.status === 200) return of({ kind: 'error', failure: 'invalid-response' });
        }
        return of({ kind: 'error', failure: 'server' });
      }),
    );
  }

  loadCommercial(productId: string, variantId: string): Observable<CommercialObservation> {
    if (![productId, variantId].every(id => /^[A-Za-z0-9_-]{1,128}$/.test(id) && !/\s/.test(id))) {
      return of({ kind: 'error', failure: 'invalid-response' });
    }
    const endpoint = `/api/v1/products/${encodeURIComponent(productId)}/variants/${encodeURIComponent(variantId)}/commercial-detail`;
    return this.http.get(endpoint, {
      observe: 'response', responseType: 'text', headers: { Accept: 'application/json', 'Cache-Control': 'no-store' },
    }).pipe(
      map((response): CommercialObservation => {
        const detail = response.status === 200 && validHeaders(response.headers)
          ? validateCommercialDetail(response.body, productId, variantId) : null;
        return detail ? { kind: 'commercial', detail } : { kind: 'error', failure: 'invalid-response' };
      }),
      catchError((failure: unknown): Observable<CommercialObservation> => {
        if (!(failure instanceof HttpErrorResponse)) return of({ kind: 'error', failure: 'server' });
        if (failure.status === 0) return of({ kind: 'error', failure: 'network' });
        if (failure.status === 404 || failure.status === 503) {
          const absent = failure.status === 404;
          let problem: unknown;
          try {
            if (typeof failure.error === 'string' && failure.error.length <= 4096) problem = JSON.parse(failure.error);
          } catch {
            return of({ kind: 'error', failure: 'invalid-response' });
          }
          const parsed = new HttpErrorResponse({ error: problem, headers: failure.headers });
          return of(validProblem(parsed, failure.status, absent ? 'Not Found' : 'Service Unavailable')
            ? { kind: absent ? 'concealed' : 'unavailable' }
            : { kind: 'error', failure: 'invalid-response' });
        }
        return of({ kind: 'error', failure: 'server' });
      }),
    );
  }

  loadPage(pageSize = 20, cursor: string | null = null): Observable<CatalogueObservation> {
    if (!Number.isInteger(pageSize) || pageSize < 1 || pageSize > 100
      || (cursor !== null && !/^[A-Za-z0-9_-]{1,2048}$/.test(cursor))) {
      return of({ kind: 'error', failure: 'invalid-response' });
    }
    const params: Record<string, string> = { limit: String(pageSize) };
    if (cursor !== null) params['cursor'] = cursor;
    return this.http.get<unknown>('/api/v1/products', {
      observe: 'response', responseType: 'json', params,
      headers: { Accept: 'application/json', 'Cache-Control': 'no-store' },
    }).pipe(
      map((response: HttpResponse<unknown>): CatalogueObservation => {
        const page = response.status === 200 && validHeaders(response.headers) ? validateCataloguePage(response.body) : null;
        return page !== null && page.pageSize === pageSize
          ? { kind: 'page', page }
          : { kind: 'error', failure: 'invalid-response' };
      }),
      catchError((failure: unknown): Observable<CatalogueObservation> => {
        if (failure instanceof HttpErrorResponse) {
          if (failure.status === 503) return of(validProblem(failure, 503, 'Service Unavailable')
            ? { kind: 'unavailable' }
            : { kind: 'error', failure: 'invalid-response' });
          if (failure.status === 0) return of({ kind: 'error', failure: 'network' });
          if (failure.status === 200) return of({ kind: 'error', failure: 'invalid-response' });
        }
        return of({ kind: 'error', failure: 'server' });
      }),
    );
  }
}
