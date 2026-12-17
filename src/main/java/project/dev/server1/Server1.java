package project.dev.server1;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import project.dev.common.Constants;

public class Server1 {
    public static void main(String[] args) throws RemoteException, InterruptedException, IOException {

        int port = Constants.SERVER1_PORT;
        Path dataDir = Paths.get("data", "server1");
        String publicHost = null;

        for (int i = 0; i < args.length; i++) {
            if ("--port".equals(args[i]) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            } else if ("--data".equals(args[i]) && i + 1 < args.length) {
                dataDir = Paths.get(args[++i]);
            } else if ("--host".equals(args[i]) && i + 1 < args.length) {
                publicHost = args[++i];
            }
        }

        if (publicHost != null && !publicHost.isBlank()) {
            System.setProperty("java.rmi.server.hostname", publicHost);
        }

        RestaurantServiceImpl service = new RestaurantServiceImpl(dataDir);
        Registry registry = LocateRegistry.createRegistry(port);
        registry.rebind(Constants.SERVER1_NAME, service);
        System.out.println("[Server1] Ready on port " + port + " (" + Constants.SERVER1_NAME
                           + "), data=" + dataDir.toAbsolutePath());
        Thread.currentThread().join();

    }
}
