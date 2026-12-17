package project.dev.common;

import java.io.Serializable;

public class StatusUpdate implements Serializable {

    private static final long serialVersionUID = 1L;

    public final long orderId;
    public final OrderStatus status;
    public final String message;
    public final long timestampMillis;

    public StatusUpdate(long orderId, OrderStatus status, String message, long timestampMillis) {
        this.orderId = orderId;
        this.status = status;
        this.message = message;
        this.timestampMillis = timestampMillis;
    }
}
