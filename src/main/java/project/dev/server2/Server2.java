package project.dev.server2;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import project.dev.common.Constants;

public class Server2 {
    public static void main(String[] args) throws RemoteException, IOException {
        int port = Constants.SERVER2_PORT;
        Path dataDir = Paths.get("data", "server2");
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

        MenuServiceImpl service = new MenuServiceImpl(dataDir);
        Registry registry = LocateRegistry.createRegistry(port);
        registry.rebind(Constants.SERVER2_NAME, service);
        System.out.println("[Server2] Ready on port " + port + " (" + Constants.SERVER2_NAME
                           + "), data=" + dataDir.toAbsolutePath());
    }
}
