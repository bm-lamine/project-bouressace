package project.dev.common;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.Map;
import javax.naming.ServiceUnavailableException;

public interface OrderService extends Remote {

    /** Cheap health check used by the client's auto-reconnect watchdog. */
    void ping() throws RemoteException;

    /**
     * Validate everything and compute the summary the client sees before
     * confirming: delivery fee and total in DA. Does not reserve anything.
     */
    OrderSummary quote(OrderDraft draft) throws RemoteException, OrderException, ServiceUnavailableException;

    /**
     * Place the order: validate, run the two-phase commit with Server 2,
     * append to the order log, push live status updates through
     * {@code callback} (which may be null for headless tests). Returns the
     * order id.
     */
    long placeOrder(OrderDraft draft, ClientCallback callback)
            throws RemoteException, OrderException, ServiceUnavailableException;

    /**
     * Edit dish quantities only, allowed only during the first
     * {@link Constants#EDIT_WINDOW_SECONDS} seconds after placement (server
     * clock). Stock and total are adjusted atomically. Returns the updated
     * order.
     */
    OrderRecord editOrder(long orderId, Map<Integer, Integer> newQuantities)
            throws RemoteException, OrderException, ServiceUnavailableException;

    /** Accept feedback once per order. */
    void submitFeedback(long orderId, Feedback feedback) throws RemoteException, OrderException;

    OrderRecord getOrder(long orderId) throws RemoteException, OrderException;

    /** Number of successfully placed orders — used by the load test to prove consistency. */
    int getSuccessfulOrderCount() throws RemoteException;

    /** Total number of records in the append-only order log (orders + edits + feedbacks). */
    int getOrderLogRecordCount() throws RemoteException;
}
