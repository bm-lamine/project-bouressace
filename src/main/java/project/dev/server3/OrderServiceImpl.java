package project.dev.server3;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import javax.naming.ServiceUnavailableException;
import project.dev.common.ClientCallback;
import project.dev.common.Constants;
import project.dev.common.Dish;
import project.dev.common.EatingOption;
import project.dev.common.Feedback;
import project.dev.common.MenuService;
import project.dev.common.OrderDraft;
import project.dev.common.OrderException;
import project.dev.common.OrderItem;
import project.dev.common.OrderRecord;
import project.dev.common.OrderService;
import project.dev.common.OrderStatus;
import project.dev.common.OrderSummary;
import project.dev.common.Restaurant;
import project.dev.common.RestaurantService;
import project.dev.common.StatusUpdate;


public class OrderServiceImpl extends UnicastRemoteObject implements OrderService {
    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern NAME_PATTERN = Pattern.compile("^[\\p{L}][\\p{L} '\\-]{1,79}$");
    private static final Pattern ALGERIAN_PHONE_PATTERN =
            Pattern.compile("^(0[567]\\d{8}|\\+213[567]\\d{8}|00213[567]\\d{8})$");

    private static final class WalEntry {
        final long orderId;
        String phase; // PREPARE, COMMIT_DECISION, COMMITTED, ROLLBACK
        long placedAtMillis;
        String clientLabel;
        int restaurantId;
        String restaurantName;
        String fullName;
        String phone;
        EatingOption eatingOption;
        String deliveryAddress;
        LocalTime arrivalTime;
        double deliveryFee;
        double total;
        List<OrderItem> items;
        Feedback feedback;

        WalEntry(long orderId) {
            this.orderId = orderId;
        }
    }

    private final Path dataDir;
    private final Path walFile;
    private final Path ordersLogFile;
    private final Path callsLogFile;

    private final String s1Host;
    private final int s1Port;
    private final String s2Host;
    private final int s2Port;

    private volatile RestaurantService restaurantService;
    private volatile MenuService menuService;
    private final Object upstreamLock = new Object();

    private final Object walLock = new Object();
    private final Object ordersLogLock = new Object();
    private final Object callLogLock = new Object();
    private final Object stateLock = new Object();

    private final AtomicLong nextOrderId = new AtomicLong(1000L);
    private final AtomicInteger successfulOrderCount = new AtomicInteger(0);
    private final AtomicInteger orderLogRecordCount = new AtomicInteger(0);

    private final Map<Long, OrderRecord> orders = new ConcurrentHashMap<>();
    private final Map<String, Integer> completedOrdersByPhone = new ConcurrentHashMap<>();
    private final Map<Long, ClientCallback> callbacks = new ConcurrentHashMap<>();

