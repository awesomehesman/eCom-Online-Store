import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { CartClient } from '../../../data-access/cart/cart-client';
import { CheckoutClient, Attempt, Command } from '../../../data-access/checkout/checkout-client';
import { PaymentClient, PurchaseCommand, PurchaseOutcome, PurchaseReview } from '../../../data-access/payment/payment-client';
import { formatZarBasePrice } from '../../../data-access/catalogue/commercial-contract';

@Component({
  standalone: true,
  imports: [RouterLink],
  templateUrl: './checkout-page.component.html',
  styleUrl: './checkout-page.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CheckoutPageComponent {
  protected readonly cart = inject(CartClient);
  private readonly client = inject(CheckoutClient);
  private readonly payment = inject(PaymentClient);
  protected readonly purchaseBusy = signal(false);
  private readonly review = signal<{cartId: string; checkoutId: string; revision: number; commercial: PurchaseReview} | null>(null);
  private readonly purchase = signal<{cartId: string; checkoutId: string; operationId: string} | null>(null);
  private readonly purchaseResult = signal<PurchaseOutcome | null>(null);
  protected readonly currentPurchase = computed(() => {
    const purchase = this.purchase();
    return this.cart.status() === 'ready' && this.cart.snapshot()?.cartId === purchase?.cartId ? purchase : null;
  });
  protected readonly purchaseOffer = computed(() => {
    const review = this.review();
    const attempt = this.attempt();
    return review && !this.currentPurchase() && attempt?.status === 'READY' && review.checkoutId === attempt.id
      && review.revision === attempt.revision && review.cartId === this.cart.snapshot()?.cartId ? review : null;
  });
  protected readonly outcome = computed(() => this.currentPurchase() ? this.purchaseResult() : null);
  private readonly destruction = inject(DestroyRef);
  private readonly observed = signal<{cartId: string; attempt: Attempt | null} | null>(null);
  protected readonly attempt = computed(() => {
    const observed = this.observed();
    return this.cart.status() === 'ready' && observed?.cartId === this.cart.snapshot()?.cartId
      && (observed?.attempt?.status !== 'READY' || observed.attempt.cartRevision === this.cart.snapshot()?.revision)
      ? observed?.attempt ?? null : null;
  });
  readonly waiting = signal(false);
  private readonly feedback = signal<{cartId: string; text: string; ready?: boolean} | null>(null);
  protected readonly message = computed(() => {
    const feedback = this.feedback();
    return this.cart.status() === 'ready' && feedback?.cartId === this.cart.snapshot()?.cartId
      && (!feedback?.ready || this.attempt()?.status === 'READY') ? feedback?.text ?? '' : '';
  });
  protected readonly format = formatZarBasePrice;
  private original?: Extract<Command, {action: 'INITIATE'}>;

  private recovery?: Extract<Command, {action: 'OBSERVE'}>;
  protected readonly uncertain = signal(false);

  constructor() {
    this.cart.refresh();
    effect(() => {
      const cart = this.cart.snapshot();
      const ready = this.cart.status() === 'ready';
      if (ready && cart) untracked(() => {
        if (this.purchase()?.cartId !== cart.cartId) {
          this.purchase.set(this.savedPurchase(cart.cartId));
          this.purchaseResult.set(null);
        }
        if (this.currentPurchase()) this.recoverPurchase();
        else this.check(cart.cartId);
      });
    });
  }

  protected begin(): void {
    const cart = this.cart.snapshot();
    if (!cart || this.cart.uncertain() || this.uncertain() || this.currentPurchase()) return;
    if (!this.original || this.original.cartId !== cart.cartId || this.original.revision !== cart.revision) {
      this.original = {action: 'INITIATE', cartId: cart.cartId, revision: cart.revision, operationId: crypto.randomUUID()};
    }
    this.submit(this.original);
  }

  protected acknowledge(attempt: Attempt): void {
    const cart = this.cart.snapshot();
    if (cart && attempt.quote) this.submit({action: 'ACKNOWLEDGE', cartId: cart.cartId, checkoutId: attempt.id, initiationId: attempt.initiationId,
      revision: attempt.revision, quote: attempt.quote});
  }

  protected cancel(attempt: Attempt): void {
    const cart = this.cart.snapshot();
    if (cart) this.submit({action: 'CANCEL', cartId: cart.cartId, checkoutId: attempt.id, initiationId: attempt.initiationId, revision: attempt.revision});
  }

  protected observe(): void {
    const cartId = this.cart.snapshot()?.cartId;
    if (cartId) this.check(cartId);
    else this.cart.refresh();
  }

  protected submitPurchase(): void {
    const review = this.purchaseOffer();
    if (!review || this.purchaseBusy()) return;
    const scope = {cartId: review.cartId, checkoutId: review.checkoutId, operationId: crypto.randomUUID()};
    this.purchase.set(scope);
    this.purchaseResult.set(null);
    try {
      sessionStorage.setItem('purchase-recovery:' + scope.cartId, scope.checkoutId + ':' + scope.operationId);
    } catch {
      // Same-page recovery still has the exact original operation identity.
    }
    this.purchaseCommand({...scope, action: 'SUBMIT', revision: review.revision,
      acknowledgement: review.commercial.evidence}, review.commercial.amount);
  }

  protected recoverPurchase(): void {
    const scope = this.currentPurchase();
    if (scope && !this.purchaseBusy()) this.purchaseCommand({...scope, action: 'OBSERVE'});
  }

  private savedPurchase(cartId: string) {
    try {
      const saved = sessionStorage.getItem('purchase-recovery:' + cartId);
      const matches = saved?.match(/^([a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}):([a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})$/);
      return matches && matches[0] === saved ? {cartId, checkoutId: matches[1], operationId: matches[2]} : null;
    } catch {
      return null;
    }
  }

  private purchaseCommand(command: PurchaseCommand, reviewedAmount?: string): void {
    this.purchaseBusy.set(true);
    this.payment.execute(command).pipe(takeUntilDestroyed(this.destruction)).subscribe(response => {
      this.purchaseBusy.set(false);
      if (this.currentPurchase()?.operationId !== ('operationId' in command ? command.operationId : null)) return;
      this.purchaseResult.set(response && 'result' in response
        && (!reviewedAmount || response.result.amount === reviewedAmount) ? response.result : null);
    });
  }

  private requestFinalReview(cartId: string, attempt: Attempt): void {
    this.review.set(null);
    this.payment.execute({action: 'REVIEW', cartId, checkoutId: attempt.id, revision: attempt.revision})
      .pipe(takeUntilDestroyed(this.destruction)).subscribe(response => {
        if (response && 'review' in response) this.review.set({
          cartId, checkoutId: attempt.id, revision: attempt.revision, commercial: response.review,
        });
      });
  }

  private check(cartId: string): void {
    const scope = this.recovery?.cartId === cartId ? this.recovery : this.savedRecovery(cartId);
    this.submit(scope ?? {action: 'OBSERVE', cartId});
  }

  private savedRecovery(cartId: string): Extract<Command, {action: 'OBSERVE'}> | undefined {
    try {
      const saved = sessionStorage.getItem('checkout-recovery:' + cartId);
      const ids = saved?.match(/^([a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}):([a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})$/);
      return ids && ids[0] === saved ? {action: 'OBSERVE', cartId, checkoutId: ids[1], initiationId: ids[2]} : undefined;
    } catch {
      return undefined;
    }
  }

  private remember(cartId: string, checkoutId: string, initiationId: string): void {
    this.recovery = {action: 'OBSERVE', cartId, checkoutId, initiationId};
    try {
      sessionStorage.setItem('checkout-recovery:' + cartId, checkoutId + ':' + initiationId);
    } catch {
      // Recovery can still use this page's in-memory scope.
    }
  }

  private clearRecovery(cartId: string): void {
    if (this.recovery?.cartId === cartId) this.recovery = undefined;
    try {
      sessionStorage.removeItem('checkout-recovery:' + cartId);
    } catch {
      // Durable attempt state remains on the server.
    }
  }

  private submit(command: Command): void {
    if (this.waiting()) return;
    if (command.action === 'ACKNOWLEDGE' || command.action === 'CANCEL') {
      this.remember(command.cartId, command.checkoutId, command.initiationId);
    } else if (command.action === 'OBSERVE' && command.checkoutId && command.initiationId) {
      this.remember(command.cartId, command.checkoutId, command.initiationId);
    }
    this.observed.set(null);
    this.waiting.set(true);
    this.feedback.set({cartId: command.cartId, text: 'Checking Checkout…'});
    this.client.execute(command).pipe(takeUntilDestroyed(this.destruction)).subscribe(result => {
      this.waiting.set(false);
      if (this.cart.snapshot()?.cartId !== command.cartId) return;
      if (result === undefined || result?.status === 'READY' && result.cartRevision !== this.cart.snapshot()?.revision) {
        this.uncertain.set(this.recovery?.cartId === command.cartId);
        this.feedback.set({cartId: command.cartId, text: 'Checkout could not be confirmed. Check current Checkout before trying again.'});
        return;
      }
      if (command.action === 'INITIATE' && result) {
        this.remember(command.cartId, result.id, result.initiationId);
        this.check(command.cartId);
        return;
      }
      if (result?.status !== 'RECOVERY_REQUIRED' && result?.status !== 'RESERVING') this.clearRecovery(command.cartId);
      this.uncertain.set(false);
      this.observed.set({cartId: command.cartId, attempt: result});
      if (result?.status === 'READY' && !this.currentPurchase()) this.requestFinalReview(command.cartId, result);
      if (result?.status === 'CANCELLED' || result?.status === 'INVALIDATED') this.original = undefined;
      const text = result === null ? 'No active Checkout.' : ({
        INITIATED: 'Checkout initiated.',
        ACKNOWLEDGEMENT_REQUIRED: result.reason === 'PRICE_CHANGED'
          ? 'Base Price evidence changed. Review and acknowledge the current Base Prices.'
          : 'Review and acknowledge the current Base Prices.',
        RESERVING: 'Reservation outcome is pending. Check current Checkout.',
        READY: 'Controlled readiness confirmed at the latest check.',
        RECOVERY_REQUIRED: 'Reservation recovery is pending. Check current Checkout.',
        CANCELLED: 'Checkout cancelled. No unresolved holds remain.',
        INVALIDATED: ({
          CART_CHANGED: 'The Cart changed.',
          PRICE_CHANGED: 'Base Price evidence changed.',
          PRODUCT_INELIGIBLE: 'Product eligibility was lost.',
          PRODUCT_CHANGED: 'Product evidence changed.',
          RESERVATION_ENDED: 'A reservation expired or was released.',
          EVIDENCE_UNAVAILABLE: 'Authoritative evidence was unavailable.',
          ALLOCATION_FAILED: 'Inventory could not reserve all items.',
          CUSTOMER_CANCELLED: '',
        })[result.reason!] + ' Checkout ended. No unresolved holds remain.',
      })[result.status];
      this.feedback.set({cartId: command.cartId, text, ready: result?.status === 'READY'});
    });
  }
}
