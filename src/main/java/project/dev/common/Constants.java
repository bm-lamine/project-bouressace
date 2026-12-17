package project.dev.common;

public abstract class Constants {

    public static final int SERVER1_PORT = 1100;
    public static final int SERVER2_PORT = 1200;
    public static final int SERVER3_PORT = 1300;

    public static final String SERVER1_NAME = "RestaurantService";
    public static final String SERVER2_NAME = "MenuService";
    public static final String SERVER3_NAME = "OrderService";

    /** A reservation held by Server 2 expires automatically after this delay if not committed. */
    public static final int RESERVATION_TTL_SECONDS = 120;

    /** Edit Order (dish quantities only) is allowed only during this window after placement. */
    public static final int EDIT_WINDOW_SECONDS = 60;

    public static final int MIN_QUANTITY = 1;
    public static final int MAX_QUANTITY = 10;

}
