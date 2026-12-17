package project.dev.client;

import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import project.dev.common.Constants;
import project.dev.common.MenuService;
import project.dev.common.OrderService;
import project.dev.common.RestaurantService;

public class RMIConnector {
    public static final class ConnectionStatus {
        public final boolean s1Up;
        public final boolean s2Up;
        public final boolean s3Up;
        public final String summary;

        public ConnectionStatus(boolean s1Up, boolean s2Up, boolean s3Up, String summary) {
            this.s1Up = s1Up;
            this.s2Up = s2Up;
            this.s3Up = s3Up;
            this.summary = summary;
        }
    }

    private final String s1Host;
    private final int s1Port;
    private final String s2Host;
    private final int s2Port;
    private final String s3Host;
    private final int s3Port;

    private volatile RestaurantService s1;
    private volatile MenuService s2;
    private volatile OrderService s3;

    private volatile boolean s1Up;
    private volatile boolean s2Up;
    private volatile boolean s3Up;

    private final ScheduledExecutorService watchdog;
    private volatile Consumer<ConnectionStatus> listener;

    public RMIConnector(String s1Host, int s1Port, String s2Host, int s2Port, String s3Host, int s3Port) {
        this.s1Host = s1Host;
        this.s1Port = s1Port;
        this.s2Host = s2Host;
        this.s2Port = s2Port;
        this.s3Host = s3Host;
        this.s3Port = s3Port;

        this.watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "client-rmi-watchdog");
            t.setDaemon(true);
            return t;
        });
    }

    public void startWatchdog(Consumer<ConnectionStatus> listener) {
        this.listener = listener;
        watchdog.scheduleWithFixedDelay(this::checkAll, 0, 2, TimeUnit.SECONDS);
    }

    public void stop() {
        watchdog.shutdownNow();
    }

    public synchronized void checkAll() {
        s1Up = checkS1();
        s2Up = checkS2();
        s3Up = checkS3();
        notifyListener();
    }

    private boolean checkS1() {
        try {
            if (s1 == null) {
                Registry r = LocateRegistry.getRegistry(s1Host, s1Port);
                s1 = (RestaurantService) r.lookup(Constants.SERVER1_NAME);
            }
            s1.ping();
            return true;
        } catch (Exception e) {
            s1 = null;
            return false;
        }
    }

    private boolean checkS2() {
        try {
            if (s2 == null) {
                Registry r = LocateRegistry.getRegistry(s2Host, s2Port);
                s2 = (MenuService) r.lookup(Constants.SERVER2_NAME);
            }
            s2.ping();
            return true;
        } catch (Exception e) {
            s2 = null;
            return false;
        }
    }

    private boolean checkS3() {
        try {
            if (s3 == null) {
                Registry r = LocateRegistry.getRegistry(s3Host, s3Port);
                s3 = (OrderService) r.lookup(Constants.SERVER3_NAME);
            }
            s3.ping();
            return true;
        } catch (Exception e) {
            s3 = null;
            return false;
        }
    }

    private void notifyListener() {
        Consumer<ConnectionStatus> l = this.listener;
        if (l == null) {
            return;
        }
        String msg;
        if (s1Up && s2Up && s3Up) {
            msg = "Connected to all servers (S1, S2, S3).";
        } else {
            StringBuilder down = new StringBuilder();
            if (!s1Up) {
                down.append("Server 1 ");
            }
            if (!s2Up) {
                down.append("Server 2 ");
            }
            if (!s3Up) {
                down.append("Server 3 ");
            }
            msg = "Reconnecting to: " + down.toString().trim().replace(" ", ", ") + " (no restart needed)...";
        }
        l.accept(new ConnectionStatus(s1Up, s2Up, s3Up, msg));
    }

    public RestaurantService requireServer1() throws RemoteException {
        if (s1 == null && !checkS1()) {
            s1Up = false;
            notifyListener();
            throw new RemoteException("Server 1 is stopped or unreachable. Reconnecting automatically...");
        }
        return s1;
    }

    public MenuService requireServer2() throws RemoteException {
        if (s2 == null && !checkS2()) {
            s2Up = false;
            notifyListener();
            throw new RemoteException("Server 2 is stopped or unreachable. Reconnecting automatically...");
        }
        return s2;
    }

    public OrderService requireServer3() throws RemoteException {
        if (s3 == null && !checkS3()) {
            s3Up = false;
            notifyListener();
            throw new RemoteException("Server 3 is stopped or unreachable. Reconnecting automatically...");
        }
        return s3;
    }

    public void markS1Down() {
        s1 = null;
        s1Up = false;
        notifyListener();
    }

    public void markS2Down() {
        s2 = null;
        s2Up = false;
        notifyListener();
    }

    public void markS3Down() {
        s3 = null;
        s3Up = false;
        notifyListener();
    }
}
