package project.dev.common;

import java.io.Serializable;
import java.time.LocalTime;

public class Restaurant implements Serializable {
    private static final long serialVersionUID = 1L;

    public final int id;
    public final String name;
    public final String address;
    public final LocalTime openingTime;
    public final LocalTime closingTime;
    public final DeliveryPolicy deliveryPolicy;
    /** Delivery fee in DA (0 = free delivery). */
    public final double deliveryFee;
    /** Minimum order amount in DA (0 = none). */
    public final double minimumOrderAmount;
    public final byte[] picture;

    public Restaurant(int id, String name, String address, LocalTime openingTime, LocalTime closingTime,
                      DeliveryPolicy deliveryPolicy, double deliveryFee, double minimumOrderAmount, byte[] picture) {
        this.id = id;
        this.name = name;
        this.address = address;
        this.openingTime = openingTime;
        this.closingTime = closingTime;
        this.deliveryPolicy = deliveryPolicy;
        this.deliveryFee = deliveryFee;
        this.minimumOrderAmount = minimumOrderAmount;
        this.picture = picture;
    }

    /**
     * True if {@code t} is inside opening hours. Supports closing after
     * midnight (e.g. 11:00 - 00:30).
     */
    public boolean isOpenAt(LocalTime t) {
        if (openingTime.equals(closingTime)) {
            return true; // open 24 hours
        }
        if (closingTime.isAfter(openingTime)) {
            return !t.isBefore(openingTime) && t.isBefore(closingTime);
        }
        // Overnight: closing is on the next calendar day.
        return !t.isBefore(openingTime) || t.isBefore(closingTime);
    }

    public String hoursDisplay() {
        return openingTime + " - " + closingTime;
    }
}
