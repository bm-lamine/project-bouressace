package project.dev.common;

import java.io.Serializable;
import java.util.List;
import project.dev.common.OrderItem;

public class OrderSummary implements Serializable {
    private static final long serialVersionUID = 1L;

    public final List<OrderItem> pricedItems;
    /** Delivery fee in DA (0 for at-site pickup or free-delivery policies). */
    public final double deliveryFee;
    /** Items + delivery fee, in DA. */
    public final double total;
    /** True when the loyalty reward (free delivery) was applied. */
    public final boolean loyaltyApplied;
    /** Human-readable note, e.g. why the fee is 0 or any warning. */
    public final String message;

    public OrderSummary(List<OrderItem> pricedItems, double deliveryFee, double total, boolean loyaltyApplied,
                        String message) {
        this.pricedItems = pricedItems;
        this.deliveryFee = deliveryFee;
        this.total = total;
        this.loyaltyApplied = loyaltyApplied;
        this.message = message;
    }
}
