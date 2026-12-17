package project.dev.server2;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import project.dev.common.Constants;
import project.dev.common.Dish;
import project.dev.common.MenuService;
import project.dev.common.OrderException;
import project.dev.common.OrderItem;
import project.dev.common.PlaceholderImages;

/**
 * Server 2 implementation: manages menus and stock, acts as the sole authority
 * on prices, implements the 2PC participant (prepare/commit/release) with
 * 2-minute reservation expiry, and recovers state from its data folder.
 */
public class MenuServiceImpl extends UnicastRemoteObject implements MenuService {
    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private enum ResState {
        PREPARED,
        COMMITTED
    }

    private static final class Reservation {
        final long orderId;
        final long createdAtMillis;
        ResState state;
        Map<Integer, Integer> quantities; // dishId -> qty

        Reservation(long orderId, long createdAtMillis, ResState state, Map<Integer, Integer> quantities) {
            this.orderId = orderId;
            this.createdAtMillis = createdAtMillis;
            this.state = state;
            this.quantities = new LinkedHashMap<>(quantities);
        }
    }

    private static final class DishEntry {
        final int id;
        final int restaurantId;
        final String name;
        final double price;
        final String ingredients;
        int stock;
        final byte[] picture;

        DishEntry(int id, int restaurantId, String name, double price, String ingredients, int stock, byte[] picture) {
            this.id = id;
            this.restaurantId = restaurantId;
            this.name = name;
            this.price = price;
            this.ingredients = ingredients;
            this.stock = stock;
            this.picture = picture;
        }

        Dish toDto() {
            return new Dish(id, restaurantId, name, price, ingredients, stock, picture);
        }
    }

    private final Path dataDir;
    private final Path walFile;
    private final Path callsLog;
    private final Object stockLock = new Object();
    private final Object logLock = new Object();

    private final Map<Integer, DishEntry> dishes = new LinkedHashMap<>();
    private final Map<Long, Reservation> reservations = new LinkedHashMap<>();
    private final ScheduledExecutorService sweeper;

