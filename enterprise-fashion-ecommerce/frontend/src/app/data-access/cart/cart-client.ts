import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Subscription } from 'rxjs';

export interface CartSubject { readonly productId: string; readonly variantId: string }
export interface CartItem { readonly subject: CartSubject; readonly quantity: number }
export interface CartSnapshot { readonly cartId: string; readonly revision: number; readonly items: readonly CartItem[] }
export type Action = 'ADD' | 'REPLACE' | 'REMOVE';
interface Intent extends CartSubject {
  readonly operationId: string; readonly revision: number; readonly action: Action; readonly quantity: number;
}
type Status = 'idle' | 'loading' | 'ready' | 'concealed' | 'error';
const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const reference = /^[A-Za-z0-9_-]{1,128}$/;
const correlation = /^[A-Za-z0-9._-]{1,128}$/;
const base = '/api/v1/cart';
const outcomes = ['COMMITTED', 'ABSENT', 'CONFLICT', 'INELIGIBLE', 'UNAVAILABLE', 'UNRESOLVED'];

function shape(value: unknown, keys: string[]): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
}
function matches(value: unknown, pattern: RegExp): value is string {
  return typeof value === 'string' && value === value.trim() && pattern.test(value);
}
function whole(value: unknown, min: number, max: number): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= min && value <= max;
}
function headersValid(headers: HttpHeaders, content = 'application/json'): boolean {
  const type = headers.getAll('Content-Type');
  const cache = headers.getAll('Cache-Control');
  const request = headers.getAll('X-Correlation-ID');
  return type?.length === 1 && !type[0].includes(',') && type[0].split(';')[0].trim() === content
    && cache?.length === 1 && cache[0] === 'no-store'
    && request?.length === 1 && matches(request[0], correlation);
}
export function validateCart(body: unknown): CartSnapshot | null {
  if (!shape(body, ['cartId', 'revision', 'items']) || !matches(body['cartId'], uuid)
      || !whole(body['revision'], 0, Number.MAX_SAFE_INTEGER)
      || !Array.isArray(body['items']) || body['items'].length > 20) return null;
  const items: CartItem[] = [];
  const seen = new Set<string>();
  for (const item of body['items'] as unknown[]) {
    if (!shape(item, ['subject', 'quantity']) || !whole(item['quantity'], 1, 99)) return null;
    const subject = item['subject'];
    if (!shape(subject, ['productId', 'variantId']) || !matches(subject['productId'], reference)
        || !matches(subject['variantId'], reference)) return null;
    const key = `${subject['productId']}/${subject['variantId']}`;
    if (seen.has(key)) return null;
    seen.add(key);
    items.push({subject: {productId: subject['productId'], variantId: subject['variantId']}, quantity: item['quantity']});
  }
  return {cartId: body['cartId'], revision: body['revision'], items};
}
function boundedJson(text: unknown, limit: number): { value: unknown; fields: number } | null {
  if (typeof text !== 'string' || text.length > limit) return null;
  // Count raw members before JSON.parse collapses duplicates. Each closed schema checks
  // that count against its known structure. Require canonical unsigned integer tokens.
  const tokens = /"(?:[^"\\]|\\.)*"|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?/g;
  const field = /\s*:/y;
  let fields = 0;
  for (const match of text.matchAll(tokens)) {
    const [token] = match;
    if (token.startsWith('"')) {
      field.lastIndex = match.index + token.length;
      if (field.test(text)) fields++;
    } else if (!/^\d+$/.test(token)) return null;
  }
  try {
    return {value: JSON.parse(text) as unknown, fields};
  } catch {
    return null;
  }
}

function parseSnapshot(text: string | null): CartSnapshot | null {
  const parsed = boundedJson(text, 32_768);
  const cart = parsed && validateCart(parsed.value);
  return cart && parsed.fields === 3 + 4 * cart.items.length ? cart : null;
}

function isConcealed(failure: unknown): boolean {
  if (!(failure instanceof HttpErrorResponse) || failure.status !== 404
      || !headersValid(failure.headers, 'application/problem+json')) return false;
  const parsed = boundedJson(failure.error, 4096);
  const problem = parsed?.value;
  return parsed?.fields === 4 && shape(problem, ['type', 'title', 'status', 'correlationId'])
    && problem['type'] === 'about:blank' && problem['title'] === 'Not Found'
    && problem['status'] === 404 && problem['correlationId'] === failure.headers.get('X-Correlation-ID');
}

function validIntent(value: unknown): value is Intent {
  return shape(value, ['operationId', 'revision', 'action', 'productId', 'variantId', 'quantity'])
      && matches(value['operationId'], uuid) && matches(value['productId'], reference)
      && matches(value['variantId'], reference) && whole(value['revision'], 0, Number.MAX_SAFE_INTEGER - 1)
      && (value['action'] === 'REMOVE' ? value['quantity'] === 0
        : (value['action'] === 'ADD' || value['action'] === 'REPLACE') && whole(value['quantity'], 1, 99));
}

/** Application-scoped mutation ownership intentionally outlives route components. */
@Injectable({providedIn: 'root'})
export class CartClient {
  private readonly http = inject(HttpClient);
  private readonly current = signal<CartSnapshot | null>(null);
  readonly snapshot = this.current.asReadonly();
  private readonly phase = signal<Status>('idle');
  readonly status = this.phase.asReadonly();
  private readonly feedback = signal('');
  readonly message = this.feedback.asReadonly();
  private readonly running = signal(false);
  readonly busy = this.running.asReadonly();
  private readonly pending = signal<Intent | null>(null);
  readonly uncertain = computed(() => this.current()?.cartId === this.pendingCartId ? this.pending() : null);
  private reads?: Subscription;
  private pendingCartId: string | null = null;
  private mayResubmit = false;

