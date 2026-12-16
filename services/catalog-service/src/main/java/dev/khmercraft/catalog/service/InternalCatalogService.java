package dev.khmercraft.catalog.service;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.SellerTotals;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads for other services (§20.17). */
@Service
public class InternalCatalogService {

    static final int MAX_BATCH = 100;

    private final ProductRepository products;

    public InternalCatalogService(ProductRepository products) {
        this.products = products;
    }

    @Transactional(readOnly = true)
    public List<Product> products(List<UUID> ids) {
        if (ids == null || ids.size() > MAX_BATCH || ids.stream().anyMatch(Objects::isNull)) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid product ids",
                    Map.of("ids", "must be a list of at most " + MAX_BATCH + " ids"));
        }
        return products.findByIdIn(ids);
    }

    @Transactional(readOnly = true)
    public List<SellerTotals> sellers() {
        return products.sellerTotals();
    }
}
