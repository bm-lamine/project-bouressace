package project.dev.common;

import java.io.Serializable;
import java.time.LocalTime;
import java.util.List;
import project.dev.common.EatingOption;
import project.dev.common.Feedback;
import project.dev.common.OrderItem;
import project.dev.common.OrderStatus;

public class OrderRecord implements Serializable {
    private static final long serialVersionUID = 1L;

    public final long orderId;
    public final String clientLabel;
    /** Server 3 clock at placement — the basis for the 60 s edit window. */
    public final long placedAtMillis;
    public final String placedAtText;
    public final String fullName;
    public final String phone;
    public final int restaurantId;
    public final String restaurantName;
    public final List<OrderItem> items;
    public final double deliveryFee;
    public final double total;
    public final EatingOption eatingOption;
    /** Delivery address — null for AT_SITE. */
    public final String deliveryAddress;
    /** Planned arrival time — null for DELIVERY. */
    public final LocalTime arrivalTime;
    public final OrderStatus status;
    /** null until the client submits feedback (once per order). */
    public final Feedback feedback;

    public OrderRecord(long orderId, String clientLabel, long placedAtMillis, String placedAtText, String fullName,
                       String phone, int restaurantId, String restaurantName, List<OrderItem> items,
                       double deliveryFee, double total, EatingOption eatingOption, String deliveryAddress,
                       LocalTime arrivalTime, OrderStatus status, Feedback feedback) {
        this.orderId = orderId;
        this.clientLabel = clientLabel;
        this.placedAtMillis = placedAtMillis;
        this.placedAtText = placedAtText;
        this.fullName = fullName;
        this.phone = phone;
        this.restaurantId = restaurantId;
        this.restaurantName = restaurantName;
        this.items = items;
        this.deliveryFee = deliveryFee;
        this.total = total;
        this.eatingOption = eatingOption;
        this.deliveryAddress = deliveryAddress;
        this.arrivalTime = arrivalTime;
        this.status = status;
        this.feedback = feedback;
    }
}
