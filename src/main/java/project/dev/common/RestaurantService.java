package project.dev.common;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.time.LocalTime;
import java.util.List;

/**
 * Server 1 — stores and manages the restaurants. Bound on port
 * {@link Constants#SERVER1_PORT} as {@link Constants#SERVER1_NAME}.
 */
public interface RestaurantService extends Remote {
    /** Cheap health check used by the client's auto-reconnect watchdog. */
    void ping() throws RemoteException;

    /**
     * Search the restaurants.
     *
     * @param nameFilter  optional name filter; may be null or empty
     * @param openNowOnly when true, only restaurants open at the server's current time
     */
    List<Restaurant> searchRestaurants(String nameFilter, boolean openNowOnly) throws RemoteException;

    Restaurant getRestaurant(int restaurantId) throws RemoteException, OrderException;

    boolean isOpen(int restaurantId, LocalTime time) throws RemoteException, OrderException;
}
