import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of, Subject } from 'rxjs';
import { CartClient, CartSnapshot } from '../../../data-access/cart/cart-client';
import { CheckoutClient, Attempt } from '../../../data-access/checkout/checkout-client';
import { PaymentClient } from '../../../data-access/payment/payment-client';
import { CheckoutPageComponent } from './checkout-page.component';

describe('Controlled Checkout page', () => {
  it('withholds a previous Cart readiness result after losing or changing its owner scope', () => {
    const original = '1368ac3a-9a25-4d48-8d29-4ebfca3f3481';
    const other = '10de49ac-f309-4729-ae5c-a824dbc2d73b';
    const snapshot = signal<CartSnapshot | null>({cartId: original, revision: 1, items: []});
    const status = signal('ready');
    const initial = new Subject<Attempt>();
    const execute = jasmine.createSpy('execute').and.returnValues(initial, new Subject<Attempt>());
    TestBed.configureTestingModule({providers: [
      provideRouter([]),
      {provide: CartClient, useValue: {snapshot, status, refresh: () => {}, uncertain: () => null}},
      {provide: CheckoutClient, useValue: {execute}},
      {provide: PaymentClient, useValue: {execute: () => of(undefined)}},
    ]});
    const fixture = TestBed.createComponent(CheckoutPageComponent);
    fixture.detectChanges();
    TestBed.tick();
    expect(execute).toHaveBeenCalledOnceWith({action: 'OBSERVE', cartId: original});
    initial.next({id: other, initiationId: original, cartRevision: 1, reason: null, revision: 3, status: 'READY', quote: other,
      lines: [{productId: 'coat', variantId: 'medium', quantity: 1, basePrice: '125.50'}]});
    fixture.detectChanges();
    const root: HTMLElement = fixture.nativeElement;
    expect(root.textContent).toContain('Controlled readiness confirmed');
    status.set('concealed');
    snapshot.set(null);
    fixture.detectChanges();
    expect(root.textContent).not.toContain('Controlled readiness confirmed');
    expect(root.textContent).not.toContain('Variant medium');
    snapshot.set({cartId: other, revision: 0, items: []});
    status.set('ready');
    fixture.detectChanges();
    TestBed.tick();
    expect(execute.calls.mostRecent().args).toEqual([{action: 'OBSERVE', cartId: other}]);
    expect(root.textContent).not.toContain('Controlled readiness confirmed');
  });

  for (const action of ['ACKNOWLEDGE', 'CANCEL'] as const) {
    it('reconciles an ambiguous ' + action + ' using the exact original Checkout scope', () => {
      const cartId = '1368ac3a-9a25-4d48-8d29-4ebfca3f3481';
      const checkoutId = '022f345b-43b5-44ac-9b72-6efa744d67e0';
      const initiationId = '10de49ac-f309-4729-ae5c-a824dbc2d73b';
      const current: Attempt = {id: checkoutId, initiationId, revision: 1, cartRevision: 1,
        status: 'ACKNOWLEDGEMENT_REQUIRED', reason: null, quote: initiationId,
        lines: [{productId: 'coat', variantId: 'medium', quantity: 1, basePrice: '125.50'}]};
      const recovered: Attempt = action === 'ACKNOWLEDGE' ? {...current, revision: 5, status: 'READY'}
        : {...current, revision: 2, status: 'CANCELLED', reason: 'CUSTOMER_CANCELLED', quote: null,
          lines: [{...current.lines[0], basePrice: null}]};
      const execute = jasmine.createSpy('execute').and.returnValues(of(current), of(undefined), of(recovered));
      TestBed.configureTestingModule({providers: [
        provideRouter([]),
        {provide: CartClient, useValue: {snapshot: signal({cartId, revision: 1, items: []}),
          status: signal('ready'), refresh: () => {}, uncertain: () => null}},
        {provide: CheckoutClient, useValue: {execute}},
      {provide: PaymentClient, useValue: {execute: () => of(undefined)}},
      ]});
      const fixture = TestBed.createComponent(CheckoutPageComponent);
      const root: HTMLElement = fixture.nativeElement;
      const click = (label: string) => Array.from(root.querySelectorAll('button'))
        .find(button => button.textContent === label)!.click();
      fixture.detectChanges();
      TestBed.tick();
      fixture.detectChanges();
      click(action === 'ACKNOWLEDGE' ? 'Acknowledge Base Prices' : 'Cancel Checkout');
      fixture.detectChanges();
      expect(execute.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({action, cartId, checkoutId, initiationId}));
      expect(root.textContent).toContain('Checkout could not be confirmed.');
      expect(root.textContent).not.toContain('Controlled readiness confirmed');
      expect(root.textContent).not.toContain('Checkout cancelled.');
      let recoveredRoot = root;
      if (action === 'CANCEL') {
        fixture.destroy();
        const reloaded = TestBed.createComponent(CheckoutPageComponent);
        reloaded.detectChanges();
        TestBed.tick();
        reloaded.detectChanges();
        recoveredRoot = reloaded.nativeElement;
      } else {
        click('Check current Checkout');
        fixture.detectChanges();
      }
      expect(execute.calls.mostRecent().args[0]).toEqual({action: 'OBSERVE', cartId, checkoutId, initiationId});
      expect(recoveredRoot.textContent).toContain(action === 'ACKNOWLEDGE'
        ? 'Controlled readiness confirmed' : 'Checkout cancelled.');
    });
  }
});
