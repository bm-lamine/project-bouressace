package project.dev.common;

public enum DeliveryPolicy {

    /** Restaurant 1: delivery only. */
    DELIVERY_ONLY,

    /** Restaurant 2: at-site pickup only. */
    PICKUP_ONLY,

    /** Restaurant 3: both, no delivery fee. */
    BOTH,

    /** Restaurant 4: both, with a delivery fee and a minimum order amount. */
    BOTH_WITH_FEE;

    public boolean supportsDelivery() {
        return this == DELIVERY_ONLY || this == BOTH || this == BOTH_WITH_FEE;
    }

    public boolean supportsPickup() {
        return this == PICKUP_ONLY || this == BOTH || this == BOTH_WITH_FEE;
    }

    public String display() {
        switch (this) {
            case DELIVERY_ONLY:
                return "Delivery only";
            case PICKUP_ONLY:
                return "At-site pickup only";
            case BOTH:
                return "Delivery or at-site pickup";
            default:
                return "Delivery or at-site pickup (delivery fee + minimum order)";
        }
    }
}
