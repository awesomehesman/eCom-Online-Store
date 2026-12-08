package com.enterprise.fashion.ecommerce.category.adapter.in.web;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Action;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Roots;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Scope;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLabel;

/** Explicitly assembled by the controlled storefront. */
public final class StorefrontCategoryNavigation {
    public static final String PATH = "/api/v1/search/categories";
    private static final Scope REQUEST = new Scope("search-category-navigation", "CONTROLLED", Action.OBSERVE_ROOTS,
            null, null, null, null, 0, "SEARCH_CATEGORY_SELECTOR");

    private final CategoryLifecycleOperations categories;

    public StorefrontCategoryNavigation(CategoryLifecycleOperations categories) {
        this.categories = categories;
    }

    public ServerResponse get(ServerRequest request) {
        String correlation = UUID.randomUUID().toString();
        if (request.servletRequest().getQueryString() != null) {
            return problem(400, "Bad Request", "INVALID_CATEGORY_NAVIGATION_REQUEST", correlation);
        }
        var result = categories.execute(REQUEST);
        if (result instanceof Roots roots) {
            var items = project(roots);
            if (items != null) {
                return response(200, correlation).contentType(MediaType.APPLICATION_JSON)
                        .body(new Navigation(items, "COMPLETE"));
            }
        }
        return problem(503, "Service Unavailable", "CATEGORY_NAVIGATION_UNAVAILABLE", correlation);
    }

    private static List<Option> project(Roots roots) {
        if (roots.items().size() > 100) return null;
        var items = new ArrayList<Option>(roots.items().size());
        var ids = new HashSet<UUID>();
        var labels = new HashSet<String>();
        for (var root : roots.items()) {
            var id = root.id();
            if (id == null || id.version() != 4 || id.variant() != 2 || root.revision() != 1 || !ids.add(id)) {
                return null;
            }
            try {
                var label = CategoryLabel.prepare(root.label());
                if (!label.display().equals(root.label()) || !labels.add(label.comparisonKey())) return null;
            } catch (IllegalArgumentException invalid) {
                return null;
            }
            items.add(new Option(id, root.label()));
        }
        return List.copyOf(items);
    }

    private static ServerResponse problem(int status, String title, String code, String correlation) {
        return response(status, correlation).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem("about:blank", title, status, code, correlation));
    }

    private static ServerResponse.BodyBuilder response(int status, String correlation) {
        return ServerResponse.status(status).header("Cache-Control", "no-store")
                .header("Referrer-Policy", "no-referrer").header("X-Correlation-ID", correlation);
    }

    private record Navigation(List<Option> items, String coverage) {}
    private record Option(UUID categoryId, String label) {}
    private record Problem(String type, String title, int status, String code, String correlationId) {}
}