    public MenuServiceImpl(Path dataDir) throws RemoteException, IOException {
        super();
        this.dataDir = dataDir;
        Files.createDirectories(dataDir);
        Files.createDirectories(dataDir.resolve("images"));
        this.walFile = dataDir.resolve("stock_wal.log");
        this.callsLog = dataDir.resolve("calls.log");

        synchronized (stockLock) {
            seedIfEmpty();
            loadBaseDishes();
            replayWal();
            expireStaleReservationsLocked();
        }

        this.sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "server2-reservation-sweeper");
            t.setDaemon(true);
            return t;
        });
        this.sweeper.scheduleAtFixedRate(this::sweepExpired, 5, 5, TimeUnit.SECONDS);
    }

    private void seedIfEmpty() throws IOException {
        Path baseFile = dataDir.resolve("dishes_base.txt");
        if (Files.exists(baseFile)) {
            return;
        }
        List<DishEntry> seed = new ArrayList<>();
        // Restaurant 1: El Bahia Grill (Delivery only)
        seed.add(new DishEntry(101, 1, "Mechoui Mixte", 1400, "Lamb, merguez, grilled peppers, bread", 50,
                               PlaceholderImages.png("Mechoui Mixte", 200, 120, 10)));
        seed.add(new DishEntry(102, 1, "Chakhchoukha Guelmia", 850, "Semolina sheets, lamb sauce, chickpeas", 50,
                               PlaceholderImages.png("Chakhchoukha", 200, 120, 35)));
        seed.add(new DishEntry(103, 1, "Chorba Frik", 450, "Cracked wheat, beef, coriander, tomato", 60,
                               PlaceholderImages.png("Chorba Frik", 200, 120, 60)));
        seed.add(new DishEntry(104, 1, "Tajine Zitoune", 950, "Chicken, green olives, carrots, saffron", 15,
                               PlaceholderImages.png("Tajine Zitoune", 200, 120, 85)));

        // Restaurant 2: Dar El Bey (At-site pickup only)
        seed.add(new DishEntry(201, 2, "Couscous Royal", 1100, "Semolina, lamb, chicken, seasonal veggies", 50,
                               PlaceholderImages.png("Couscous Royal", 200, 120, 120)));
        seed.add(new DishEntry(202, 2, "Rechta Algeroise", 900, "Fresh noodles, chicken, turnips, cinnamon", 40,
                               PlaceholderImages.png("Rechta", 200, 120, 145)));
        seed.add(new DishEntry(203, 2, "Bourak Viande", 350, "Crispy pastry, minced beef, parsley, egg", 80,
                               PlaceholderImages.png("Bourak", 200, 120, 170)));
        seed.add(new DishEntry(204, 2, "Kalb El Louz", 300, "Semolina, almonds, orange blossom syrup", 45,
                               PlaceholderImages.png("Kalb El Louz", 200, 120, 195)));

        // Restaurant 3: Table de Guelma (Both, no delivery fee)
        seed.add(new DishEntry(301, 3, "Tacos Poulet", 650, "Grilled chicken, fries, cheese sauce", 100,
                               PlaceholderImages.png("Tacos Poulet", 200, 120, 210)));
        seed.add(new DishEntry(302, 3, "Pizza Margherita", 700, "Tomato sauce, mozzarella, fresh basil", 100,
                               PlaceholderImages.png("Pizza Margherita", 200, 120, 235)));
        seed.add(new DishEntry(303, 3, "Escalope Grille", 950, "Marinated chicken breast, rice, salad", 80,
                               PlaceholderImages.png("Escalope Grille", 200, 120, 260)));
        seed.add(new DishEntry(304, 3, "Tiramisu Maison", 400, "Mascarpone, espresso, cocoa", 50,
                               PlaceholderImages.png("Tiramisu", 200, 120, 285)));

        // Restaurant 4: Royal Seybouse (Both, fee 250 DA, min order 1000 DA)
        seed.add(new DishEntry(401, 4, "Filet de Boeuf", 1800, "Beef tenderloin, pepper sauce, mashed potato", 40,
                               PlaceholderImages.png("Filet de Boeuf", 200, 120, 300)));
        seed.add(new DishEntry(402, 4, "Dorade Grillée", 1600, "Whole sea bream, lemon, herbs, veggies", 35,
                               PlaceholderImages.png("Dorade Grillee", 200, 120, 325)));
        seed.add(new DishEntry(403, 4, "Salade Cesar", 600, "Romaine, grilled chicken, parmesan, croutons", 60,
                               PlaceholderImages.png("Salade Cesar", 200, 120, 340)));
        seed.add(new DishEntry(404, 4, "Fondant Chocolat", 450, "Dark chocolate cake, vanilla ice cream", 50,
                               PlaceholderImages.png("Fondant Chocolat", 200, 120, 355)));

        // Restaurant 5: Ksar Hammam (At-site pickup only, 09:00 - 15:00)
        seed.add(new DishEntry(501, 5, "Mhadjeb Chaud", 250, "Flatbread, spiced tomato-onion filling", 70,
                               PlaceholderImages.png("Mhadjeb", 200, 120, 40)));
        seed.add(new DishEntry(502, 5, "Kesra et Lben", 300, "Traditional semolina bread, fermented milk", 60,
                               PlaceholderImages.png("Kesra et Lben", 200, 120, 65)));
        seed.add(new DishEntry(503, 5, "Shakshouka", 450, "Peppers, tomatoes, eggs, olive oil", 50,
                               PlaceholderImages.png("Shakshouka", 200, 120, 90)));
        seed.add(new DishEntry(504, 5, "The a la Menthe", 150, "Green tea, fresh mint, pine nuts", 100,
                               PlaceholderImages.png("The Menthe", 200, 120, 115)));

        try (BufferedWriter w = Files.newBufferedWriter(baseFile, StandardCharsets.UTF_8)) {
            w.write("# id|restaurantId|name|price|ingredients|initialStock|imageFile\n");
            for (DishEntry d : seed) {
                String imgName = "dish_" + d.id + ".png";
                Files.write(dataDir.resolve("images").resolve(imgName), d.picture);
                w.write(d.id + "|" + d.restaurantId + "|" + d.name + "|" + d.price + "|"
                        + d.ingredients + "|" + d.stock + "|" + imgName + "\n");
            }
        }
    }

    private void loadBaseDishes() throws IOException {
        dishes.clear();
        Path baseFile = dataDir.resolve("dishes_base.txt");
        try (BufferedReader r = Files.newBufferedReader(baseFile, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\\|");
                int id = Integer.parseInt(parts[0].trim());
                int restaurantId = Integer.parseInt(parts[1].trim());
                String name = parts[2].trim();
                double price = Double.parseDouble(parts[3].trim());
                String ingredients = parts[4].trim();
                int stock = Integer.parseInt(parts[5].trim());
                Path imgPath = dataDir.resolve("images").resolve(parts[6].trim());
                byte[] img = Files.exists(imgPath)
                    ? Files.readAllBytes(imgPath)
                    : PlaceholderImages.png(name, 200, 120, id);
                dishes.put(id, new DishEntry(id, restaurantId, name, price, ingredients, stock, img));
            }
        }
    }

    private void replayWal() throws IOException {
        reservations.clear();
        if (!Files.exists(walFile)) {
            return;
        }
        List<String> lines = Files.readAllLines(walFile, StandardCharsets.UTF_8);
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] p = line.split("\\|");
            String op = p[0];
            long orderId = Long.parseLong(p[1]);
            long ts = Long.parseLong(p[2]);
            if ("PREPARE".equals(op)) {
                Map<Integer, Integer> qtyMap = parseQuantities(p[3]);
                if (!reservations.containsKey(orderId)) {
                    for (Map.Entry<Integer, Integer> e : qtyMap.entrySet()) {
                        DishEntry d = dishes.get(e.getKey());
                        if (d != null) {
                            d.stock -= e.getValue();
                        }
                    }
                    reservations.put(orderId, new Reservation(orderId, ts, ResState.PREPARED, qtyMap));
                }
            } else if ("COMMIT".equals(op)) {
                Reservation res = reservations.get(orderId);
                if (res != null) {
                    res.state = ResState.COMMITTED;
                }
            } else if ("RELEASE".equals(op) || "EXPIRE".equals(op)) {
                Reservation res = reservations.get(orderId);
                if (res != null && res.state == ResState.PREPARED) {
                    for (Map.Entry<Integer, Integer> e : res.quantities.entrySet()) {
                        DishEntry d = dishes.get(e.getKey());
                        if (d != null) {
                            d.stock += e.getValue();
                        }
                    }
                    reservations.remove(orderId);
                }
            } else if ("EDIT".equals(op)) {
                Reservation res = reservations.get(orderId);
                if (res != null && res.state == ResState.COMMITTED) {
                    Map<Integer, Integer> newMap = parseQuantities(p[3]);
                    applyDeltaLocked(res.quantities, newMap);
                    res.quantities = new LinkedHashMap<>(newMap);
                }
            }
        }
    }

    private void applyDeltaLocked(Map<Integer, Integer> oldMap, Map<Integer, Integer> newMap) {
        Set<Integer> allIds = new HashSet<>(oldMap.keySet());
        allIds.addAll(newMap.keySet());
        for (int dishId : allIds) {
            int oldQ = oldMap.getOrDefault(dishId, 0);
            int newQ = newMap.getOrDefault(dishId, 0);
            int delta = newQ - oldQ;
            DishEntry d = dishes.get(dishId);
            if (d != null) {
                d.stock -= delta;
            }
        }
    }

    private static Map<Integer, Integer> parseQuantities(String encoded) {
        Map<Integer, Integer> map = new LinkedHashMap<>();
        if (encoded == null || encoded.isBlank()) {
            return map;
        }
        for (String pair : encoded.split(",")) {
            String[] kv = pair.split(":");
            map.put(Integer.parseInt(kv[0]), Integer.parseInt(kv[1]));
        }
        return map;
    }

    private static String encodeQuantities(Map<Integer, Integer> map) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, Integer> e : map.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append(',');
            }
            sb.append(e.getKey()).append(':').append(e.getValue());
        }
        return sb.toString();
    }

    private void appendWal(String record) {
        try (FileChannel ch = FileChannel.open(walFile,
                                               StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            byte[] bytes = (record + System.lineSeparator()).getBytes(StandardCharsets.UTF_8);
            ByteBuffer buf = ByteBuffer.wrap(bytes);
            while (buf.hasRemaining()) {
                ch.write(buf);
            }
            ch.force(true);
        } catch (IOException e) {
            throw new RuntimeException("Failed to persist stock WAL", e);
        }
    }

    private void logCall(String method, String details) {
        String entry = TS_FMT.format(LocalDateTime.now()) + " | " + method + " | " + details + System.lineSeparator();
        synchronized (logLock) {
            try {
                Files.writeString(callsLog, entry, StandardCharsets.UTF_8,
                                  StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                System.err.println("[Server2] Failed to write call log: " + e.getMessage());
            }
        }
    }

    private void sweepExpired() {
        synchronized (stockLock) {
            expireStaleReservationsLocked();
        }
    }

    private void expireStaleReservationsLocked() {
        long now = System.currentTimeMillis();
        long ttlMillis = Constants.RESERVATION_TTL_SECONDS * 1000L;
        List<Long> expired = new ArrayList<>();
        for (Reservation r : reservations.values()) {
            if (r.state == ResState.PREPARED && (now - r.createdAtMillis) >= ttlMillis) {
                expired.add(r.orderId);
            }
        }
        for (long orderId : expired) {
            Reservation r = reservations.remove(orderId);
            for (Map.Entry<Integer, Integer> e : r.quantities.entrySet()) {
                DishEntry d = dishes.get(e.getKey());
                if (d != null) {
                    d.stock += e.getValue();
                }
            }
            appendWal("EXPIRE|" + orderId + "|" + now);
            System.out.println("[Server2] Released expired reservation for order #" + orderId);
        }
    }

    @Override
    public void ping() throws RemoteException {
        logCall("ping", "ok");
    }

    @Override
    public List<Dish> getMenu(int restaurantId) throws RemoteException, OrderException {
        logCall("getMenu", "restaurantId=" + restaurantId);
        List<Dish> list = new ArrayList<>();
        synchronized (stockLock) {
            expireStaleReservationsLocked();
            for (DishEntry d : dishes.values()) {
                if (d.restaurantId == restaurantId) {
                    list.add(d.toDto());
                }
            }
        }
        if (list.isEmpty()) {
            throw new OrderException("No menu found for restaurant #" + restaurantId + ".");
        }
        return Collections.unmodifiableList(list);
    }

    @Override
    public Dish getDish(int dishId) throws RemoteException, OrderException {
        logCall("getDish", "dishId=" + dishId);
        synchronized (stockLock) {
            expireStaleReservationsLocked();
            DishEntry d = dishes.get(dishId);
            if (d == null) {
                throw new OrderException("Dish #" + dishId + " does not exist.");
            }
            return d.toDto();
        }
    }

    @Override
    public Map<Integer, Integer> getStockSnapshot() throws RemoteException {
        logCall("getStockSnapshot", "all");
        Map<Integer, Integer> snap = new LinkedHashMap<>();
        synchronized (stockLock) {
            expireStaleReservationsLocked();
            for (DishEntry d : dishes.values()) {
                snap.put(d.id, d.stock);
            }
        }
        return snap;
    }

    @Override
    public boolean prepare(long orderId, List<OrderItem> items) throws RemoteException, OrderException {
        logCall("prepare", "orderId=" + orderId + ", items=" + (items == null ? 0 : items.size()));
        if (items == null || items.isEmpty()) {
            throw new OrderException("Please select at least one dish.");
        }
        synchronized (stockLock) {
            expireStaleReservationsLocked();
            Reservation existing = reservations.get(orderId);
            if (existing != null) {
                // Idempotent retry
                return true;
            }

            Map<Integer, Integer> requested = new LinkedHashMap<>();
            for (OrderItem item : items) {
                if (item.quantity < Constants.MIN_QUANTITY || item.quantity > Constants.MAX_QUANTITY) {
                    throw new OrderException("Quantity for each dish must be between "
                                             + Constants.MIN_QUANTITY + " and " + Constants.MAX_QUANTITY + ".");
                }
                DishEntry d = dishes.get(item.dishId);
                if (d == null) {
                    throw new OrderException("Dish #" + item.dishId + " does not exist.");
                }
                int sum = requested.getOrDefault(item.dishId, 0) + item.quantity;
                if (sum > Constants.MAX_QUANTITY) {
                    throw new OrderException("Total quantity for " + d.name + " cannot exceed "
                                             + Constants.MAX_QUANTITY + ".");
                }
                requested.put(item.dishId, sum);
            }

            // Validate stock for all dishes before mutating any of them.
            for (Map.Entry<Integer, Integer> e : requested.entrySet()) {
                DishEntry d = dishes.get(e.getKey());
                if (d.stock < e.getValue()) {
                    throw new OrderException("Not enough stock for " + d.name
                                             + " (requested " + e.getValue() + ", available " + d.stock + ").");
                }
            }

            // Deduct stock and record PREPARED reservation.
            for (Map.Entry<Integer, Integer> e : requested.entrySet()) {
                dishes.get(e.getKey()).stock -= e.getValue();
            }
            long now = System.currentTimeMillis();
            reservations.put(orderId, new Reservation(orderId, now, ResState.PREPARED, requested));
            appendWal("PREPARE|" + orderId + "|" + now + "|" + encodeQuantities(requested));
            return true;
        }
    }

    @Override
    public void commit(long orderId) throws RemoteException, OrderException {
        logCall("commit", "orderId=" + orderId);
        synchronized (stockLock) {
            expireStaleReservationsLocked();
            Reservation res = reservations.get(orderId);
            if (res == null) {
                throw new OrderException("Reservation for order #" + orderId
                                         + " has expired (2-minute limit) or does not exist.");
            }
            if (res.state == ResState.COMMITTED) {
                return; // Idempotent
            }
            res.state = ResState.COMMITTED;
            appendWal("COMMIT|" + orderId + "|" + System.currentTimeMillis());
        }
    }

    @Override
    public void release(long orderId) throws RemoteException {
        logCall("release", "orderId=" + orderId);
        synchronized (stockLock) {
            Reservation res = reservations.get(orderId);
            if (res == null || res.state != ResState.PREPARED) {
                return; // Idempotent; never roll back an already committed order
            }
            for (Map.Entry<Integer, Integer> e : res.quantities.entrySet()) {
                DishEntry d = dishes.get(e.getKey());
                if (d != null) {
                    d.stock += e.getValue();
                }
            }
            reservations.remove(orderId);
            appendWal("RELEASE|" + orderId + "|" + System.currentTimeMillis());
        }
    }

    @Override
    public boolean hasActiveReservation(long orderId) throws RemoteException {
        logCall("hasActiveReservation", "orderId=" + orderId);
        synchronized (stockLock) {
            expireStaleReservationsLocked();
            return reservations.containsKey(orderId);
        }
    }

    @Override
    public void editReservation(long orderId, List<OrderItem> newItems) throws RemoteException, OrderException {
        logCall("editReservation", "orderId=" + orderId);
        if (newItems == null || newItems.isEmpty()) {
            throw new OrderException("Order must keep at least one dish.");
        }
        synchronized (stockLock) {
            expireStaleReservationsLocked();
            Reservation res = reservations.get(orderId);
            if (res == null || res.state != ResState.COMMITTED) {
                throw new OrderException("Order #" + orderId + " is not committed and cannot be edited.");
            }

            Map<Integer, Integer> newMap = new LinkedHashMap<>();
            Integer restaurantId = null;
            for (OrderItem item : newItems) {
                if (item.quantity < Constants.MIN_QUANTITY || item.quantity > Constants.MAX_QUANTITY) {
                    throw new OrderException("Quantity must be between "
                                             + Constants.MIN_QUANTITY + " and " + Constants.MAX_QUANTITY + ".");
                }
                DishEntry d = dishes.get(item.dishId);
                if (d == null) {
                    throw new OrderException("Dish #" + item.dishId + " does not exist.");
                }
                if (restaurantId == null) {
                    restaurantId = d.restaurantId;
                } else if (restaurantId != d.restaurantId) {
                    throw new OrderException("All dishes in an order must belong to the same restaurant.");
                }
                int sum = newMap.getOrDefault(item.dishId, 0) + item.quantity;
                if (sum > Constants.MAX_QUANTITY) {
                    throw new OrderException("Quantity for " + d.name + " cannot exceed " + Constants.MAX_QUANTITY + ".");
                }
                newMap.put(item.dishId, sum);
            }

            // Also confirm restaurant matches existing reservation's restaurant.
            if (!res.quantities.isEmpty()) {
                int existingDishId = res.quantities.keySet().iterator().next();
                DishEntry existingDish = dishes.get(existingDishId);
                if (existingDish != null && restaurantId != null && existingDish.restaurantId != restaurantId) {
                    throw new OrderException("Edited dishes must belong to the same restaurant.");
                }
            }

            if (newMap.equals(res.quantities)) {
                return; // Idempotent
            }

            // Check stock for any positive deltas first (atomic all-or-nothing).
            Map<Integer, Integer> oldMap = res.quantities;
            Set<Integer> allIds = new HashSet<>(oldMap.keySet());
            allIds.addAll(newMap.keySet());
            for (int dishId : allIds) {
                int delta = newMap.getOrDefault(dishId, 0) - oldMap.getOrDefault(dishId, 0);
                if (delta > 0) {
                    DishEntry d = dishes.get(dishId);
                    if (d.stock < delta) {
                        throw new OrderException("Not enough stock for " + d.name
                                                 + " (need " + delta + " more, available " + d.stock + ").");
                    }
                }
            }

            applyDeltaLocked(oldMap, newMap);
            res.quantities = newMap;
            appendWal("EDIT|" + orderId + "|" + System.currentTimeMillis() + "|" + encodeQuantities(newMap));
        }
    }
}
