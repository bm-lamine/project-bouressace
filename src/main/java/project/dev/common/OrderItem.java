package project.dev.common;

import java.io.Serializable;

public class OrderItem implements Serializable {

    private static final long serialVersionUID = 1L;

    public final int dishId;
    public final String dishName;
    public final double unitPrice;
    public final int quantity;

    /** Client-side constructor: dish id + quantity only. */
    public OrderItem(int dishId, int quantity) {
        this(dishId, "", 0.0, quantity);
    }

    public OrderItem(int dishId, String dishName, double unitPrice, int quantity) {
        this.dishId = dishId;
        this.dishName = dishName;
        this.unitPrice = unitPrice;
        this.quantity = quantity;
    }

    public double subtotal() {
        return unitPrice * quantity;
    }

}
