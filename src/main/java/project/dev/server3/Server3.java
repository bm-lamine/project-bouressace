package project.dev.server3;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import project.dev.common.Constants;

public class Server3 {
    public static void main(String[] args) throws RemoteException, IOException {
        // Ensure unreachable client callbacks time out quickly without stalling Server 3.
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "3000");

        int port = Constants.SERVER3_PORT;
        Path dataDir = Paths.get("data", "server3");
        String s1Host = "localhost";
        int s1Port = Constants.SERVER1_PORT;
        String s2Host = "localhost";
        int s2Port = Constants.SERVER2_PORT;
        String publicHost = null;

        for (int i = 0; i < args.length; i++) {
            if ("--port".equals(args[i]) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            } else if ("--data".equals(args[i]) && i + 1 < args.length) {
                dataDir = Paths.get(args[++i]);
            } else if ("--host".equals(args[i]) && i + 1 < args.length) {
                publicHost = args[++i];
            } else if ("--upstreams".equals(args[i]) && i + 1 < args.length) {
                String[] pairs = args[++i].split(",");
                if (pairs.length >= 1) {
                    String[] hp = pairs[0].trim().split(":");
                    s1Host = hp[0];
                    if (hp.length > 1) {
                        s1Port = Integer.parseInt(hp[1]);
                    }
                }
                if (pairs.length >= 2) {
                    String[] hp = pairs[1].trim().split(":");
                    s2Host = hp[0];
                    if (hp.length > 1) {
                        s2Port = Integer.parseInt(hp[1]);
                    }
                }
            }
        }
        if (publicHost != null && !publicHost.isBlank()) {
            System.setProperty("java.rmi.server.hostname", publicHost);
        }

        OrderServiceImpl service = new OrderServiceImpl(dataDir, s1Host, s1Port, s2Host, s2Port);
        Registry registry = LocateRegistry.createRegistry(port);
        registry.rebind(Constants.SERVER3_NAME, service);
        System.out.println("[Server3] Ready on port " + port + " (" + Constants.SERVER3_NAME
                           + "), upstreams=" + s1Host + ":" + s1Port + "," + s2Host + ":" + s2Port
                           + ", data=" + dataDir.toAbsolutePath());
    }
}

