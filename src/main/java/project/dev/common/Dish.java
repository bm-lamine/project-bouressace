package project.dev.common;

import java.io.Serializable;

public class Dish implements Serializable {
    private static final long serialVersionUID = 1L;

    public final int id;
    public final int restaurantId;
    public final String name;
    public final double price;
    public final String ingredients;
    public final int availableStock;
    public final byte[] picture;

    public Dish(
        int id,
        int restaurantId,
        String name,
        double price,
        String ingredients,
        int availableStock,
        byte[] picture
    ) {
        this.id = id;
        this.restaurantId = restaurantId;
        this.name = name;
        this.price = price;
        this.ingredients = ingredients;
        this.availableStock = availableStock;
        this.picture = picture;
    }
}
