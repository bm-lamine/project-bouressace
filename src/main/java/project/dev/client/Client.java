package project.dev.client;

import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import project.dev.common.Constants;

public final class Client {
    private static String s1Host = "localhost";
    private static int s1Port = Constants.SERVER1_PORT;
    private static String s2Host = "localhost";
    private static int s2Port = Constants.SERVER2_PORT;
    private static String s3Host = "localhost";
    private static int s3Port = Constants.SERVER3_PORT;

    public static void main(String[] args) {
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "5000");

        int windows = 1;
        String label = "Client 1";
        String publicHost = null;

        for (int i = 0; i < args.length; i++) {
            if ("--s1".equals(args[i]) && i + 1 < args.length) {
                String[] hp = args[++i].split(":");
                s1Host = hp[0];
                if (hp.length > 1) s1Port = Integer.parseInt(hp[1]);
            } else if ("--s2".equals(args[i]) && i + 1 < args.length) {
                String[] hp = args[++i].split(":");
                s2Host = hp[0];
                if (hp.length > 1) s2Port = Integer.parseInt(hp[1]);
            } else if ("--s3".equals(args[i]) && i + 1 < args.length) {
                String[] hp = args[++i].split(":");
                s3Host = hp[0];
                if (hp.length > 1) s3Port = Integer.parseInt(hp[1]);
            } else if ("--windows".equals(args[i]) && i + 1 < args.length) {
                windows = Math.max(1, Integer.parseInt(args[++i]));
            } else if ("--label".equals(args[i]) && i + 1 < args.length) {
                label = args[++i];
            } else if ("--host".equals(args[i]) && i + 1 < args.length) {
                publicHost = args[++i];
            }
        }
        if (publicHost != null && !publicHost.isBlank()) {
            System.setProperty("java.rmi.server.hostname", publicHost);
        }

        final int windowCount = windows;
        final String baseLabel = label;

        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
            }

            AtomicInteger openWindows = new AtomicInteger(windowCount);
            Runnable onClose = () -> {
                if (openWindows.decrementAndGet() <= 0) {
                    System.exit(0);
                }
            };

            for (int w = 0; w < windowCount; w++) {
                String winLabel = windowCount == 1 ? baseLabel : "Client " + (w + 1);
                RMIConnector connector = new RMIConnector(s1Host, s1Port, s2Host, s2Port, s3Host, s3Port);
                ClientFrame frame = new ClientFrame(winLabel, connector, onClose);
                frame.setLocation(60 + w * 40, 60 + w * 40);
                frame.setVisible(true);
            }
        });
    }
}
