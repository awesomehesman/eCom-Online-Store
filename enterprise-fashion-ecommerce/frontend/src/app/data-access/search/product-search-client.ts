import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, of } from 'rxjs';

export const productSearchSizes = {
  Apparel: ['Apparel:XS', 'Apparel:S', 'Apparel:M', 'Apparel:L', 'Apparel:XL', 'Apparel:XXL', 'Apparel:XXXL'],
  Footwear: [
    'Footwear:UK:3', 'Footwear:UK:3.5', 'Footwear:UK:4', 'Footwear:UK:4.5',
    'Footwear:UK:5', 'Footwear:UK:5.5', 'Footwear:UK:6', 'Footwear:UK:6.5',
    'Footwear:UK:7', 'Footwear:UK:7.5', 'Footwear:UK:8', 'Footwear:UK:8.5',
    'Footwear:UK:9', 'Footwear:UK:9.5', 'Footwear:UK:10', 'Footwear:UK:10.5',
    'Footwear:UK:11', 'Footwear:UK:11.5', 'Footwear:UK:12', 'Footwear:UK:12.5', 'Footwear:UK:13',
  ],
  Accessories: ['Accessories:ONE_SIZE'],
} as const;
export type SearchFamily = keyof typeof productSearchSizes;
export type SearchSize = (typeof productSearchSizes)[SearchFamily][number];
export type SearchColour = 'BLACK';
export type SearchSort = 'product-id-asc' | 'name-asc';
export type SearchCurrency = 'ZAR';

/**
 * Price bounds for search filtering. Values are exact decimal strings preserving
 * full precision without floating-point conversion.
 */
export interface PriceBounds {
  readonly minPrice?: string;
  readonly maxPrice?: string;
  readonly currency: SearchCurrency;
}

export interface ProductSearchCriteria {
  readonly query?: string;
  readonly size?: SearchSize;
  readonly colour?: SearchColour;
  readonly sort?: SearchSort;
  readonly minPrice?: string;
  readonly maxPrice?: string;
}

/**
 * Exact decimal validation pattern per approved lexical rules:
 * - Maximum 30 integral digits
 * - Maximum 30 fractional digits
 * - Maximum 61 ASCII bytes
 * - No unnecessary leading zeros (except for 0 itself or 0.xxx)
 * - No negative values
 * - No explicit positive signs
 * - No exponent notation
 * - No whitespace
 * - No Unicode digits
 * - Strict end-of-input (negative lookahead rejects any trailing content)
 */
const pricePattern = /^(?:0|[1-9][0-9]{0,29})(?:\.[0-9]{1,30})?(?![\s\S])/;

/** Validates a price string against the approved lexical rules. */
export function validatePriceInput(value: string): boolean {
  if (value === '') return true; // Empty means absent bound
  if (value.length > 61 || new TextEncoder().encode(value).length > 61) return false;
  return pricePattern.test(value);
}

/**
 * Canonicalizes equivalent decimal values by removing trailing zeros after the decimal point.
 * For example: "25.00" becomes "25", "25.10" becomes "25.1"
 * Preserves significant fractional precision: "25.00000000000000000001" remains unchanged.
 * Returns null if the input is invalid.
 */
export function canonicalizePriceInput(value: string): string | null {
  if (value === '') return null;
  if (!validatePriceInput(value)) return null;
  // Handle pure integer case
  if (!value.includes('.')) return value;
  // Remove trailing zeros from fractional part
  let result = value.replace(/\.?0+$/, '');
  // If we stripped everything after the decimal, return the integer part
  if (result === '' || result.endsWith('.')) result = result.replace(/\.$/, '');
  return result || '0';
}

/**
 * Compares two decimal strings exactly without floating-point conversion.
 * Returns: -1 if a < b, 0 if a == b, 1 if a > b
 * Both values must be valid canonical decimal strings.
 */
export function compareDecimalStrings(a: string, b: string): -1 | 0 | 1 {
  // Normalize to same form by splitting on decimal point
  const [aInt, aFrac = ''] = a.split('.');
  const [bInt, bFrac = ''] = b.split('.');

  // Compare integer parts by length first (longer means larger for positive numbers)
  if (aInt.length !== bInt.length) return aInt.length > bInt.length ? 1 : -1;

  // Same length, compare lexicographically (works for numeric strings)
  if (aInt !== bInt) return aInt > bInt ? 1 : -1;

  // Integer parts equal, compare fractional parts
  // Pad to same length for comparison
  const maxFracLen = Math.max(aFrac.length, bFrac.length);
  const aPadded = aFrac.padEnd(maxFracLen, '0');
  const bPadded = bFrac.padEnd(maxFracLen, '0');

  if (aPadded === bPadded) return 0;
  return aPadded > bPadded ? 1 : -1;
}

/**
 * Validates that minPrice <= maxPrice using exact decimal comparison.
 * Returns true if bounds are valid (min <= max or either is absent).
 */
export function validatePriceBounds(minPrice: string | undefined, maxPrice: string | undefined): boolean {
  if (minPrice === undefined || maxPrice === undefined) return true;
  if (minPrice === '' || maxPrice === '') return true;
  const minCanonical = canonicalizePriceInput(minPrice);
  const maxCanonical = canonicalizePriceInput(maxPrice);
  if (minCanonical === null || maxCanonical === null) return false;
  return compareDecimalStrings(minCanonical, maxCanonical) <= 0;
}

export interface ProductSearchRequest extends ProductSearchCriteria {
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

function readPage(text: unknown, pageSize: number, sort: SearchSort | undefined): SearchObservation {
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
  const ids = new Set<string>();
  for (const item of value['items'] as unknown[]) {
    if (!shape(item, ['productId', 'name']) || !matches(item['productId'], productId) || typeof item['name'] !== 'string'
        || ids.has(item['productId'])
        || (sort !== 'name-asc' && items.length > 0 && item['productId'] <= items[items.length - 1].productId)) {
      return { kind: 'error' };
    }
    ids.add(item['productId']);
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
    const params: Record<string, string> = {};
    if (request.query !== undefined) params['q'] = request.query;
    if (request.size !== undefined) params['size'] = request.size;
    if (request.colour !== undefined) params['colour'] = request.colour;
    if (request.sort !== undefined) params['sort'] = request.sort;
    // Price bounds: include currency exactly once when either bound is present
    const hasPrice = request.minPrice !== undefined || request.maxPrice !== undefined;
    if (hasPrice) {
      if (request.minPrice !== undefined) params['minPrice'] = request.minPrice;
      if (request.maxPrice !== undefined) params['maxPrice'] = request.maxPrice;
      params['currency'] = 'ZAR';
    }
    params['pageSize'] = String(request.pageSize);
    if (request.cursor !== null) params['cursor'] = request.cursor;
    return this.http.get('/api/v1/search/products', {
      params, observe: 'response', responseType: 'text', credentials: 'omit', cache: 'no-store',
      headers: { Accept: 'application/json, application/problem+json', 'Cache-Control': 'no-store' },
    }).pipe(
      map(response => response.status === 200 && safeHeaders(response.headers, 'application/json')
        ? readPage(response.body, request.pageSize, request.sort) : { kind: 'error' as const }),
      catchError((error: unknown) => of(readProblem(error))),
    );
  }
}
