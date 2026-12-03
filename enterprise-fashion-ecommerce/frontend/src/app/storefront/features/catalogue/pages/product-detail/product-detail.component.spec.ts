import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject, Subject } from 'rxjs';
import { CatalogueApiClient, CommercialObservation, ProductObservation } from '../../../../../data-access/catalogue/catalogue-api-client';
import { validateCatalogueProduct } from '../../../../../data-access/catalogue/catalogue-contract';
import { ProductDetailComponent } from './product-detail.component';

describe('Product detail', () => {
  it('announces loading, supports variant media selection and cancels on navigation', () => {
    const route = new BehaviorSubject(convertToParamMap({ productId: 'shirt' }));
    const response = new Subject<ProductObservation>();
    const next = new Subject<ProductObservation>();
    const medium = new Subject<CommercialObservation>();
    const large = new Subject<CommercialObservation>();
    const retried = new Subject<CommercialObservation>();
    const loadCommercial = jasmine.createSpy('loadCommercial').and.returnValues(medium, large, retried);
    const loadProduct = jasmine.createSpy('loadProduct').and.returnValues(response, next);
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
      { provide: ActivatedRoute, useValue: { paramMap: route } },
      { provide: CatalogueApiClient, useValue: { loadProduct, loadCommercial } },
    ] });
    const fixture = TestBed.createComponent(ProductDetailComponent);
    fixture.detectChanges();
    const root: HTMLElement = fixture.nativeElement;
    expect(root.querySelector('[role=status]')?.textContent).toContain('Loading');
    const product = validateCatalogueProduct({
      productId: 'shirt', name: 'Shirt', description: 'Description', family: 'Apparel',
      attributeStandardVersion: '1.0.0', variantDefiningAttributes: ['Size'],
      variants: [
        { variantId: 'medium', attributes: { size: { kind: 'APPAREL', code: 'M', label: 'Medium' } } },
        { variantId: 'large', attributes: { size: { kind: 'APPAREL', code: 'L', label: 'Large' } } },
      ],
      media: [
        { mediaId: 'front', url: 'https://example.invalid/front', alternativeText: 'Front' },
        { mediaId: 'back', url: 'https://example.invalid/back', alternativeText: 'Medium back', variantId: 'medium' },
        { mediaId: 'side', url: 'https://example.invalid/side', alternativeText: 'Large side', variantId: 'large' },
      ],
    })!;
    response.next({ kind: 'product', product });
    fixture.detectChanges();
    expect(root.querySelector('h1')?.textContent).toBe('Shirt');
    expect(root.querySelectorAll('app-product-summary-image').length).toBe(1);
    const select = root.querySelector('select')!;
    select.value = 'medium';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(root.querySelectorAll('app-product-summary-image').length).toBe(2);
    expect(select.value).toBe('medium');
    TestBed.tick();
    expect(loadCommercial).toHaveBeenCalledOnceWith('shirt', 'medium');
    medium.next({ kind: 'commercial', detail: { productId: 'shirt', variantId: 'medium',
      basePrice: { status: 'CURRENT', amount: '123.45', currency: 'ZAR' }, availability: 'UNAVAILABLE' } });
    fixture.detectChanges();
    expect(root.querySelector('.commercial')?.textContent).toContain('123,45');
    expect(root.querySelector('.commercial')?.textContent).toContain('Availability temporarily unavailable');
    expect(root.querySelector('img[alt="Medium back"]')).not.toBeNull();
    expect(root.querySelector('img[alt="Large side"]')).toBeNull();

    select.value = 'large';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(root.querySelector('img[alt="Large side"]')).not.toBeNull();
    expect(root.querySelector('.commercial')?.textContent).not.toContain('123,45');
    TestBed.tick();
    expect(medium.observed).toBeFalse();
    medium.next({ kind: 'error', failure: 'network' });
    large.next({ kind: 'unavailable' });
    fixture.detectChanges();
    expect(root.querySelector('.commercial [role=status]')?.textContent).toContain('temporarily unavailable');
    root.querySelector<HTMLButtonElement>('.commercial button')!.click();
    TestBed.tick();
    expect(large.observed).toBeFalse();
    expect(loadCommercial.calls.allArgs()).toEqual([['shirt', 'medium'], ['shirt', 'large'], ['shirt', 'large']]);

    response.next({ kind: 'product', product: {
      ...product,
      variants: product.variants.filter(variant => variant.variantId !== 'large'),
      media: product.media.filter(image => image.variantId !== 'large'),
    } });
    fixture.detectChanges();
    expect(select.value).toBe('');
    expect(root.querySelectorAll('app-product-summary-image').length).toBe(1);

    route.next(convertToParamMap({ productId: 'other' }));
    expect(response.observed).toBeFalse();
    response.next({ kind: 'product', product });
    fixture.detectChanges();
    expect(root.querySelector('h1')?.textContent).toBe('Product details');
    expect(root.querySelector('select')).toBeNull();
    next.next({ kind: 'not-found' });
    fixture.detectChanges();
    expect(root.querySelector('[role=status]')?.textContent).toContain('Product not found');
    expect(root.querySelectorAll('app-product-summary-image').length).toBe(0);
    fixture.destroy();
    expect(retried.observed).toBeFalse();
  });

  it('revalidates Product visibility after concealment and cancels commercial work on route change and destruction', () => {
    const route = new BehaviorSubject(convertToParamMap({ productId: 'shirt' }));
    const responses = Array.from({ length: 3 }, () => new Subject<ProductObservation>());
    const observations = Array.from({ length: 3 }, () => new Subject<CommercialObservation>());
    const loadProduct = jasmine.createSpy('loadProduct').and.returnValues(...responses);
    const loadCommercial = jasmine.createSpy('loadCommercial').and.returnValues(...observations);
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
      { provide: ActivatedRoute, useValue: { paramMap: route } },
      { provide: CatalogueApiClient, useValue: { loadProduct, loadCommercial } },
    ] });
    const fixture = TestBed.createComponent(ProductDetailComponent);
    fixture.detectChanges();
    const root: HTMLElement = fixture.nativeElement;
    const product = validateCatalogueProduct({
      productId: 'shirt', name: 'Shirt', description: 'Description', family: 'Apparel',
      attributeStandardVersion: '1.0.0', variantDefiningAttributes: [],
      variants: [{ variantId: 'one', attributes: {} }], media: [],
    })!;
    const select = () => {
      fixture.detectChanges();
      const control = root.querySelector('select')!;
      control.value = 'one';
      control.dispatchEvent(new Event('change'));
      TestBed.tick();
    };
    responses[0].next({ kind: 'product', product });
    select();
    observations[0].next({ kind: 'concealed' });
    expect(responses[0].observed).toBeFalse();
    expect(loadProduct.calls.allArgs()).toEqual([['shirt'], ['shirt']]);
    responses[1].next({ kind: 'product', product });
    fixture.detectChanges();
    expect(root.querySelector('select')?.value).toBe('');
    select();
    expect(observations[1].observed).toBeTrue();
    route.next(convertToParamMap({ productId: 'other' }));
    TestBed.tick();
    expect(observations[1].observed).toBeFalse();
    responses[2].next({ kind: 'product', product: { ...product, productId: 'other' } });
    select();
    expect(loadCommercial.calls.mostRecent().args).toEqual(['other', 'one']);
    expect(observations[2].observed).toBeTrue();
    fixture.destroy();
    expect(observations[2].observed).toBeFalse();
  });
});