  refresh(): void {
    if (this.running()) return;
    this.reads?.unsubscribe();
    this.phase.set('loading');
    this.reads = this.http.get(base, {observe: 'response', responseType: 'text'}).subscribe({
      next: response => this.accept(response.status === 200 && headersValid(response.headers) ? parseSnapshot(response.body) : null),
      error: (failure: unknown) => {
        if (isConcealed(failure)) this.conceal();
        else this.accept(null);
      },
    });
  }

  connect(secret: string): void {
    if (this.running() || !/^[a-f0-9]{64}$/.test(secret)) return;
    this.reads?.unsubscribe();
    this.running.set(true);
    this.http.post(base + '/bootstrap', {secret}, {observe: 'response', responseType: 'text'}).subscribe({
      next: response => {
        this.running.set(false);
        this.accept(response.status === 200 && headersValid(response.headers) ? parseSnapshot(response.body) : null);
      },
      error: () => {
        this.running.set(false);
        this.feedback.set('Cart access could not be confirmed.');
        this.refresh();
      },
    });
  }

  mutate(action: Action, subject: CartSubject, quantity: number): void {
    const cart = this.current();
    if (!cart || this.phase() !== 'ready' || this.running() || this.pending()) return;
    const intent: Intent = { ...subject, action, quantity, revision: cart.revision, operationId: crypto.randomUUID() };
    if (!validIntent(intent)) {
      this.feedback.set('Enter a whole quantity from 1 to 99.');
      return;
    }
    this.pending.set(intent);
    this.pendingCartId = cart.cartId;
    this.mayResubmit = true;
    this.retain(cart.cartId, intent);
    this.submit(intent, false);
  }

  reconcile(): void {
    const intent = this.pending();
    if (this.phase() === 'ready' && this.current()?.cartId === this.pendingCartId && intent && !this.running()) this.submit(intent, true);
  }

  private submit(intent: Intent, reconcile: boolean): void {
    const ownerCartId = this.current()?.cartId;
    if (!ownerCartId) return;
    this.reads?.unsubscribe();
    this.running.set(true);
    this.feedback.set(reconcile ? 'Checking the original Cart operation…' : 'Saving Cart…');
    this.http.post(base + (reconcile ? '/reconcile' : '/operations'), {...intent, cartId: ownerCartId},
      {observe: 'response', responseType: 'text'}).subscribe({
      next: response => {
        this.running.set(false);
        const parsed = boundedJson(response.body, 4096);
        const body = parsed?.value;
        if (response.status !== 200 || !headersValid(response.headers) || parsed?.fields !== 3
            || !shape(body, ['cartId', 'operationId', 'outcome']) || body['cartId'] !== ownerCartId
            || body['operationId'] !== intent.operationId || typeof body['outcome'] !== 'string'
            || !outcomes.includes(body['outcome']) || body['outcome'] === 'UNRESOLVED'
            || body['outcome'] === 'UNAVAILABLE') {
          this.markUncertain();
          return;
        }
        const outcome = body['outcome'];
        if (outcome === 'ABSENT') {
          if (!reconcile) this.markUncertain();
          else if (this.mayResubmit) this.submit(intent, false);
          else {
            this.discardPending();
            this.feedback.set('No committed change was found. Review the current Cart before making a new change.');
            this.refresh();
          }
          return;
        }
        this.discardPending();
        this.feedback.set(outcome === 'COMMITTED' ? 'Cart change confirmed.'
          : outcome === 'CONFLICT' ? 'Cart changed or the item already exists. Review the current Cart.'
          : 'The selected item is no longer eligible.');
        this.refresh();
      },
      error: (failure: unknown) => {
        this.running.set(false);
        if (isConcealed(failure)) this.conceal();
        else {
          this.markUncertain();
          this.refresh();
        }
      },
    });
  }

  private markUncertain(): void {
    this.feedback.set('Cart change is unconfirmed. Check the original operation before trying again.');
  }

  private conceal(): void {
    this.discardPending();
    this.feedback.set('');
    this.current.set(null);
    this.phase.set('concealed');
  }

  private discardPending(): void {
    if (this.pendingCartId) this.retain(this.pendingCartId, null);
    this.pending.set(null);
    this.pendingCartId = null;
    this.mayResubmit = false;
  }

  private accept(cart: CartSnapshot | null): void {
    if (cart && this.pendingCartId !== cart.cartId) {
      if (this.pendingCartId) {
        this.discardPending();
        this.feedback.set('');
      }
      const restored = this.restore(cart.cartId);
      this.pendingCartId = restored ? cart.cartId : null;
      this.mayResubmit = false;
      this.pending.set(restored);
    }
    this.current.set(cart);
    this.phase.set(cart ? 'ready' : 'error');
    if (cart && this.pending()) this.markUncertain();
  }

  private restore(cartId: string): Intent | null {
    try {
      const parsed = boundedJson(sessionStorage.getItem('cart-operation:' + cartId), 4096);
      const value = parsed?.value;
      return parsed?.fields === 8 && shape(value, ['cartId', 'intent']) && value['cartId'] === cartId
        && validIntent(value['intent']) ? value['intent'] : null;
    } catch {
      return null;
    }
  }

  private retain(cartId: string, intent: Intent | null): void {
    try {
      const key = 'cart-operation:' + cartId;
      if (intent) sessionStorage.setItem(key, JSON.stringify({cartId, intent}));
      else sessionStorage.removeItem(key);
    } catch {
      // Reconciliation remains available within the current page lifetime.
    }
  }
}
