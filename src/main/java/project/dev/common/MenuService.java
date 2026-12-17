package project.dev.common;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;
import java.util.Map;

/**
 * Server 2 — manages the menus and the stock, and is the only authority on
 * prices. Bound on port {@link Constants#SERVER2_PORT} as
 * {@link Constants#SERVER2_NAME}. It is the participant of the two-phase
 * commit protocol; Server 3 is the coordinator.
 */
public interface MenuService extends Remote {

    /** Cheap health check used by the client's auto-reconnect watchdog. */
    void ping() throws RemoteException;

    List<Dish> getMenu(int restaurantId) throws RemoteException, OrderException;

    Dish getDish(int dishId) throws RemoteException, OrderException;

    /** Current committed stock of every dish — used by the load test to prove consistency. */
    Map<Integer, Integer> getStockSnapshot() throws RemoteException;

    // ------------------------------------------------------------------
    // Two-phase commit participant
    // ------------------------------------------------------------------

    /**
     * Phase 1: vote and reserve. Atomically checks stock and reserves the
     * quantities for {@code orderId}. Returns false to vote no (should not
     * normally happen — a no vote is signalled by throwing OrderException
     * with a clear reason, e.g. not enough stock).
     */
    boolean prepare(long orderId, List<OrderItem> items) throws RemoteException, OrderException;

    /**
     * Phase 2: make the reservation final. The reserved stock stays deducted.
     * Idempotent: committing twice is a no-op.
     */
    void commit(long orderId) throws RemoteException, OrderException;

    /** Give the reserved quantities back to the stock (idempotent). */
    void release(long orderId) throws RemoteException;

    /**
     * True while the reservation for {@code orderId} still exists (prepared or
     * committed) — used by Server 3 to complete a crashed two-phase commit.
     */
    boolean hasActiveReservation(long orderId) throws RemoteException;

    /**
     * Atomically apply an Edit Order to an existing COMMITTED reservation:
     * increased quantities are reserved from stock, decreased quantities
     * return to stock, in one synchronized step. Idempotent: applying the
     * same target items twice is a no-op. Throws OrderException with a clear
     * message when there is not enough stock for an increase.
     */
    void editReservation(long orderId, List<OrderItem> newItems) throws RemoteException, OrderException;
}
