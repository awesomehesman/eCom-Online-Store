import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { catchError, map, of } from 'rxjs';
import { checkoutHeadersValid } from '../checkout/checkout-client';

const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const digest = /^[a-f0-9]{64}$/;
const payable = /^(?:0|[1-9][0-9]{0,9})\.[0-9]{2}$/;

type Scope = {cartId: string; checkoutId: string};
export type PurchaseCommand = Scope & (
  | {action: 'REVIEW'; revision: number}
  | {action: 'SUBMIT'; operationId: string; revision: number; acknowledgement: string}
  | {action: 'OBSERVE'; operationId: string}
);
export type PurchaseReview = {evidence: string; amount: string; currency: 'ZAR'};
type Outcome = 'CONFIRMED' | 'DECLINED' | 'FAILED' | 'PENDING' | 'UNCERTAIN';
export type PurchaseOutcome = {outcome: Outcome; orderId: string | null; amount: string; currency: 'ZAR'};
type Result = {review: PurchaseReview} | {result: PurchaseOutcome};

function fields(value: unknown, keys: string[]): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
}

function token(value: unknown, pattern: RegExp): value is string {
  return typeof value === 'string' && value === value.trim() && pattern.test(value);
}

export function parsePurchaseResponse(text: string | null, command: PurchaseCommand): Result | undefined {
  if (!text || text.length > 4096) return undefined;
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
    const envelope: unknown = JSON.parse(text);
    if (!fields(envelope, ['action', 'cartId', 'checkoutId', 'operationId', 'revision', 'acknowledgement', 'review', 'result'])
        || envelope['action'] !== command.action || envelope['cartId'] !== command.cartId
        || envelope['checkoutId'] !== command.checkoutId
        || envelope['operationId'] !== ('operationId' in command ? command.operationId : null)
        || envelope['revision'] !== ('revision' in command ? command.revision : null)
        || envelope['acknowledgement'] !== (command.action === 'SUBMIT' ? command.acknowledgement : null)) return undefined;
    const review = envelope['review'];
    const result = envelope['result'];
    if (command.action === 'REVIEW') {
      if (members !== 11 || result !== null || !fields(review, ['evidence', 'amount', 'currency'])
          || !token(review['evidence'], digest) || !isAmount(review['amount'], review['currency'])) return undefined;
      return {review: review as PurchaseReview};
    }
    if (members !== 12 || review !== null || !fields(result, ['outcome', 'orderId', 'amount', 'currency'])
        || !['CONFIRMED', 'DECLINED', 'FAILED', 'PENDING', 'UNCERTAIN'].includes(result['outcome'] as string)
        || !isAmount(result['amount'], result['currency'])
        || (result['outcome'] === 'CONFIRMED' ? !token(result['orderId'], uuid) : result['orderId'] !== null)) return undefined;
    return {result: result as PurchaseOutcome};
  } catch {
    return undefined;
  }
}

function isAmount(amount: unknown, currency: unknown): boolean {
  return currency === 'ZAR' && token(amount, payable) && amount !== '0.00';
}

@Injectable({providedIn: 'root'})
export class PaymentClient {
  private readonly http = inject(HttpClient);
  execute(command: PurchaseCommand) {
    return this.http.post('/api/v1/purchase', command, {observe: 'response', responseType: 'text'}).pipe(
      map(response => response.status === 200 && checkoutHeadersValid(response.headers)
        ? parsePurchaseResponse(response.body, command) : undefined),
      catchError(() => of(undefined)),
    );
  }
}
