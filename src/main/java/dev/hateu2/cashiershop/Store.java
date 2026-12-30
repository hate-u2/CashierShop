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
    Location delivery;          // where the golem sets off from, or null
    boolean delivers;
    ItemStack fee = new ItemStack(Material.EMERALD);
    int feeAmount = 1;          // 0 = free for the buyer (the owner still pays the running cost)

    Store(String id, UUID owner, String name) {
        this.id = id;
        this.owner = owner;
        this.name = name;
    }

    boolean offersDelivery() {
        return delivers && delivery != null && delivery.getWorld() != null;
    }

    /** Changes when the delivery fee changes. Empty when the store does not deliver. */
    String feeKey() {
        if (!offersDelivery()) return "";
        if (feeAmount == 0) return "free";
        return feeAmount + ":" + Base64.getEncoder().encodeToString(fee.serializeAsBytes());
    }

    String feeText() {
        if (!offersDelivery()) return "";
        return feeAmount == 0 ? "free" : feeAmount + " x " + CashierShop.name(fee);
    }

    boolean hasDecor() { return Arrays.stream(decor).anyMatch(java.util.Objects::nonNull); }
}