    private final ExecutorService callbackExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "server3-callback");
        t.setDaemon(true);
        return t;
    });

    private final ScheduledExecutorService statusScheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "server3-status");
        t.setDaemon(true);
        return t;
    });

    public OrderServiceImpl(Path dataDir, String s1Host, int s1Port, String s2Host, int s2Port)
            throws RemoteException, IOException {
        super();
        this.dataDir = dataDir;
        Files.createDirectories(dataDir);
        this.walFile = dataDir.resolve("wal.log");
        this.ordersLogFile = dataDir.resolve("orders.log");
        this.callsLogFile = dataDir.resolve("calls.log");
        this.s1Host = s1Host;
        this.s1Port = s1Port;
        this.s2Host = s2Host;
        this.s2Port = s2Port;

        recoverState();
    }

    // ------------------------------------------------------------------
    // Upstream discovery + auto-reconnect
    // ------------------------------------------------------------------

    private RestaurantService getServer1() throws ServiceUnavailableException {
        RestaurantService svc = restaurantService;
        if (svc != null) {
            return svc;
        }
        synchronized (upstreamLock) {
            if (restaurantService == null) {
                try {
                    Registry reg = LocateRegistry.getRegistry(s1Host, s1Port);
                    restaurantService = (RestaurantService) reg.lookup(Constants.SERVER1_NAME);
                } catch (RemoteException | NotBoundException e) {
                    throw new ServiceUnavailableException(
                        "Server 1 (restaurants at " + s1Host + ":" + s1Port + ") is currently unavailable.");
                }
            }
            return restaurantService;
        }
    }

    private MenuService getServer2() throws ServiceUnavailableException {
        MenuService svc = menuService;
        if (svc != null) {
            return svc;
        }
        synchronized (upstreamLock) {
            if (menuService == null) {
                try {
                    Registry reg = LocateRegistry.getRegistry(s2Host, s2Port);
                    menuService = (MenuService) reg.lookup(Constants.SERVER2_NAME);
                } catch (RemoteException | NotBoundException e) {
                    throw new ServiceUnavailableException(
                        "Server 2 (menus & stock at " + s2Host + ":" + s2Port + ") is currently unavailable.");
                }
            }
            return menuService;
        }
    }

    private void resetServer1() {
        restaurantService = null;
    }

    private void resetServer2() {
        menuService = null;
    }

    // ------------------------------------------------------------------
    // Recovery from wal.log + orders.log
    // ------------------------------------------------------------------

    private void recoverState() throws IOException {
        Map<Long, WalEntry> walMap = new LinkedHashMap<>();
        long maxId = 1000L;

        if (Files.exists(walFile)) {
            List<String> lines = Files.readAllLines(walFile, StandardCharsets.UTF_8);
            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty()) {
                    continue;
                }
                String[] p = line.split("\\|", -1);
                String op = p[0];
                long id = Long.parseLong(p[1]);
                if (id > maxId) {
                    maxId = id;
                }
                WalEntry entry = walMap.computeIfAbsent(id, WalEntry::new);
                if ("PREPARE".equals(op)) {
                    entry.phase = "PREPARE";
                    entry.placedAtMillis = Long.parseLong(p[2]);
                    entry.clientLabel = b64dec(p[3]);
                    entry.restaurantId = Integer.parseInt(p[4]);
                    entry.restaurantName = b64dec(p[5]);
                    entry.fullName = b64dec(p[6]);
                    entry.phone = p[7];
                    entry.eatingOption = EatingOption.valueOf(p[8]);
                    entry.deliveryAddress = p[9].isEmpty() ? null : b64dec(p[9]);
                    entry.arrivalTime = p[10].isEmpty() ? null : LocalTime.parse(p[10]);
                    entry.deliveryFee = Double.parseDouble(p[11]);
                    entry.total = Double.parseDouble(p[12]);
                    entry.items = decodeItems(p[13]);
                } else if ("COMMIT_DECISION".equals(op)) {
                    entry.phase = "COMMIT_DECISION";
                } else if ("COMMITTED".equals(op)) {
                    entry.phase = "COMMITTED";
                } else if ("ROLLBACK".equals(op)) {
                    entry.phase = "ROLLBACK";
                } else if ("EDIT".equals(op)) {
                    entry.deliveryFee = Double.parseDouble(p[3]);
                    entry.total = Double.parseDouble(p[4]);
                    entry.items = decodeItems(p[5]);
                } else if ("FEEDBACK".equals(op)) {
                    entry.feedback = Feedback.valueOf(p[3]);
                }
            }
        }
        nextOrderId.set(maxId);

        // Count existing logical records in orders.log and detect already-logged order IDs
        List<Long> loggedOrderIds = new ArrayList<>();
        int logRecords = 0;
        if (Files.exists(ordersLogFile)) {
            for (String line : Files.readAllLines(ordersLogFile, StandardCharsets.UTF_8)) {
                if (line.contains("Order ID: ")) {
                    int idx = line.indexOf("Order ID: ") + "Order ID: ".length();
                    int end = line.indexOf(' ', idx);
                    if (end > idx && !line.contains("[EDIT]") && !line.contains("[FEEDBACK]")) {
                        try {
                            loggedOrderIds.add(Long.parseLong(line.substring(idx, end).trim()));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                if ("---".equals(line.trim())) {
                    logRecords++;
                }
            }
        }
        orderLogRecordCount.set(logRecords);

        // Reconstruct committed orders and resolve any incomplete 2PC transactions
        for (WalEntry entry : walMap.values()) {
            if ("COMMITTED".equals(entry.phase)) {
                if (!loggedOrderIds.contains(entry.orderId)) {
                    appendOrderRecordToFile(toOrderRecord(entry, OrderStatus.CONFIRMED));
                    loggedOrderIds.add(entry.orderId);
                }
                registerRecoveredOrder(entry);
            } else if ("COMMIT_DECISION".equals(entry.phase)) {
                // Crashed between decision and finishing phase 2: complete if Server 2 still holds reservation
                try {
                    MenuService s2 = getServer2();
                    if (s2.hasActiveReservation(entry.orderId)) {
                        s2.commit(entry.orderId);
                        if (!loggedOrderIds.contains(entry.orderId)) {
                            appendOrderRecordToFile(toOrderRecord(entry, OrderStatus.CONFIRMED));
                            loggedOrderIds.add(entry.orderId);
                        }
                        appendWal("COMMITTED|" + entry.orderId + "|" + System.currentTimeMillis());
                        registerRecoveredOrder(entry);
                        System.out.println("[Server3 Recovery] Completed in-flight order #" + entry.orderId);
                    } else {
                        appendWal("ROLLBACK|" + entry.orderId + "|" + System.currentTimeMillis());
                        System.out.println("[Server3 Recovery] Reservation expired for #" + entry.orderId + "; rolled back.");
                    }
                } catch (Exception e) {
                    System.err.println("[Server3 Recovery] Deferred recovery for #" + entry.orderId
                                       + " (Server 2 unreachable: " + e.getMessage() + ")");
                }
            } else if ("PREPARE".equals(entry.phase)) {
                // Crashed before commit decision: always roll back
                try {
                    getServer2().release(entry.orderId);
                } catch (Exception e) {
                    System.err.println("[Server3 Recovery] Could not release #" + entry.orderId
                                       + " on Server 2 (it will auto-expire in 2 min): " + e.getMessage());
                }
                appendWal("ROLLBACK|" + entry.orderId + "|" + System.currentTimeMillis());
                System.out.println("[Server3 Recovery] Rolled back undecided order #" + entry.orderId);
            }
        }
    }

    private void registerRecoveredOrder(WalEntry entry) {
        OrderRecord rec = toOrderRecord(entry, OrderStatus.CONFIRMED);
        orders.put(rec.orderId, rec);
        successfulOrderCount.incrementAndGet();
        completedOrdersByPhone.merge(rec.phone, 1, Integer::sum);
    }

    private OrderRecord toOrderRecord(WalEntry entry, OrderStatus status) {
        String tsText = TS_FMT.format(LocalDateTime.ofInstant(
            Instant.ofEpochMilli(entry.placedAtMillis), ZoneId.systemDefault()));
        return new OrderRecord(
            entry.orderId,
            entry.clientLabel,
            entry.placedAtMillis,
            tsText,
            entry.fullName,
            entry.phone,
            entry.restaurantId,
            entry.restaurantName,
            Collections.unmodifiableList(new ArrayList<>(entry.items)),
            entry.deliveryFee,
            entry.total,
            entry.eatingOption,
            entry.deliveryAddress,
            entry.arrivalTime,
            status,
            entry.feedback);
    }

    // ------------------------------------------------------------------
    // Validation + Pricing (Server 1 hours, Server 2 prices, Server 3 rules)
    // ------------------------------------------------------------------

    private static final class ValidatedOrder {
        final String clientLabel;
        final Restaurant restaurant;
        final List<OrderItem> pricedItems;
        final EatingOption eatingOption;
        final String fullName;
        final String normalizedPhone;
        final String deliveryAddress;
        final LocalTime arrivalTime;
        final double deliveryFee;
        final double total;
        final boolean loyaltyApplied;
        final String summaryMessage;

        ValidatedOrder(String clientLabel, Restaurant restaurant, List<OrderItem> pricedItems,
                       EatingOption eatingOption, String fullName, String normalizedPhone,
                       String deliveryAddress, LocalTime arrivalTime, double deliveryFee, double total,
                       boolean loyaltyApplied, String summaryMessage) {
            this.clientLabel = clientLabel;
            this.restaurant = restaurant;
            this.pricedItems = pricedItems;
            this.eatingOption = eatingOption;
            this.fullName = fullName;
            this.normalizedPhone = normalizedPhone;
            this.deliveryAddress = deliveryAddress;
            this.arrivalTime = arrivalTime;
            this.deliveryFee = deliveryFee;
            this.total = total;
            this.loyaltyApplied = loyaltyApplied;
            this.summaryMessage = summaryMessage;
        }
    }

    private ValidatedOrder validateAndPrice(OrderDraft draft)
            throws OrderException, ServiceUnavailableException {
        if (draft == null) {
            throw new OrderException("Order cannot be empty.");
        }
        String clientLabel = (draft.clientLabel == null || draft.clientLabel.isBlank())
            ? "Client 1" : draft.clientLabel.trim();

        String fullName = draft.fullName == null ? "" : draft.fullName.trim();
        if (!NAME_PATTERN.matcher(fullName).matches()) {
            throw new OrderException("Invalid full name (use 2 to 80 letters, spaces, hyphens, or apostrophes).");
        }

        String rawPhone = draft.phone == null ? "" : draft.phone.replaceAll("[\\s\\-]", "");
        if (!ALGERIAN_PHONE_PATTERN.matcher(rawPhone).matches()) {
            throw new OrderException("Invalid Algerian phone number (expected 05/06/07 followed by 8 digits, e.g. 0550123456).");
        }
        String normalizedPhone = normalizeAlgerianPhone(rawPhone);

        if (draft.eatingOption == null) {
            throw new OrderException("Please select an eating option (Delivery or At-Site pickup).");
        }

        if (draft.items == null || draft.items.isEmpty()) {
            throw new OrderException("Please select at least one dish.");
        }

        // Fetch restaurant from Server 1
        Restaurant restaurant;
        boolean openAtTarget;
        try {
            RestaurantService s1 = getServer1();
            restaurant = s1.getRestaurant(draft.restaurantId);
            if (draft.eatingOption == EatingOption.DELIVERY) {
                openAtTarget = s1.isOpen(restaurant.id, LocalTime.now());
            } else {
                LocalTime arrival = draft.arrivalTime;
                if (arrival == null) {
                    throw new OrderException("Please enter your planned arrival time (HH:mm).");
                }
                LocalTime now = LocalTime.now();
                if (!arrival.isAfter(now)) {
                    throw new OrderException("Arrival time (" + arrival + ") must be in the future (after "
                                             + now.withSecond(0).withNano(0) + ").");
                }
                openAtTarget = s1.isOpen(restaurant.id, arrival);
            }
        } catch (RemoteException e) {
            resetServer1();
            throw new ServiceUnavailableException("Server 1 became unreachable while validating restaurant: " + e.getMessage());
        }

        // Delivery option policy check
        String deliveryAddress = null;
        LocalTime arrivalTime = null;
        if (draft.eatingOption == EatingOption.DELIVERY) {
            if (!restaurant.deliveryPolicy.supportsDelivery()) {
                throw new OrderException(restaurant.name + " only offers at-site pickup (no delivery).");
            }
            if (!openAtTarget) {
                throw new OrderException(restaurant.name + " is currently closed (opening hours: "
                                         + restaurant.hoursDisplay() + ").");
            }
            deliveryAddress = draft.deliveryAddress == null ? "" : draft.deliveryAddress.trim();
            if (deliveryAddress.length() < 5) {
                throw new OrderException("Please enter a valid delivery address (at least 5 characters).");
            }
        } else {
            if (!restaurant.deliveryPolicy.supportsPickup()) {
                throw new OrderException(restaurant.name + " only offers online delivery (no at-site pickup).");
            }
            if (!openAtTarget) {
                throw new OrderException("Arrival time " + draft.arrivalTime + " is outside "
                                         + restaurant.name + " opening hours (" + restaurant.hoursDisplay() + ").");
            }
            arrivalTime = draft.arrivalTime;
        }

        // Collapse quantities and validate against Server 2 (the sole authority on prices)
        Map<Integer, Integer> qtyByDish = new LinkedHashMap<>();
        for (OrderItem item : draft.items) {
            if (item == null) {
                continue;
            }
            if (item.quantity < Constants.MIN_QUANTITY || item.quantity > Constants.MAX_QUANTITY) {
                throw new OrderException("Dish quantity must be between "
                                         + Constants.MIN_QUANTITY + " and " + Constants.MAX_QUANTITY + ".");
            }
            int merged = qtyByDish.getOrDefault(item.dishId, 0) + item.quantity;
            if (merged > Constants.MAX_QUANTITY) {
                throw new OrderException("Quantity per dish cannot exceed " + Constants.MAX_QUANTITY + ".");
            }
            qtyByDish.put(item.dishId, merged);
        }
        if (qtyByDish.isEmpty()) {
            throw new OrderException("Please select at least one dish.");
        }

        List<OrderItem> pricedItems = new ArrayList<>();
        double itemsSubtotal = 0.0;
        try {
            MenuService s2 = getServer2();
            for (Map.Entry<Integer, Integer> entry : qtyByDish.entrySet()) {
                Dish dish = s2.getDish(entry.getKey());
                if (dish.restaurantId != restaurant.id) {
                    throw new OrderException("Dish " + dish.name + " does not belong to " + restaurant.name + ".");
                }
                int qty = entry.getValue();
                if (qty > dish.availableStock) {
                    throw new OrderException("Not enough stock for " + dish.name
                                             + " (requested " + qty + ", available " + dish.availableStock + ").");
                }
                OrderItem priced = new OrderItem(dish.id, dish.name, dish.price, qty);
                pricedItems.add(priced);
                itemsSubtotal += priced.subtotal();
            }
        } catch (RemoteException e) {
            resetServer2();
            throw new ServiceUnavailableException("Server 2 became unreachable while checking menu/prices: " + e.getMessage());
        }

        // Minimum order amount (e.g. Restaurant 4)
        if (draft.eatingOption == EatingOption.DELIVERY
            && restaurant.minimumOrderAmount > 0
            && itemsSubtotal < restaurant.minimumOrderAmount) {
            throw new OrderException(String.format(Locale.ROOT,
                                                   "Minimum order amount for delivery from %s is %.0f DA (your items total %.0f DA).",
                                                   restaurant.name, restaurant.minimumOrderAmount, itemsSubtotal));
        }

        // Delivery fee + Loyalty group variant (free delivery on every 5th order of a phone number)
        double deliveryFee = 0.0;
        boolean loyaltyApplied = false;
        String summaryMessage = "Summary ready. Please confirm to place your order.";
        if (draft.eatingOption == EatingOption.DELIVERY && restaurant.deliveryFee > 0) {
            int priorOrders = completedOrdersByPhone.getOrDefault(normalizedPhone, 0);
            if ((priorOrders + 1) % 5 == 0) {
                deliveryFee = 0.0;
                loyaltyApplied = true;
                summaryMessage = String.format(Locale.ROOT,
                                               "Loyalty reward applied! Order #%d for %s gets FREE delivery (saved %.0f DA).",
                                               priorOrders + 1, normalizedPhone, restaurant.deliveryFee);
            } else {
                deliveryFee = restaurant.deliveryFee;
                int remaining = 5 - ((priorOrders + 1) % 5);
                summaryMessage = String.format(Locale.ROOT,
                                               "Delivery fee: %.0f DA (%d more order(s) until your next free delivery).",
                                               deliveryFee, remaining);
            }
        }

        double total = itemsSubtotal + deliveryFee;
        return new ValidatedOrder(
            clientLabel,
            restaurant,
            pricedItems,
            draft.eatingOption,
            fullName,
            normalizedPhone,
            deliveryAddress,
            arrivalTime,
            deliveryFee,
            total,
            loyaltyApplied,
            summaryMessage);
    }

    private static String normalizeAlgerianPhone(String raw) {
        if (raw.startsWith("+213")) {
            return "0" + raw.substring(4);
        }
        if (raw.startsWith("00213")) {
            return "0" + raw.substring(5);
        }
        return raw;
    }

    // ------------------------------------------------------------------
    // OrderService remote methods
    // ------------------------------------------------------------------

    @Override
    public void ping() throws RemoteException {
        logCall("ping", "ok");
    }

    @Override
    public OrderSummary quote(OrderDraft draft)
            throws RemoteException, OrderException, ServiceUnavailableException {
        logCall("quote", "restaurantId=" + (draft == null ? -1 : draft.restaurantId));
        ValidatedOrder v = validateAndPrice(draft);
        return new OrderSummary(
            Collections.unmodifiableList(v.pricedItems),
            v.deliveryFee,
            v.total,
            v.loyaltyApplied,
            v.summaryMessage);
    }

    @Override
    public long placeOrder(OrderDraft draft, ClientCallback callback)
            throws RemoteException, OrderException, ServiceUnavailableException {
        logCall("placeOrder", "client=" + (draft == null ? "null" : draft.clientLabel)
                + ", restaurantId=" + (draft == null ? -1 : draft.restaurantId));

        ValidatedOrder v = validateAndPrice(draft);
        long orderId = nextOrderId.incrementAndGet();
        long placedAtMillis = System.currentTimeMillis();

        // Phase 1: Write PREPARE to WAL before calling Server 2
        appendWal(buildPrepareLine(orderId, placedAtMillis, v));

        MenuService s2 = getServer2();
        try {
            boolean voteYes = s2.prepare(orderId, v.pricedItems);
            if (!voteYes) {
                appendWal("ROLLBACK|" + orderId + "|" + System.currentTimeMillis());
                throw new OrderException("Stock reservation was declined by Server 2.");
            }
        } catch (OrderException e) {
            appendWal("ROLLBACK|" + orderId + "|" + System.currentTimeMillis());
            throw e;
        } catch (RemoteException e) {
            resetServer2();
            try {
                getServer2().release(orderId);
            } catch (Exception ignored) {
            }
            appendWal("ROLLBACK|" + orderId + "|" + System.currentTimeMillis());
            throw new ServiceUnavailableException("Server 2 failed during stock reservation (order rolled back): " + e.getMessage());
        }

        // Optional deterministic crash hook for testing crash-between-phases recovery
        String crashMode = System.getProperty("server3.crashPhase", "");
        if ("BEFORE_DECISION".equalsIgnoreCase(crashMode)) {
            System.err.println("[Server3] Simulating crash BEFORE commit decision for order #" + orderId);
            System.exit(1);
        }

        // Phase 2 decision: persist COMMIT_DECISION in WAL before committing on Server 2
        appendWal("COMMIT_DECISION|" + orderId + "|" + System.currentTimeMillis());

        if ("AFTER_DECISION".equalsIgnoreCase(crashMode)) {
            System.err.println("[Server3] Simulating crash AFTER commit decision (before commit) for order #" + orderId);
            System.exit(1);
        }

        try {
            s2.commit(orderId);
        } catch (OrderException e) {
            // e.g. reservation expired before commit
            appendWal("ROLLBACK|" + orderId + "|" + System.currentTimeMillis());
            throw e;
        } catch (RemoteException e) {
            resetServer2();
            // Retry once on re-resolved Server 2 before failing; WAL has COMMIT_DECISION so recovery can finish it too
            try {
                getServer2().commit(orderId);
            } catch (Exception retryEx) {
                throw new ServiceUnavailableException("Server 2 unreachable during commit for order #" + orderId
                                                      + ". Server 3 WAL preserved decision for recovery.");
            }
        }

        String tsText = TS_FMT.format(LocalDateTime.ofInstant(
            Instant.ofEpochMilli(placedAtMillis), ZoneId.systemDefault()));
        OrderRecord record = new OrderRecord(
            orderId,
            v.clientLabel,
            placedAtMillis,
            tsText,
            v.fullName,
            v.normalizedPhone,
            v.restaurant.id,
            v.restaurant.name,
            Collections.unmodifiableList(new ArrayList<>(v.pricedItems)),
            v.deliveryFee,
            v.total,
            v.eatingOption,
            v.deliveryAddress,
            v.arrivalTime,
            OrderStatus.CONFIRMED,
            null);

        synchronized (stateLock) {
            // Re-evaluate loyalty inside stateLock? The order count is monotonic per phone;
            // updating here ensures future orders see this order.
            completedOrdersByPhone.merge(v.normalizedPhone, 1, Integer::sum);
            orders.put(orderId, record);
            successfulOrderCount.incrementAndGet();
        }

        appendOrderRecordToFile(record);
        appendWal("COMMITTED|" + orderId + "|" + System.currentTimeMillis());

        if (callback != null) {
            callbacks.put(orderId, callback);
        }
        scheduleStatusProgression(orderId, v.eatingOption);
        return orderId;
    }

    @Override
    public OrderRecord editOrder(long orderId, Map<Integer, Integer> newQuantities)
            throws RemoteException, OrderException, ServiceUnavailableException {
        logCall("editOrder", "orderId=" + orderId + ", items=" + (newQuantities == null ? 0 : newQuantities.size()));
        if (newQuantities == null || newQuantities.isEmpty()) {
            throw new OrderException("Order must keep at least one dish.");
        }

        OrderRecord current = orders.get(orderId);
        if (current == null) {
            throw new OrderException("Order #" + orderId + " not found.");
        }

        long elapsedSec = (System.currentTimeMillis() - current.placedAtMillis) / 1000L;
        if (elapsedSec > Constants.EDIT_WINDOW_SECONDS) {
            throw new OrderException("Edit window expired (" + Constants.EDIT_WINDOW_SECONDS
                                     + " seconds limit exceeded; elapsed " + elapsedSec + "s).");
        }

        // Validate quantities and keep dish set restricted to the restaurant's dishes
        List<OrderItem> newPricedItems = new ArrayList<>();
        double subtotal = 0.0;
        try {
            MenuService s2 = getServer2();
            for (Map.Entry<Integer, Integer> entry : newQuantities.entrySet()) {
                int dishId = entry.getKey();
                int qty = entry.getValue() == null ? 0 : entry.getValue();
                if (qty < Constants.MIN_QUANTITY || qty > Constants.MAX_QUANTITY) {
                    throw new OrderException("Dish quantity must be between "
                                             + Constants.MIN_QUANTITY + " and " + Constants.MAX_QUANTITY + ".");
                }
                Dish dish = s2.getDish(dishId);
                if (dish.restaurantId != current.restaurantId) {
                    throw new OrderException("Dish " + dish.name + " does not belong to " + current.restaurantName + ".");
                }
                OrderItem item = new OrderItem(dish.id, dish.name, dish.price, qty);
                newPricedItems.add(item);
                subtotal += item.subtotal();
            }

            // Check Restaurant 4 minimum order if delivery
            Restaurant r = getServer1().getRestaurant(current.restaurantId);
            if (current.eatingOption == EatingOption.DELIVERY
                && r.minimumOrderAmount > 0
                && subtotal < r.minimumOrderAmount) {
                throw new OrderException(String.format(Locale.ROOT,
                                                       "Minimum order amount for delivery from %s is %.0f DA (edited subtotal: %.0f DA).",
                                                       r.name, r.minimumOrderAmount, subtotal));
            }

            // Atomically adjust stock on Server 2
            s2.editReservation(orderId, newPricedItems);
        } catch (RemoteException e) {
            resetServer2();
            throw new ServiceUnavailableException("Server 2 unreachable while editing order: " + e.getMessage());
        }

        double newTotal = subtotal + current.deliveryFee;
        OrderRecord updated = new OrderRecord(
            current.orderId,
            current.clientLabel,
            current.placedAtMillis,
            current.placedAtText,
            current.fullName,
            current.phone,
            current.restaurantId,
            current.restaurantName,
            Collections.unmodifiableList(newPricedItems),
            current.deliveryFee,
            newTotal,
            current.eatingOption,
            current.deliveryAddress,
            current.arrivalTime,
            current.status,
            current.feedback);
        orders.put(orderId, updated);

        appendWal("EDIT|" + orderId + "|" + System.currentTimeMillis() + "|"
                  + current.deliveryFee + "|" + newTotal + "|" + encodeItems(newPricedItems));
        appendEditRecordToFile(updated);
        return updated;
    }

    @Override
    public void submitFeedback(long orderId, Feedback feedback) throws RemoteException, OrderException {
        logCall("submitFeedback", "orderId=" + orderId + ", feedback=" + feedback);
        if (feedback == null) {
            throw new OrderException("Please choose Positive, Negative, or Neutral feedback.");
        }
        synchronized (stateLock) {
            OrderRecord current = orders.get(orderId);
            if (current == null) {
                throw new OrderException("Order #" + orderId + " not found.");
            }
            if (current.feedback != null) {
                throw new OrderException("Feedback has already been submitted for order #" + orderId + ".");
            }
            OrderRecord updated = new OrderRecord(
                current.orderId,
                current.clientLabel,
                current.placedAtMillis,
                current.placedAtText,
                current.fullName,
                current.phone,
                current.restaurantId,
                current.restaurantName,
                current.items,
                current.deliveryFee,
                current.total,
                current.eatingOption,
                current.deliveryAddress,
                current.arrivalTime,
                current.status,
                feedback);
            orders.put(orderId, updated);
            appendWal("FEEDBACK|" + orderId + "|" + System.currentTimeMillis() + "|" + feedback.name());
            appendFeedbackRecordToFile(updated, feedback);
        }
    }

    @Override
    public OrderRecord getOrder(long orderId) throws RemoteException, OrderException {
        logCall("getOrder", "orderId=" + orderId);
        OrderRecord rec = orders.get(orderId);
        if (rec == null) {
            throw new OrderException("Order #" + orderId + " not found.");
        }
        return rec;
    }

    @Override
    public int getSuccessfulOrderCount() throws RemoteException {
        logCall("getSuccessfulOrderCount", "count=" + successfulOrderCount.get());
        return successfulOrderCount.get();
    }

    @Override
    public int getOrderLogRecordCount() throws RemoteException {
        logCall("getOrderLogRecordCount", "count=" + orderLogRecordCount.get());
        return orderLogRecordCount.get();
    }

    // ------------------------------------------------------------------
    // Non-blocking status progression & callbacks
    // ------------------------------------------------------------------

    private void scheduleStatusProgression(long orderId, EatingOption option) {
        sendStatusAsync(orderId, OrderStatus.CONFIRMED, "Order #" + orderId + " confirmed.");

        statusScheduler.schedule(() -> {
            updateOrderStatus(orderId, OrderStatus.PREPARING);
            sendStatusAsync(orderId, OrderStatus.PREPARING, "Kitchen is preparing order #" + orderId + ".");
        }, 3, TimeUnit.SECONDS);

        statusScheduler.schedule(() -> {
            OrderStatus finalStatus = option == EatingOption.DELIVERY
                ? OrderStatus.OUT_FOR_DELIVERY
                : OrderStatus.READY;
            updateOrderStatus(orderId, finalStatus);
            String msg = finalStatus == OrderStatus.OUT_FOR_DELIVERY
                ? "Order #" + orderId + " is out for delivery."
                : "Order #" + orderId + " is ready for pickup.";
            sendStatusAsync(orderId, finalStatus, msg);
            callbacks.remove(orderId);
        }, 7, TimeUnit.SECONDS);
    }

    private void updateOrderStatus(long orderId, OrderStatus newStatus) {
        orders.computeIfPresent(orderId, (id, cur) -> new OrderRecord(
            cur.orderId, cur.clientLabel, cur.placedAtMillis, cur.placedAtText,
            cur.fullName, cur.phone, cur.restaurantId, cur.restaurantName,
            cur.items, cur.deliveryFee, cur.total, cur.eatingOption,
            cur.deliveryAddress, cur.arrivalTime, newStatus, cur.feedback));
    }

    private void sendStatusAsync(long orderId, OrderStatus status, String message) {
        ClientCallback cb = callbacks.get(orderId);
        if (cb == null) {
            return;
        }
        StatusUpdate update = new StatusUpdate(orderId, status, message, System.currentTimeMillis());
        callbackExecutor.submit(() -> {
            Future<?> f = callbackExecutor.submit(() -> {
                try {
                    cb.onStatusUpdate(update);
                } catch (RemoteException e) {
                    // Client disconnected or closed window: drop callback cleanly, never block.
                    callbacks.remove(orderId, cb);
                }
            });
            try {
                f.get(2, TimeUnit.SECONDS);
            } catch (Exception e) {
                f.cancel(true);
                callbacks.remove(orderId, cb);
            }
        });
    }

    // ------------------------------------------------------------------
    // File persistence (WAL, append-only orders.log, calls.log)
    // ------------------------------------------------------------------

    private void appendOrderRecordToFile(OrderRecord r) {
        StringBuilder dishesText = new StringBuilder();
        int totalQty = 0;
        for (OrderItem item : r.items) {
            if (!dishesText.isEmpty()) {
                dishesText.append(", ");
            }
            dishesText.append(item.dishName).append(" x").append(item.quantity);
            totalQty += item.quantity;
        }
        String optionStr = r.eatingOption == EatingOption.DELIVERY
            ? "Delivery (" + r.deliveryAddress + ")"
            : "At-Site (Arrival: " + r.arrivalTime + ")";
        String feedbackStr = r.feedback == null ? "Pending" : r.feedback.display();

        String block = String.format(Locale.ROOT,
                                     "%s: Order ID: %d Date/Time: %s%n"
                                     + "Full Name: %s Phone number: %s%n"
                                     + "Selected Restaurant: %s%n"
                                     + "Selected Dishes: %s Quantity: %d Delivery fee: %.2f Total Price: %.2f%n"
                                     + "Eating Option: %s Feedback: %s%n"
                                     + "---%n",
                                     r.clientLabel, r.orderId, r.placedAtText,
                                     r.fullName, r.phone,
                                     r.restaurantName,
                                     dishesText, totalQty, r.deliveryFee, r.total,
                                     optionStr, feedbackStr);

        synchronized (ordersLogLock) {
            try {
                Files.writeString(ordersLogFile, block, StandardCharsets.UTF_8,
                                  StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                orderLogRecordCount.incrementAndGet();
            } catch (IOException e) {
                throw new RuntimeException("Failed to append to orders.log", e);
            }
        }
    }

    private void appendEditRecordToFile(OrderRecord r) {
        StringBuilder dishesText = new StringBuilder();
        int totalQty = 0;
        for (OrderItem item : r.items) {
            if (!dishesText.isEmpty()) {
                dishesText.append(", ");
            }
            dishesText.append(item.dishName).append(" x").append(item.quantity);
            totalQty += item.quantity;
        }
        String nowText = TS_FMT.format(LocalDateTime.now());
        String block = String.format(Locale.ROOT,
                                     "%s: Order ID: %d Date/Time: %s [EDIT]%n"
                                     + "Selected Dishes: %s Quantity: %d Delivery fee: %.2f Total Price: %.2f%n"
                                     + "---%n",
                                     r.clientLabel, r.orderId, nowText,
                                     dishesText, totalQty, r.deliveryFee, r.total);

        synchronized (ordersLogLock) {
            try {
                Files.writeString(ordersLogFile, block, StandardCharsets.UTF_8,
                                  StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                orderLogRecordCount.incrementAndGet();
            } catch (IOException e) {
                throw new RuntimeException("Failed to append edit to orders.log", e);
            }
        }
    }

    private void appendFeedbackRecordToFile(OrderRecord r, Feedback fb) {
        String nowText = TS_FMT.format(LocalDateTime.now());
        String block = String.format(Locale.ROOT,
                                     "%s: Order ID: %d Date/Time: %s [FEEDBACK]%n"
                                     + "Feedback: %s%n"
                                     + "---%n",
                                     r.clientLabel, r.orderId, nowText, fb.display());

        synchronized (ordersLogLock) {
            try {
                Files.writeString(ordersLogFile, block, StandardCharsets.UTF_8,
                                  StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                orderLogRecordCount.incrementAndGet();
            } catch (IOException e) {
                throw new RuntimeException("Failed to append feedback to orders.log", e);
            }
        }
    }

    private void appendWal(String line) {
        synchronized (walLock) {
            try (FileChannel ch = FileChannel.open(walFile,
                                                   StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
                byte[] bytes = (line + System.lineSeparator()).getBytes(StandardCharsets.UTF_8);
                ByteBuffer buf = ByteBuffer.wrap(bytes);
                while (buf.hasRemaining()) {
                    ch.write(buf);
                }
                ch.force(true);
            } catch (IOException e) {
                throw new RuntimeException("Failed to persist Server 3 WAL", e);
            }
        }
    }

    private void logCall(String method, String details) {
        String entry = TS_FMT.format(LocalDateTime.now()) + " | " + method + " | " + details + System.lineSeparator();
        synchronized (callLogLock) {
            try {
                Files.writeString(callsLogFile, entry, StandardCharsets.UTF_8,
                                  StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                System.err.println("[Server3] Failed to write call log: " + e.getMessage());
            }
        }
    }

    private static String buildPrepareLine(long orderId, long placedAtMillis, ValidatedOrder v) {
        return "PREPARE|" + orderId + "|" + placedAtMillis + "|"
            + b64enc(v.clientLabel) + "|"
            + v.restaurant.id + "|"
            + b64enc(v.restaurant.name) + "|"
            + b64enc(v.fullName) + "|"
            + v.normalizedPhone + "|"
            + v.eatingOption.name() + "|"
            + (v.deliveryAddress == null ? "" : b64enc(v.deliveryAddress)) + "|"
            + (v.arrivalTime == null ? "" : v.arrivalTime.toString()) + "|"
            + v.deliveryFee + "|"
            + v.total + "|"
            + encodeItems(v.pricedItems);
    }

    private static String encodeItems(List<OrderItem> items) {
        StringBuilder sb = new StringBuilder();
        for (OrderItem item : items) {
            if (!sb.isEmpty()) {
                sb.append(';');
            }
            sb.append(item.dishId).append(':')
                .append(b64enc(item.dishName)).append(':')
                .append(item.unitPrice).append(':')
                .append(item.quantity);
        }
        return sb.toString();
    }

    private static List<OrderItem> decodeItems(String encoded) {
        List<OrderItem> list = new ArrayList<>();
        if (encoded == null || encoded.isBlank()) {
            return list;
        }
        for (String token : encoded.split(";")) {
            String[] p = token.split(":");
            list.add(new OrderItem(
                Integer.parseInt(p[0]),
                b64dec(p[1]),
                Double.parseDouble(p[2]),
                Integer.parseInt(p[3])));
        }
        return list;
    }

    private static String b64enc(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String b64dec(String s) {
        return new String(Base64.getDecoder().decode(s), StandardCharsets.UTF_8);
    }
}
