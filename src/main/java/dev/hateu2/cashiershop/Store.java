package dev.hateu2.cashiershop;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

/** One store page. A player can have several. Main thread only. */
final class Store {
    static final String[] PAINTINGS = {"none", "wanderer", "graham", "kebab", "aztec", "alban", "bomb", "sea", "creebet", "wasteland"};
    static final int DECOR = 9;

    final String id;
    final UUID owner;
    String name, description = "";
    Material wall = Material.SPRUCE_PLANKS, awning = Material.RED_WOOL, stripe = Material.WHITE_WOOL;
    String painting = "none";
    final ItemStack[] decor = new ItemStack[DECOR];
    String courier = "off";     // "off", "self" or a delivery company id
    int split = 50;             // percent of the fee the company gets
    boolean accepted;           // the company agreed to this split
    String news = "", titleColor = "white", effect = "none";
    Material backdrop;          // page background block, or null
    ItemStack fee = new ItemStack(Material.EMERALD);
    int feeAmount = 1;          // 0 = free for the buyer (the owner still pays the running cost)

    Store(String id, UUID owner, String name) {
        this.id = id;
        this.owner = owner;
        this.name = name;
    }

    boolean offersDelivery(Companies companies) {
        return courier.equals("self") || accepted && companies.get(courier) != null;
    }

    /** Changes when any delivery term changes. Empty when the store does not deliver. */
    String feeKey(Companies companies) {
        if (!offersDelivery(companies)) return "";
        return courier + ":" + split + ":" + feeAmount + ":" + Base64.getEncoder().encodeToString(fee.serializeAsBytes());
    }

    String feeText(Companies companies) {
        if (!offersDelivery(companies)) return "";
        return feeAmount == 0 ? "free" : feeAmount + " x " + CashierShop.name(fee);
    }

    /** Who does the delivering, as shown to buyers. */
    String courierName(Companies companies) {
        if (!offersDelivery(companies)) return "";
        return courier.equals("self") ? "the shop owner" : companies.get(courier).name;
    }

    boolean hasDecor() { return Arrays.stream(decor).anyMatch(java.util.Objects::nonNull); }
}
