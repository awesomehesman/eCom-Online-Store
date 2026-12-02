package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import java.math.BigDecimal;

import com.enterprise.fashion.ecommerce.product.application.catalogue.CommercialProductDetail;
import com.enterprise.fashion.ecommerce.product.application.catalogue.ProductCatalogueQueryService;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductVariantId;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class CommercialProductDetailController {
    private final ObjectProvider<CommercialProductDetail> controlled;

    public CommercialProductDetailController(ObjectProvider<CommercialProductDetail> controlled) {
        this.controlled = controlled;
    }

    @GetMapping("/api/v1/products/{productId}/variants/{variantId}/commercial-detail")
    public ResponseEntity<?> detail(@PathVariable("productId") String productId,
            @PathVariable("variantId") String variantId,
            HttpServletRequest request) {
        String correlation = ProductCatalogueController.correlation(request);
        try {
            var composition = controlled.getIfAvailable();
            if (composition == null) return ProductCatalogueController.problem(404, correlation);
            if (!request.getParameterMap().isEmpty()) return ProductCatalogueController.problem(400, correlation);
            ProductId product;
            ProductVariantId variant;
            try {
                product = new ProductId(productId);
                variant = new ProductVariantId(variantId);
            } catch (IllegalArgumentException malformed) {
                return ProductCatalogueController.problem(400, correlation);
            }
            var result = composition.observe(product, variant);
            return switch (result.visibility()) {
                case ProductCatalogueQueryService.Found ignored -> ResponseEntity.ok()
                        .headers(ProductCatalogueController.headers(correlation)).contentType(MediaType.APPLICATION_JSON)
                        .body(WireDetail.from(result.representation()));
                case ProductCatalogueQueryService.NotFound ignored -> ProductCatalogueController.problem(404, correlation);
                case ProductCatalogueQueryService.NotVisible ignored -> ProductCatalogueController.problem(404, correlation);
                case ProductCatalogueQueryService.DetailAuthorityUnavailable ignored -> ProductCatalogueController.problem(503, correlation);
                case ProductCatalogueQueryService.DetailError ignored -> ProductCatalogueController.problem(500, correlation);
            };
        } catch (RuntimeException unexpected) {
            return ProductCatalogueController.problem(500, correlation);
        }
    }

    private record WireDetail(String productId, String variantId, WirePrice basePrice,
            CommercialProductDetail.Availability availability) {
        static WireDetail from(CommercialProductDetail.Representation detail) {
            var price = detail.basePrice();
            return new WireDetail(detail.productId(), detail.variantId(),
                    new WirePrice(price.state(), price.amount(), price.currency()), detail.availability());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record WirePrice(CommercialProductDetail.PriceState status, BigDecimal amount, String currency) {}
}
