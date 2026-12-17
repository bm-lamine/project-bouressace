package project.dev.common;

public enum OrderStatus {
    CONFIRMED,
    PREPARING,
    READY,
    OUT_FOR_DELIVERY,
    CANCELLED;

    public String display() {
        switch (this) {
            case CONFIRMED:
                return "Confirmed";
            case PREPARING:
                return "Preparing";
            case READY:
                return "Ready";
            case OUT_FOR_DELIVERY:
                return "Out for delivery";
            default:
                return "Cancelled";
        }
    }
}
