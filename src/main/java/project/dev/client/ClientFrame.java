package project.dev.client;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.naming.ServiceUnavailableException;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import project.dev.common.ClientCallback;
import project.dev.common.Constants;
import project.dev.common.Dish;
import project.dev.common.EatingOption;
import project.dev.common.Feedback;
import project.dev.common.OrderDraft;
import project.dev.common.OrderException;
import project.dev.common.OrderItem;
import project.dev.common.OrderRecord;
import project.dev.common.OrderSummary;
import project.dev.common.Restaurant;
import project.dev.common.StatusUpdate;

public class ClientFrame extends JFrame {
    private static final long serialVersionUID = 1L;
    private static final String CARD_HOME = "HOME";
    private static final String CARD_MENU = "MENU";
    private static final String CARD_SUMMARY = "SUMMARY";
    private static final String CARD_STATUS = "STATUS";

    private final String clientLabel;
    private final RMIConnector connector;
    private final Runnable onWindowClosed;

    private final JLabel connectionBanner = new JLabel("Connecting to servers...");
    private final JLabel busyLabel = new JLabel(" ");
    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cardPanel = new JPanel(cardLayout);

    // Home card
    private final JTextField searchField = new JTextField(20);
    private final JCheckBox openNowCheck = new JCheckBox("Open now");
    private final JButton searchButton = new JButton("Search");
    private final JPanel restaurantListPanel = new JPanel();

    // Menu + Delivery card
    private final JLabel selectedRestaurantLabel = new JLabel();
    private final JPanel dishListPanel = new JPanel();
    private final Map<Integer, JSpinner> dishSpinners = new LinkedHashMap<>();
    private final JRadioButton deliveryRadio = new JRadioButton("Online Delivery", true);
    private final JRadioButton pickupRadio = new JRadioButton("At-Site Pickup", false);
    private final JTextField nameField = new JTextField(20);
    private final JTextField phoneField = new JTextField(15);
    private final JTextField addressField = new JTextField(25);
    private final JTextField arrivalField = new JTextField(8);
    private final JLabel addressLabel = new JLabel("Delivery Address:");
    private final JLabel arrivalLabel = new JLabel("Arrival Time (HH:mm):");
    private final JButton reviewOrderButton = new JButton("Review Order Summary");

    // Summary card
    private final JPanel summaryItemsPanel = new JPanel();
    private final JLabel summaryFeeLabel = new JLabel();
    private final JLabel summaryTotalLabel = new JLabel();
    private final JLabel summaryNoteLabel = new JLabel();
    private final JButton confirmOrderButton = new JButton("Confirm Order");

    // Status + Edit + Feedback card
    private final JLabel placedSuccessLabel = new JLabel("Order successfully placed.");
    private final JLabel orderIdLabel = new JLabel();
    private final JLabel liveStatusLabel = new JLabel("Confirmed");
    private final JLabel editCountdownLabel = new JLabel();
    private final JPanel editDishesPanel = new JPanel();
    private final Map<Integer, JSpinner> editSpinners = new LinkedHashMap<>();
    private final JButton saveEditButton = new JButton("Edit Order (Save Quantities)");
    private final JRadioButton fbPos = new JRadioButton("Positive", true);
    private final JRadioButton fbNeu = new JRadioButton("Neutral");
    private final JRadioButton fbNeg = new JRadioButton("Negative");
    private final JButton submitFeedbackButton = new JButton("Submit Feedback");

    // Active workflow state (in memory only)
    private Restaurant currentRestaurant;
    private List<Dish> currentMenu = new ArrayList<>();
    private OrderDraft currentDraft;
    private long activeOrderId = -1L;
    private OrderRecord activeOrder;
    private Timer editCountdownTimer;
    private ClientCallback exportedCallback;

