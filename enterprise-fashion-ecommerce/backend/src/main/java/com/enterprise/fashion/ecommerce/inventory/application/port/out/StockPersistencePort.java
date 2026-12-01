package com.enterprise.fashion.ecommerce.inventory.application.port.out;

import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Authorized;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Intent;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;

public interface StockPersistencePort {
    Optional<Intent> find(Resource resource);
    Optional<Intent> findOperation(UUID operation);
    boolean insert(Authorized authorization);
}
