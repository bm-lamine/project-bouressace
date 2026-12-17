package project.dev.server1;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import project.dev.common.DeliveryPolicy;
import project.dev.common.OrderException;
import project.dev.common.PlaceholderImages;
import project.dev.common.Restaurant;
import project.dev.common.RestaurantService;

public class RestaurantServiceImpl extends UnicastRemoteObject implements RestaurantService {
    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final Path dataDir;
    private final Path callsLog;
    private final Map<Integer, Restaurant> restaurants = new LinkedHashMap<>();
    private final Object logLock = new Object();

    public RestaurantServiceImpl(Path dataDir) throws RemoteException, IOException {
        super();
        this.dataDir = dataDir;
        Files.createDirectories(dataDir);
        Files.createDirectories(dataDir.resolve("images"));
        this.callsLog = dataDir.resolve("calls.log");
        seedIfEmpty();
        loadRestaurants();
    }

    private void seedIfEmpty() throws IOException {
        Path dbFile = dataDir.resolve("restaurants.txt");
        if (Files.exists(dbFile)) {
            return;
        }
        List<Restaurant> defaults = new ArrayList<>();
        defaults.add(new Restaurant(
            1,
            "El Bahia Grill",
            "Rue 1er Novembre 1954, Guelma",
            LocalTime.of(0, 0),
            LocalTime.of(0, 0),
            DeliveryPolicy.DELIVERY_ONLY,
            0.0,
            0.0,
            PlaceholderImages.png("El Bahia Grill", 260, 140, 15)));
        defaults.add(new Restaurant(
            2,
            "Dar El Bey",
            "Place du 8 Mai 1945, Guelma",
            LocalTime.of(0, 0),
            LocalTime.of(0, 0),
            DeliveryPolicy.PICKUP_ONLY,
            0.0,
            0.0,
            PlaceholderImages.png("Dar El Bey", 260, 140, 110)));
        defaults.add(new Restaurant(
            3,
            "Table de Guelma",
            "Boulevard Souidani Boudjemaa, Guelma",
            LocalTime.of(0, 0),
            LocalTime.of(0, 0),
            DeliveryPolicy.BOTH,
            0.0,
            0.0,
            PlaceholderImages.png("Table de Guelma", 260, 140, 205)));
        defaults.add(new Restaurant(
            4,
            "Royal Seybouse",
            "Cite 19 Juin, Guelma",
            LocalTime.of(0, 0),
            LocalTime.of(0, 0),
            DeliveryPolicy.BOTH_WITH_FEE,
            250.0,
            1000.0,
            PlaceholderImages.png("Royal Seybouse", 260, 140, 310)));
        defaults.add(new Restaurant(
            5,
            "Ksar Hammam",
            "Route de Hammam Debagh, Guelma",
            LocalTime.of(9, 0),
            LocalTime.of(15, 0),
            DeliveryPolicy.PICKUP_ONLY,
            0.0,
            0.0,
            PlaceholderImages.png("Ksar Hammam", 260, 140, 45)));

        try (BufferedWriter writer = Files.newBufferedWriter(dbFile, StandardCharsets.UTF_8)) {
            writer.write("# id|name|address|open|close|policy|deliveryFee|minOrder|imageFile\n");
            for (Restaurant r : defaults) {
                String imgName = "restaurant_" + r.id + ".png";
                Files.write(dataDir.resolve("images").resolve(imgName), r.picture);
                writer.write(r.id + "|" + r.name + "|" + r.address + "|"
                             + r.openingTime + "|" + r.closingTime + "|"
                             + r.deliveryPolicy.name() + "|" + r.deliveryFee + "|"
                             + r.minimumOrderAmount + "|" + imgName + "\n");
            }
        }
    }

    private void loadRestaurants() throws IOException {
        Path dbFile = dataDir.resolve("restaurants.txt");
        restaurants.clear();
        try (BufferedReader reader = Files.newBufferedReader(dbFile, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\\|");
                int id = Integer.parseInt(parts[0].trim());
                String name = parts[1].trim();
                String address = parts[2].trim();
                LocalTime open = LocalTime.parse(parts[3].trim());
                LocalTime close = LocalTime.parse(parts[4].trim());
                DeliveryPolicy policy = DeliveryPolicy.valueOf(parts[5].trim());
                double fee = Double.parseDouble(parts[6].trim());
                double minOrder = Double.parseDouble(parts[7].trim());
                Path imgPath = dataDir.resolve("images").resolve(parts[8].trim());
                byte[] img = Files.exists(imgPath)
                    ? Files.readAllBytes(imgPath)
                    : PlaceholderImages.png(name, 260, 140, id * 50);
                restaurants.put(id, new Restaurant(id, name, address, open, close, policy, fee, minOrder, img));
            }
        }
    }

    private void logCall(String method, String details) {
        String entry = TS_FMT.format(LocalDateTime.now()) + " | " + method + " | " + details + System.lineSeparator();
        synchronized (logLock) {
            try {
                Files.writeString(callsLog, entry, StandardCharsets.UTF_8,
                                  StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                System.err.println("[Server1] Failed to write call log: " + e.getMessage());
            }
        }
    }

    @Override
    public void ping() throws RemoteException {
        logCall("ping", "ok");
    }

    @Override
    public List<Restaurant> searchRestaurants(String nameFilter, boolean openNowOnly) throws RemoteException {
        String filter = nameFilter == null ? "" : nameFilter.trim().toLowerCase(Locale.ROOT);
        LocalTime now = LocalTime.now();
        logCall("searchRestaurants", "filter=\"" + filter + "\", openNowOnly=" + openNowOnly + ", time=" + now);
        List<Restaurant> result = new ArrayList<>();
        for (Restaurant r : restaurants.values()) {
            if (!filter.isEmpty() && !r.name.toLowerCase(Locale.ROOT).contains(filter)) {
                continue;
            }
            if (openNowOnly && !r.isOpenAt(now)) {
                continue;
            }
            result.add(r);
        }
        return Collections.unmodifiableList(result);
    }

    @Override
    public Restaurant getRestaurant(int restaurantId) throws RemoteException, OrderException {
        logCall("getRestaurant", "id=" + restaurantId);
        Restaurant r = restaurants.get(restaurantId);
        if (r == null) {
            throw new OrderException("Restaurant #" + restaurantId + " not found.");
        }
        return r;
    }

    @Override
    public boolean isOpen(int restaurantId, LocalTime time) throws RemoteException, OrderException {
        logCall("isOpen", "id=" + restaurantId + ", time=" + time);
        Restaurant r = restaurants.get(restaurantId);
        if (r == null) {
            throw new OrderException("Restaurant #" + restaurantId + " not found.");
        }
        LocalTime check = time != null ? time : LocalTime.now();
        return r.isOpenAt(check);
    }
}
