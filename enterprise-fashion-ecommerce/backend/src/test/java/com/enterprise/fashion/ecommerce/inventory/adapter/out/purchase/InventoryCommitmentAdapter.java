package com.enterprise.fashion.ecommerce.inventory.adapter.out.purchase;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.checkout.application.port.out.CheckoutObservationPort.CheckoutState;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.InventoryCommitmentPort;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Action;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Binding;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Outcome;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Request;

/** Translates owner-neutral purchase evidence in the isolated composition. */
public final class InventoryCommitmentAdapter implements InventoryCommitmentPort {
    @FunctionalInterface
    public interface Bindings {
        List<Binding> observe(UUID order, CheckoutState checkout);
    }

    private final ControlledInventoryCommitment inventory;
    private final Bindings bindings;

    public InventoryCommitmentAdapter(ControlledInventoryCommitment inventory, Bindings bindings) {
        this.inventory = Objects.requireNonNull(inventory);
        this.bindings = Objects.requireNonNull(bindings);
    }

    @Override
    public CommitResult commit(UUID orderId, CheckoutState checkout) {
        var exact = bindings.observe(orderId, checkout);
        if (exact == null || exact.isEmpty() || exact.size() != checkout.lines().size()) {
            return CommitResult.failure("Inventory binding unavailable");
        }
        for (int index = 0; index < exact.size(); index++) {
            var binding = exact.get(index);
            var original = binding.original();
            var line = checkout.lines().get(index);
            if (!orderId.equals(binding.order()) || !line.reservationId().equals(original.reservation())
                    || !line.productReference().equals(original.productId())
                    || !line.variantReference().equals(original.variantId()) || line.quantity() != original.quantity()
                    || exact.stream().filter(other -> other.orderItem().equals(binding.orderItem())).count() != 1) {
                return CommitResult.failure("Inventory binding conflicts with purchase");
            }
        }
        for (Binding binding : exact) {
            var observed = inventory.execute(new Request(Action.OBSERVE, binding, null));
            if (observed == Outcome.ABSENT) {
                observed = inventory.execute(new Request(Action.CONVERT, binding, null));
            }
            if (observed != Outcome.OUTSTANDING) return CommitResult.failure("Inventory conversion requires recovery");
        }
        for (Binding binding : exact) {
            if (inventory.execute(new Request(Action.OBSERVE, binding, null)) != Outcome.OUTSTANDING) {
                return CommitResult.failure("Current commitment evidence unavailable");
            }
        }
        return CommitResult.success();
    }
}