    public ClientFrame(String clientLabel, RMIConnector connector, Runnable onWindowClosed) {
        super("Guelma Restaurant Menu - " + clientLabel);
        this.clientLabel = clientLabel;
        this.connector = connector;
        this.onWindowClosed = onWindowClosed;

        initUi();
        exportCallback();

        connector.startWatchdog(status -> SwingUtilities.invokeLater(() -> {
            connectionBanner.setText(status.summary);
            if (status.s1Up && status.s2Up && status.s3Up) {
                connectionBanner.setForeground(new Color(0, 120, 45));
            } else {
                connectionBanner.setForeground(new Color(180, 35, 24));
            }
        }));

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                cleanup();
            }
        });
    }

    private void exportCallback() {
        try {
            ClientCallback impl = new CallbackImpl();
            exportedCallback = (ClientCallback) UnicastRemoteObject.exportObject(impl, 0);
        } catch (RemoteException e) {
            exportedCallback = null;
        }
    }

    private final class CallbackImpl implements ClientCallback {
        @Override
        public void onStatusUpdate(StatusUpdate update) throws RemoteException {
            SwingUtilities.invokeLater(() -> {
                if (update != null && update.orderId == activeOrderId) {
                    liveStatusLabel.setText(update.status.display() + " — " + update.message);
                }
            });
        }
    }

    private void initUi() {
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setSize(860, 680);
        setLayout(new BorderLayout(8, 8));

        // Header
        JPanel header = new JPanel(new BorderLayout(4, 4));
        header.setBorder(BorderFactory.createEmptyBorder(10, 12, 6, 12));
        header.setBackground(new Color(245, 247, 250));

        JLabel welcome = new JLabel("Welcome to our restaurant menu of Guelma.");
        welcome.setFont(new Font("SansSerif", Font.BOLD, 18));
        JLabel badge = new JLabel(clientLabel);
        badge.setFont(new Font("SansSerif", Font.BOLD, 13));
        badge.setForeground(new Color(40, 80, 160));

        JPanel topRow = new JPanel(new BorderLayout());
        topRow.setOpaque(false);
        topRow.add(welcome, BorderLayout.WEST);
        topRow.add(badge, BorderLayout.EAST);

        JPanel statusRow = new JPanel(new BorderLayout());
        statusRow.setOpaque(false);
        connectionBanner.setFont(new Font("SansSerif", Font.PLAIN, 12));
        busyLabel.setFont(new Font("SansSerif", Font.ITALIC, 12));
        statusRow.add(connectionBanner, BorderLayout.WEST);
        statusRow.add(busyLabel, BorderLayout.EAST);

        header.add(topRow, BorderLayout.NORTH);
        header.add(statusRow, BorderLayout.SOUTH);
        add(header, BorderLayout.NORTH);

        cardPanel.add(buildHomeCard(), CARD_HOME);
        cardPanel.add(buildMenuCard(), CARD_MENU);
        cardPanel.add(buildSummaryCard(), CARD_SUMMARY);
        cardPanel.add(buildStatusCard(), CARD_STATUS);
        add(cardPanel, BorderLayout.CENTER);
        cardLayout.show(cardPanel, CARD_HOME);
    }

    private JPanel buildHomeCard() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 12, 12, 12));

        JPanel searchBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        searchBar.add(new JLabel("Restaurant name:"));
        searchBar.add(searchField);
        searchBar.add(openNowCheck);
        searchBar.add(searchButton);
        searchButton.addActionListener(e -> loadRestaurants());

        restaurantListPanel.setLayout(new BoxLayout(restaurantListPanel, BoxLayout.Y_AXIS));
        JLabel hint = new JLabel("Click \"Search\" to display available restaurants in Guelma.");
        hint.setBorder(BorderFactory.createEmptyBorder(20, 10, 10, 10));
        restaurantListPanel.add(hint);

        panel.add(searchBar, BorderLayout.NORTH);
        panel.add(new JScrollPane(restaurantListPanel), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildMenuCard() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 12, 12, 12));

        JPanel top = new JPanel(new BorderLayout());
        selectedRestaurantLabel.setFont(new Font("SansSerif", Font.BOLD, 15));
        JButton backBtn = new JButton("Back to Restaurants");
        backBtn.addActionListener(e -> cardLayout.show(cardPanel, CARD_HOME));
        top.add(selectedRestaurantLabel, BorderLayout.WEST);
        top.add(backBtn, BorderLayout.EAST);
        panel.add(top, BorderLayout.NORTH);

        dishListPanel.setLayout(new BoxLayout(dishListPanel, BoxLayout.Y_AXIS));
        panel.add(new JScrollPane(dishListPanel), BorderLayout.CENTER);

        // Delivery options + customer form
        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createTitledBorder("Delivery / Pickup Details"));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 6, 4, 6);
        c.anchor = GridBagConstraints.WEST;

        ButtonGroup optGroup = new ButtonGroup();
        optGroup.add(deliveryRadio);
        optGroup.add(pickupRadio);
        deliveryRadio.addActionListener(e -> toggleOptionFields());
        pickupRadio.addActionListener(e -> toggleOptionFields());

        c.gridx = 0; c.gridy = 0;
        form.add(new JLabel("Eating Option:"), c);
        JPanel radios = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        radios.add(deliveryRadio);
        radios.add(pickupRadio);
        c.gridx = 1; c.gridwidth = 3;
        form.add(radios, c);

        c.gridwidth = 1;
        c.gridx = 0; c.gridy = 1;
        form.add(new JLabel("Full Name:"), c);
        c.gridx = 1;
        form.add(nameField, c);
        c.gridx = 2;
        form.add(new JLabel("Phone (DZ):"), c);
        c.gridx = 3;
        form.add(phoneField, c);

        c.gridx = 0; c.gridy = 2;
        form.add(addressLabel, c);
        c.gridx = 1;
        form.add(addressField, c);
        c.gridx = 2;
        form.add(arrivalLabel, c);
        c.gridx = 3;
        arrivalField.setText(LocalTime.now().plusMinutes(30).withSecond(0).withNano(0).toString());
        form.add(arrivalField, c);

        c.gridx = 0; c.gridy = 3; c.gridwidth = 4; c.anchor = GridBagConstraints.EAST;
        reviewOrderButton.addActionListener(e -> requestQuote());
        form.add(reviewOrderButton, c);

        toggleOptionFields();
        panel.add(form, BorderLayout.SOUTH);
        return panel;
    }

    private void toggleOptionFields() {
        boolean isDelivery = deliveryRadio.isSelected();
        addressField.setEnabled(isDelivery);
        addressLabel.setEnabled(isDelivery);
        arrivalField.setEnabled(!isDelivery);
        arrivalLabel.setEnabled(!isDelivery);
    }

    private JPanel buildSummaryCard() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));

        JLabel title = new JLabel("Order Summary (Computed by Servers)");
        title.setFont(new Font("SansSerif", Font.BOLD, 16));
        panel.add(title, BorderLayout.NORTH);

        summaryItemsPanel.setLayout(new BoxLayout(summaryItemsPanel, BoxLayout.Y_AXIS));
        panel.add(new JScrollPane(summaryItemsPanel), BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(6, 6));
        JPanel totals = new JPanel();
        totals.setLayout(new BoxLayout(totals, BoxLayout.Y_AXIS));
        summaryFeeLabel.setFont(new Font("SansSerif", Font.PLAIN, 14));
        summaryTotalLabel.setFont(new Font("SansSerif", Font.BOLD, 16));
        summaryNoteLabel.setForeground(new Color(0, 110, 50));
        totals.add(summaryFeeLabel);
        totals.add(summaryTotalLabel);
        totals.add(summaryNoteLabel);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton backBtn = new JButton("Back to Menu");
        backBtn.addActionListener(e -> cardLayout.show(cardPanel, CARD_MENU));
        confirmOrderButton.addActionListener(e -> placeOrder());
        btns.add(backBtn);
        btns.add(confirmOrderButton);

        footer.add(totals, BorderLayout.CENTER);
        footer.add(btns, BorderLayout.SOUTH);
        panel.add(footer, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildStatusCard() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        placedSuccessLabel.setFont(new Font("SansSerif", Font.BOLD, 16));
        placedSuccessLabel.setForeground(new Color(0, 130, 50));
        orderIdLabel.setFont(new Font("SansSerif", Font.BOLD, 14));
        liveStatusLabel.setFont(new Font("SansSerif", Font.BOLD, 14));
        liveStatusLabel.setForeground(new Color(20, 75, 160));
        top.add(placedSuccessLabel);
        top.add(Box.createVerticalStrut(4));
        top.add(orderIdLabel);
        top.add(Box.createVerticalStrut(4));
        top.add(liveStatusLabel);
        panel.add(top, BorderLayout.NORTH);

        // Center: Edit Order (quantities only during first 60s)
        JPanel editBox = new JPanel(new BorderLayout(6, 6));
        editBox.setBorder(BorderFactory.createTitledBorder("Edit Order (Dish Quantities Only — First 60 Seconds)"));
        editBox.add(editCountdownLabel, BorderLayout.NORTH);
        editDishesPanel.setLayout(new BoxLayout(editDishesPanel, BoxLayout.Y_AXIS));
        editBox.add(new JScrollPane(editDishesPanel), BorderLayout.CENTER);
        saveEditButton.addActionListener(e -> submitEditOrder());
        JPanel editBtnRow = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        editBtnRow.add(saveEditButton);
        editBox.add(editBtnRow, BorderLayout.SOUTH);
        panel.add(editBox, BorderLayout.CENTER);

        // South: Feedback + Navigation
        JPanel bottom = new JPanel(new BorderLayout(6, 6));
        JPanel fbPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        fbPanel.setBorder(BorderFactory.createTitledBorder("Feedback (Once Per Order)"));
        ButtonGroup fbGroup = new ButtonGroup();
        fbGroup.add(fbPos);
        fbGroup.add(fbNeu);
        fbGroup.add(fbNeg);
        fbPanel.add(fbPos);
        fbPanel.add(fbNeu);
        fbPanel.add(fbNeg);
        submitFeedbackButton.addActionListener(e -> submitFeedback());
        fbPanel.add(submitFeedbackButton);

        JPanel navPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        JButton homeBtn = new JButton("Return to the home page");
        homeBtn.addActionListener(e -> {
            stopCountdown();
            cardLayout.show(cardPanel, CARD_HOME);
        });
        JButton closeBtn = new JButton("Close");
        closeBtn.addActionListener(e -> dispose());
        navPanel.add(homeBtn);
        navPanel.add(closeBtn);

        bottom.add(fbPanel, BorderLayout.CENTER);
        bottom.add(navPanel, BorderLayout.SOUTH);
        panel.add(bottom, BorderLayout.SOUTH);
        return panel;
    }

    // ------------------------------------------------------------------
    // Background RMI calls (SwingWorker — UI never freezes)
    // ------------------------------------------------------------------

    private void loadRestaurants() {
        final String filter = searchField.getText();
        final boolean openOnly = openNowCheck.isSelected();
        setBusy("Searching restaurants...");
        searchButton.setEnabled(false);

        new SwingWorker<List<Restaurant>, Void>() {
            @Override
            protected List<Restaurant> doInBackground() throws Exception {
                return connector.requireServer1().searchRestaurants(filter, openOnly);
            }

            @Override
            protected void done() {
                setBusy(" ");
                searchButton.setEnabled(true);
                try {
                    renderRestaurants(get());
                } catch (Exception ex) {
                    connector.markS1Down();
                    showError("Server 1 unreachable", unwrap(ex));
                }
            }
        }.execute();
    }

    private void renderRestaurants(List<Restaurant> list) {
        restaurantListPanel.removeAll();
        if (list.isEmpty()) {
            JLabel empty = new JLabel("No restaurants matched your search.");
            empty.setBorder(BorderFactory.createEmptyBorder(16, 12, 16, 12));
            restaurantListPanel.add(empty);
        } else {
            LocalTime now = LocalTime.now();
            for (Restaurant r : list) {
                JPanel row = new JPanel(new BorderLayout(10, 6));
                row.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createEmptyBorder(6, 6, 6, 6),
                    BorderFactory.createLineBorder(new Color(210, 215, 222))));
                row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 130));

                JLabel pic = new JLabel();
                if (r.picture != null && r.picture.length > 0) {
                    pic.setIcon(new ImageIcon(r.picture));
                }
                row.add(pic, BorderLayout.WEST);

                boolean open = r.isOpenAt(now);
                JPanel info = new JPanel();
                info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
                JLabel nameLbl = new JLabel(r.name + (open ? "  [OPEN NOW]" : "  [CLOSED]"));
                nameLbl.setFont(new Font("SansSerif", Font.BOLD, 14));
                nameLbl.setForeground(open ? new Color(0, 120, 45) : new Color(175, 40, 30));
                info.add(nameLbl);
                info.add(new JLabel("Address: " + r.address));
                info.add(new JLabel("Opening hours: " + r.hoursDisplay()));
                info.add(new JLabel("Delivery option: " + r.deliveryPolicy.display()));
                if (r.deliveryFee > 0 || r.minimumOrderAmount > 0) {
                    info.add(new JLabel(String.format(Locale.ROOT,
                                                      "Delivery fee: %.0f DA | Min order: %.0f DA",
                                                      r.deliveryFee, r.minimumOrderAmount)));
                }
                row.add(info, BorderLayout.CENTER);

                JButton selectBtn = new JButton("Select & View Menu");
                selectBtn.addActionListener(e -> loadMenu(r));
                JPanel btnWrap = new JPanel(new GridBagLayout());
                btnWrap.add(selectBtn);
                row.add(btnWrap, BorderLayout.EAST);

                restaurantListPanel.add(row);
            }
        }
        restaurantListPanel.revalidate();
        restaurantListPanel.repaint();
    }

    private void loadMenu(Restaurant r) {
        this.currentRestaurant = r;
        setBusy("Loading menu from Server 2...");

        new SwingWorker<List<Dish>, Void>() {
            @Override
            protected List<Dish> doInBackground() throws Exception {
                return connector.requireServer2().getMenu(r.id);
            }

            @Override
            protected void done() {
                setBusy(" ");
                try {
                    currentMenu = get();
                    renderMenu(r, currentMenu);
                    cardLayout.show(cardPanel, CARD_MENU);
                } catch (Exception ex) {
                    Throwable cause = unwrapCause(ex);
                    if (cause instanceof OrderException) {
                        showError("Menu Error", cause.getMessage());
                    } else {
                        connector.markS2Down();
                        showError("Server 2 unreachable", unwrap(ex));
                    }
                }
            }
        }.execute();
    }

    private void renderMenu(Restaurant r, List<Dish> menu) {
        selectedRestaurantLabel.setText(r.name + " (" + r.deliveryPolicy.display() + ")");
        if (!r.deliveryPolicy.supportsDelivery() && r.deliveryPolicy.supportsPickup()) {
            pickupRadio.setSelected(true);
        } else if (r.deliveryPolicy.supportsDelivery() && !r.deliveryPolicy.supportsPickup()) {
            deliveryRadio.setSelected(true);
        }
        toggleOptionFields();

        dishListPanel.removeAll();
        dishSpinners.clear();
        for (Dish d : menu) {
            JPanel row = new JPanel(new BorderLayout(10, 6));
            row.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createEmptyBorder(4, 6, 4, 6),
                BorderFactory.createLineBorder(new Color(215, 220, 225))));
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 110));

            JLabel pic = new JLabel();
            if (d.picture != null && d.picture.length > 0) {
                pic.setIcon(new ImageIcon(d.picture));
            }
            row.add(pic, BorderLayout.WEST);

            JPanel info = new JPanel();
            info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
            JLabel title = new JLabel(String.format(Locale.ROOT, "%s — %.0f DA", d.name, d.price));
            title.setFont(new Font("SansSerif", Font.BOLD, 13));
            info.add(title);
            info.add(new JLabel("Ingredients: " + d.ingredients));
            info.add(new JLabel("Available stock: " + d.availableStock));
            row.add(info, BorderLayout.CENTER);

            JPanel qtyPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            qtyPanel.add(new JLabel("Quantity:"));
            int maxSpin = Math.min(Constants.MAX_QUANTITY, Math.max(0, d.availableStock));
            JSpinner spinner = new JSpinner(new SpinnerNumberModel(0, 0, Math.max(Constants.MAX_QUANTITY, maxSpin), 1));
            spinner.setPreferredSize(new Dimension(60, 26));
            dishSpinners.put(d.id, spinner);
            qtyPanel.add(spinner);
            row.add(qtyPanel, BorderLayout.EAST);

            dishListPanel.add(row);
        }
        dishListPanel.revalidate();
        dishListPanel.repaint();
    }

    private OrderDraft buildDraftFromForm() throws OrderException {
        if (currentRestaurant == null) {
            throw new OrderException("Please select a restaurant first.");
        }
        List<OrderItem> items = new ArrayList<>();
        for (Map.Entry<Integer, JSpinner> e : dishSpinners.entrySet()) {
            int qty = ((Number) e.getValue().getValue()).intValue();
            if (qty > 0) {
                items.add(new OrderItem(e.getKey(), qty));
            }
        }
        EatingOption option = deliveryRadio.isSelected() ? EatingOption.DELIVERY : EatingOption.AT_SITE;
        LocalTime arrival = null;
        if (option == EatingOption.AT_SITE) {
            String rawTime = arrivalField.getText().trim();
            try {
                arrival = LocalTime.parse(rawTime);
            } catch (DateTimeParseException ex) {
                throw new OrderException("Invalid arrival time format. Please use HH:mm (e.g. 14:30).");
            }
        }
        return new OrderDraft(
            clientLabel,
            currentRestaurant.id,
            items,
            option,
            nameField.getText(),
            phoneField.getText(),
            addressField.getText(),
            arrival);
    }

    private void requestQuote() {
        final OrderDraft draft;
        try {
            draft = buildDraftFromForm();
        } catch (OrderException ex) {
            showError("Input Format", ex.getMessage());
            return;
        }
        this.currentDraft = draft;
        setBusy("Validating & computing summary on servers...");
        reviewOrderButton.setEnabled(false);

        new SwingWorker<OrderSummary, Void>() {
            @Override
            protected OrderSummary doInBackground() throws Exception {
                return connector.requireServer3().quote(draft);
            }

            @Override
            protected void done() {
                setBusy(" ");
                reviewOrderButton.setEnabled(true);
                try {
                    renderSummary(get());
                    cardLayout.show(cardPanel, CARD_SUMMARY);
                } catch (Exception ex) {
                    handleServer3Exception(ex);
                }
            }
        }.execute();
    }

    private void renderSummary(OrderSummary summary) {
        summaryItemsPanel.removeAll();
        for (OrderItem item : summary.pricedItems) {
            JLabel line = new JLabel(String.format(Locale.ROOT,
                                                   "• %s x%d  @ %.0f DA  =  %.0f DA",
                                                   item.dishName, item.quantity, item.unitPrice, item.subtotal()));
            line.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
            summaryItemsPanel.add(line);
        }
        summaryFeeLabel.setText(String.format(Locale.ROOT, "Delivery Fee: %.0f DA", summary.deliveryFee));
        summaryTotalLabel.setText(String.format(Locale.ROOT, "Total: %.0f DA", summary.total));
        summaryNoteLabel.setText(summary.message != null ? summary.message : " ");
        summaryItemsPanel.revalidate();
        summaryItemsPanel.repaint();
    }

    private void placeOrder() {
        if (currentDraft == null) {
            return;
        }
        setBusy("Placing order (Two-Phase Commit)...");
        confirmOrderButton.setEnabled(false);

        new SwingWorker<OrderRecord, Void>() {
            @Override
            protected OrderRecord doInBackground() throws Exception {
                long orderId = connector.requireServer3().placeOrder(currentDraft, exportedCallback);
                return connector.requireServer3().getOrder(orderId);
            }

            @Override
            protected void done() {
                setBusy(" ");
                confirmOrderButton.setEnabled(true);
                try {
                    OrderRecord rec = get();
                    showPlacedOrder(rec);
                    cardLayout.show(cardPanel, CARD_STATUS);
                } catch (Exception ex) {
                    handleServer3Exception(ex);
                }
            }
        }.execute();
    }

    private void showPlacedOrder(OrderRecord rec) {
        this.activeOrderId = rec.orderId;
        this.activeOrder = rec;
        orderIdLabel.setText(String.format(Locale.ROOT,
                                           "Order #%d  |  %s  |  Total: %.0f DA (Delivery fee: %.0f DA)",
                                           rec.orderId, rec.restaurantName, rec.total, rec.deliveryFee));
        liveStatusLabel.setText(rec.status.display() + " — Order #" + rec.orderId + " confirmed.");

        editDishesPanel.removeAll();
        editSpinners.clear();
        for (OrderItem item : rec.items) {
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 2));
            row.add(new JLabel(String.format(Locale.ROOT, "%s (%.0f DA):", item.dishName, item.unitPrice)));
            JSpinner spin = new JSpinner(new SpinnerNumberModel(
                item.quantity, Constants.MIN_QUANTITY, Constants.MAX_QUANTITY, 1));
            editSpinners.put(item.dishId, spin);
            row.add(spin);
            editDishesPanel.add(row);
        }
        editDishesPanel.revalidate();
        editDishesPanel.repaint();

        saveEditButton.setEnabled(true);
        submitFeedbackButton.setEnabled(rec.feedback == null);
        startEditCountdown(rec.placedAtMillis);
    }

    private void startEditCountdown(long placedAtMillis) {
        stopCountdown();
        editCountdownTimer = new Timer(500, e -> {
            long elapsed = (System.currentTimeMillis() - placedAtMillis) / 1000L;
            long remaining = Constants.EDIT_WINDOW_SECONDS - elapsed;
            if (remaining > 0) {
                editCountdownLabel.setText("Time remaining to edit quantities: " + remaining + "s");
            } else {
                editCountdownLabel.setText("60-second edit window has closed.");
                saveEditButton.setEnabled(false);
                stopCountdown();
            }
        });
        editCountdownTimer.start();
    }

    private void stopCountdown() {
        if (editCountdownTimer != null) {
            editCountdownTimer.stop();
            editCountdownTimer = null;
        }
    }

    private void submitEditOrder() {
        if (activeOrder == null) {
            return;
        }
        Map<Integer, Integer> updatedQty = new LinkedHashMap<>();
        for (Map.Entry<Integer, JSpinner> e : editSpinners.entrySet()) {
            updatedQty.put(e.getKey(), ((Number) e.getValue().getValue()).intValue());
        }
        setBusy("Updating order quantities...");
        saveEditButton.setEnabled(false);

        new SwingWorker<OrderRecord, Void>() {
            @Override
            protected OrderRecord doInBackground() throws Exception {
                return connector.requireServer3().editOrder(activeOrderId, updatedQty);
            }

            @Override
            protected void done() {
                setBusy(" ");
                try {
                    OrderRecord updated = get();
                    activeOrder = updated;
                    orderIdLabel.setText(String.format(Locale.ROOT,
                                                       "Order #%d  |  %s  |  Total: %.0f DA (Delivery fee: %.0f DA) [Edited]",
                                                       updated.orderId, updated.restaurantName, updated.total, updated.deliveryFee));
                    JOptionPane.showMessageDialog(ClientFrame.this,
                                                  "Order #" + updated.orderId + " updated! New total: "
                                                  + String.format(Locale.ROOT, "%.0f DA", updated.total),
                                                  "Order Edited", JOptionPane.INFORMATION_MESSAGE);
                    long elapsed = (System.currentTimeMillis() - updated.placedAtMillis) / 1000L;
                    saveEditButton.setEnabled(elapsed < Constants.EDIT_WINDOW_SECONDS);
                } catch (Exception ex) {
                    saveEditButton.setEnabled(true);
                    handleServer3Exception(ex);
                }
            }
        }.execute();
    }

    private void submitFeedback() {
        if (activeOrderId < 0) {
            return;
        }
        final Feedback fb = fbPos.isSelected() ? Feedback.POSITIVE
            : (fbNeu.isSelected() ? Feedback.NEUTRAL : Feedback.NEGATIVE);
        setBusy("Submitting feedback...");
        submitFeedbackButton.setEnabled(false);

        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                connector.requireServer3().submitFeedback(activeOrderId, fb);
                return null;
            }

            @Override
            protected void done() {
                setBusy(" ");
                try {
                    get();
                    JOptionPane.showMessageDialog(ClientFrame.this,
                                                  "Thank you! Feedback (" + fb.display() + ") recorded for order #" + activeOrderId + ".",
                                                  "Feedback Submitted", JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception ex) {
                    submitFeedbackButton.setEnabled(true);
                    handleServer3Exception(ex);
                }
            }
        }.execute();
    }

    private void handleServer3Exception(Exception ex) {
        Throwable cause = unwrapCause(ex);
        if (cause instanceof OrderException) {
            showError("Validation / Order Error", cause.getMessage());
        } else if (cause instanceof ServiceUnavailableException) {
            showError("Upstream Server Unavailable", cause.getMessage());
        } else {
            connector.markS3Down();
            showError("Server 3 unreachable", unwrap(ex));
        }
    }

    private void setBusy(String msg) {
        busyLabel.setText(msg);
    }

    private void showError(String title, String message) {
        JOptionPane.showMessageDialog(this, message, title, JOptionPane.ERROR_MESSAGE);
    }

    private static Throwable unwrapCause(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur;
    }

    private static String unwrap(Throwable t) {
        Throwable c = unwrapCause(t);
        return c.getMessage() != null ? c.getMessage() : c.toString();
    }

    private void cleanup() {
        stopCountdown();
        connector.stop();
        if (exportedCallback != null) {
            try {
                UnicastRemoteObject.unexportObject(exportedCallback, true);
            } catch (Exception ignored) {
            }
        }
        if (onWindowClosed != null) {
            onWindowClosed.run();
        }
    }
}
