import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { catchError, map, of } from 'rxjs';

const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const reference = /^[A-Za-z0-9_-]{1,128}$/;
const scope = ['INITIATED', 'ACKNOWLEDGEMENT_REQUIRED', 'RESERVING', 'READY', 'RECOVERY_REQUIRED', 'CANCELLED', 'INVALIDATED'] as const;
const reasons = ['CUSTOMER_CANCELLED', 'CART_CHANGED', 'PRICE_CHANGED', 'PRODUCT_INELIGIBLE', 'PRODUCT_CHANGED',
  'RESERVATION_ENDED', 'EVIDENCE_UNAVAILABLE', 'ALLOCATION_FAILED'] as const;
type Reason = typeof reasons[number];
type Status = typeof scope[number];
export interface Line {
  readonly productId: string;
  readonly variantId: string;
  readonly quantity: number;
  readonly basePrice: string | null;
}
export interface Attempt {
  readonly id: string;
  readonly initiationId: string;
  readonly cartRevision: number;
  readonly revision: number;
  readonly reason: Reason | null;
  readonly status: Status;
  readonly quote: string | null;
  readonly lines: readonly Line[];
}
export type Command =
  | {action: 'OBSERVE'; cartId: string; checkoutId?: string; initiationId?: string}
  | {action: 'INITIATE'; cartId: string; operationId: string; revision: number}
  | {action: 'ACKNOWLEDGE'; cartId: string; checkoutId: string; initiationId: string; revision: number; quote: string}
  | {action: 'CANCEL'; cartId: string; checkoutId: string; initiationId: string; revision: number};

function record(value: unknown, keys: string[]): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
    && Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
}

function token(value: unknown, pattern: RegExp): value is string {
  return typeof value === 'string' && value === value.trim() && pattern.test(value);
}

export function parseCheckoutResponse(text: string | null, command: Command): Attempt | null | undefined {
  if (!text || text.length > 32_768) return undefined;
  const tokens = /"(?:[^"\\]|\\.)*"|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?/g;
  const colon = /\s*:/y;
  let members = 0;
  for (const match of text.matchAll(tokens)) {
    if (!match[0].startsWith('"')) {
      if (!/^\d+$/.test(match[0])) return undefined;
      continue;
    }
    colon.lastIndex = match.index + match[0].length;
    if (colon.test(text)) members++;
  }
  try {
    const data: unknown = JSON.parse(text);
    if (!record(data, ['cartId', 'action', 'requestRevision', 'requestQuote', 'attempt'])
        || data['cartId'] !== command.cartId || data['action'] !== command.action
        || data['requestRevision'] !== ('revision' in command ? command.revision : null)
        || data['requestQuote'] !== (command.action === 'ACKNOWLEDGE' ? command.quote : null)) return undefined;
    const attempt = data['attempt'];
    if (attempt === null) return members === 5 && command.action === 'OBSERVE' && !command.checkoutId ? null : undefined;
    if (!record(attempt, ['id', 'initiationId', 'cartRevision', 'revision', 'status', 'reason', 'quote', 'lines']) || !token(attempt['id'], uuid)
        || !token(attempt['initiationId'], uuid)
        || (command.action === 'INITIATE' && attempt['initiationId'] !== command.operationId)
        || ('checkoutId' in command && command.checkoutId !== undefined && attempt['id'] !== command.checkoutId)
        || ('initiationId' in command && command.initiationId !== undefined && attempt['initiationId'] !== command.initiationId)
        || typeof attempt['cartRevision'] !== 'number' || !Number.isSafeInteger(attempt['cartRevision'])
        || attempt['cartRevision'] < 0
        || typeof attempt['revision'] !== 'number' || !Number.isSafeInteger(attempt['revision'])
        || ((command.action === 'ACKNOWLEDGE' || command.action === 'CANCEL') && attempt['revision'] <= command.revision)
        || attempt['revision'] < 0 || !scope.includes(attempt['status'] as Status)
        || !Array.isArray(attempt['lines']) || !attempt['lines'].length || attempt['lines'].length > 20
        || members !== 13 + 4 * attempt['lines'].length) return undefined;
    const visible = attempt['status'] === 'READY' || attempt['status'] === 'ACKNOWLEDGEMENT_REQUIRED';
    const status = attempt['status'] as Status;
    const reason = attempt['reason'];
    if ((visible || status === 'RESERVING') ? !token(attempt['quote'], uuid) : attempt['quote'] !== null) return undefined;
    if (reason !== null && !reasons.includes(reason as Reason)) return undefined;
    if (status === 'CANCELLED' && reason !== 'CUSTOMER_CANCELLED'
        || status === 'INVALIDATED' && (reason === null || reason === 'CUSTOMER_CANCELLED')
        || status === 'RECOVERY_REQUIRED' && reason === null
        || ['INITIATED', 'READY', 'RESERVING'].includes(status) && reason !== null
        || status === 'ACKNOWLEDGEMENT_REQUIRED' && reason !== null
          && reason !== 'PRICE_CHANGED' && reason !== 'PRODUCT_CHANGED') return undefined;

    if (command.action === 'INITIATE' && (status !== 'INITIATED' || attempt['revision'] !== 0
        || attempt['cartRevision'] !== command.revision)
        || command.action !== 'INITIATE' && status === 'INITIATED'
        || command.action === 'ACKNOWLEDGE' &&
          (status === 'READY' || status === 'RESERVING' ? attempt['quote'] !== command.quote
            : !['INVALIDATED', 'RECOVERY_REQUIRED'].includes(status) || reason === 'CUSTOMER_CANCELLED')
        || command.action === 'CANCEL' &&
          ((status !== 'CANCELLED' && status !== 'RECOVERY_REQUIRED') || reason !== 'CUSTOMER_CANCELLED')) return undefined;
    const subjects = new Set<string>();
    for (const line of attempt['lines'] as unknown[]) {
      if (!record(line, ['productId', 'variantId', 'quantity', 'basePrice'])
          || !token(line['productId'], reference) || !token(line['variantId'], reference)
          || typeof line['quantity'] !== 'number' || !Number.isInteger(line['quantity'])
          || line['quantity'] < 1 || line['quantity'] > 99
          || (visible ? !token(line['basePrice'], /^(?:0|[1-9]\d{0,127})(?:\.\d{1,128})?$/)
            || !/[1-9]/.test(line['basePrice']) : line['basePrice'] !== null)) return undefined;
      const key = line['productId'] + '/' + line['variantId'];
      if (subjects.has(key)) return undefined;
      subjects.add(key);
    }
    return attempt as unknown as Attempt;
  } catch {
    return undefined;
  }
}

export function checkoutHeadersValid(headers: HttpHeaders): boolean {
  const content = headers.getAll('Content-Type');
  const cache = headers.getAll('Cache-Control');
  const correlation = headers.getAll('X-Correlation-ID');
  return content?.length === 1 && !content[0].includes(',') && content[0].split(';')[0].trim() === 'application/json'
    && cache?.length === 1 && cache[0] === 'no-store'
    && correlation?.length === 1 && token(correlation[0], /^[A-Za-z0-9._-]{1,128}$/);
}

@Injectable({providedIn: 'root'})
export class CheckoutClient {
  private readonly http = inject(HttpClient);

  execute(command: Command) {
    return this.http.post('/api/v1/checkout', command, {observe: 'response', responseType: 'text'}).pipe(
      map(response => response.status === 200 && checkoutHeadersValid(response.headers)
        ? parseCheckoutResponse(response.body, command) : undefined),
      catchError(() => of(undefined)),
    );
  }
}
