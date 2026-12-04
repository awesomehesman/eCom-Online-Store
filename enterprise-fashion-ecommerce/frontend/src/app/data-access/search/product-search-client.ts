import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, of } from 'rxjs';

export interface ProductSearchRequest {
  readonly query: string;
  readonly pageSize: number;
  readonly cursor: string | null;
}

export interface SearchMatch {
  readonly productId: string;
  readonly name: string;
}

export interface SearchPage {
  readonly items: readonly SearchMatch[];
  readonly nextCursor: string | null;
}

const problems = {
  400: ['INVALID_SEARCH_REQUEST', 'invalid'],
  409: ['SEARCH_RESTART_REQUIRED', 'restart'],
  429: ['SEARCH_THROTTLED', 'throttled'],
  500: ['SEARCH_ERROR', 'error'],
  503: ['SEARCH_UNAVAILABLE', 'unavailable'],
} as const;

export type SearchObservation = { readonly kind: 'page'; readonly page: SearchPage }
  | { readonly kind: (typeof problems)[keyof typeof problems][1] };
const productId = /^[A-Za-z0-9_-]{1,128}$/;
const cursorShape = /^[A-Za-z0-9_-]{1,512}$/;
const correlation = /^[A-Za-z0-9._-]{1,128}$/;

function shape(value: unknown, keys: readonly string[]): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
}

function matches(value: unknown, pattern: RegExp): value is string {
  return typeof value === 'string' && value.trim() === value && pattern.test(value);
}

function safeHeaders(headers: HttpHeaders, content: string): boolean {
  const type = headers.getAll('Content-Type');
  const cache = headers.getAll('Cache-Control');
  const request = headers.getAll('X-Correlation-ID');
  return type?.length === 1 && !type[0].includes(',') && type[0].split(';')[0].trim() === content
    && cache?.length === 1 && cache[0] === 'no-store'
    && request?.length === 1 && matches(request[0], correlation);
}

function readJson(text: unknown, limit: number): { value: unknown; fields: number } | null {
  if (typeof text !== 'string' || text.length > limit || new TextEncoder().encode(text).length > limit) return null;
  try {
    const value: unknown = JSON.parse(text);
    // Closed schemas below know the exact member count, including nested match records.
    // Count before JSON.parse's duplicate collapse can conceal a duplicate or an escaped alias.
    const fields = [...text.matchAll(/"(?:[^"\\]|\\.)*"\s*:?/g)]
      .filter(match => match[0].endsWith(':')).length;
    return { value, fields };
  } catch {
    return null;
  }
}

function readPage(text: unknown, pageSize: number): SearchObservation {
  const parsed = readJson(text, 65_536);
  const value = parsed?.value;
  if (!shape(value, ['items', 'pageSize', 'nextCursor', 'source', 'coverage', 'currentness'])
      || value['pageSize'] !== pageSize || value['source'] !== 'PRODUCT' || value['coverage'] !== 'COMPLETE'
      || value['currentness'] !== 'REVALIDATED_FOR_RESPONSE' || !Array.isArray(value['items'])
      || value['items'].length > pageSize || parsed?.fields !== 6 + 2 * value['items'].length) {
    return { kind: 'error' };
  }

  const nextCursor = value['nextCursor'];
  if (nextCursor !== null && (!matches(nextCursor, cursorShape) || value['items'].length !== pageSize)) {
    return { kind: 'error' };
  }
  const items: SearchMatch[] = [];
  for (const item of value['items'] as unknown[]) {
    if (!shape(item, ['productId', 'name']) || !matches(item['productId'], productId) || typeof item['name'] !== 'string'
        || (items.length > 0 && item['productId'] <= items[items.length - 1].productId)) {
      return { kind: 'error' };
    }
    items.push({ productId: item['productId'], name: item['name'] });
  }
  return { kind: 'page', page: { items, nextCursor } };
}

function readProblem(error: unknown): SearchObservation {
  if (!(error instanceof HttpErrorResponse)) return { kind: 'error' };
  const problem = problems[error.status as keyof typeof problems];
  const parsed = readJson(error.error, 4096);
  const value = parsed?.value;
  if (!problem || !safeHeaders(error.headers, 'application/problem+json') || parsed?.fields !== 5
      || !shape(value, ['type', 'title', 'status', 'code', 'correlationId'])
      || value['type'] !== 'about:blank' || typeof value['title'] !== 'string' || value['status'] !== error.status
      || value['code'] !== problem[0] || value['correlationId'] !== error.headers.get('X-Correlation-ID')) {
    return { kind: 'error' };
  }
  return { kind: problem[1] };
}

/** Anonymous Search boundary. Observations are presentation evidence only. */
@Injectable()
export class ProductSearchClient {
  private readonly http = inject(HttpClient);

  search(request: ProductSearchRequest): Observable<SearchObservation> {
    const params: Record<string, string> = { q: request.query, pageSize: String(request.pageSize) };
    if (request.cursor !== null) params['cursor'] = request.cursor;
    return this.http.get('/api/v1/search/products', {
      params, observe: 'response', responseType: 'text', credentials: 'omit', cache: 'no-store',
      headers: { Accept: 'application/json, application/problem+json', 'Cache-Control': 'no-store' },
    }).pipe(
      map(response => response.status === 200 && safeHeaders(response.headers, 'application/json')
        ? readPage(response.body, request.pageSize) : { kind: 'error' as const }),
      catchError((error: unknown) => of(readProblem(error))),
    );
  }
}
