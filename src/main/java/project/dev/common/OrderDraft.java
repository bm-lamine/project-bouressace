package project.dev.common;

import java.io.Serializable;
import java.time.LocalTime;
import java.util.List;

public class OrderDraft implements Serializable {
    private static final long serialVersionUID = 1L;

    /** "Client 1" / "Client 2" — appears in Server 3's order log. */
    public final String clientLabel;
    public final int restaurantId;
    public final List<OrderItem> items;
    public final EatingOption eatingOption;
    public final String fullName;
    public final String phone;
    /** Delivery address — required for DELIVERY, empty for AT_SITE. */
    public final String deliveryAddress;
    /** Planned arrival time — required for AT_SITE, null for DELIVERY. */
    public final LocalTime arrivalTime;

    public OrderDraft(String clientLabel, int restaurantId, List<OrderItem> items, EatingOption eatingOption,
                      String fullName, String phone, String deliveryAddress, LocalTime arrivalTime) {
        this.clientLabel = clientLabel;
        this.restaurantId = restaurantId;
        this.items = items;
        this.eatingOption = eatingOption;
        this.fullName = fullName;
        this.phone = phone;
        this.deliveryAddress = deliveryAddress;
        this.arrivalTime = arrivalTime;
    }
}
