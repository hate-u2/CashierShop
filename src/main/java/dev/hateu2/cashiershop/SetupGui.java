package dev.hateu2.cashiershop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** The 27-slot chest screen. Items in it are copies, nothing is ever taken from the player. */
final class SetupGui implements InventoryHolder {
    private static final int ITEM = 11, PAY = 15, ITEM_LESS = 19, ITEM_MORE = 21,
            PAY_LESS = 23, PAY_MORE = 25, SAVE = 22, CANCEL = 4, STORE = 13;
    private static final Material[] CURRENCIES =
            {Material.EMERALD, Material.DIAMOND, Material.IRON_INGOT, Material.GOLD_INGOT, Material.DIRT};

    final Shop shop;
    private final Inventory inventory;
    private ItemStack item, payment;
    private int amount, payAmount;

    private final Stores stores;
    private String store;

    SetupGui(Shop shop, Stores stores) {
        this.stores = stores;
        this.store = stores.forShop(shop).id;
        this.shop = shop;
        this.item = shop.item == null ? null : shop.item.clone();
        this.payment = shop.payment == null ? null : shop.payment.clone();
        this.amount = shop.amount;
        this.payAmount = shop.payAmount;
        this.inventory = Bukkit.createInventory(this, 27, Component.text("Set up your shop"));
        draw();
    }

    @Override
    public Inventory getInventory() { return inventory; }

    /** Returns true when the player pressed save with a complete offer. */
    boolean click(Player player, int slot, ItemStack cursor, int step) {
        boolean holding = cursor != null && !cursor.isEmpty();
        switch (slot) {
            case ITEM -> {
                if (holding) setItem(cursor);
            }
            case PAY -> {
                if (holding) setPayment(cursor);
                else cyclePayment();
            }
            case ITEM_LESS -> amount = clamp(amount - step);
            case ITEM_MORE -> amount = clamp(amount + step);
            case PAY_LESS -> payAmount = clamp(payAmount - step);
            case PAY_MORE -> payAmount = clamp(payAmount + step);
            case STORE -> {
                List<Store> own = stores.of(shop.owner);
                int at = own.indexOf(stores.get(store));
                if (!own.isEmpty()) store = own.get((at + 1) % own.size()).id;
            }
            case CANCEL -> player.closeInventory();
            case SAVE -> {
                if (item == null || payment == null) {
                    player.sendMessage(Component.text("Pick an item and a payment first.", NamedTextColor.RED));
                    return false;
                }
                if (amount > 27 * item.getMaxStackSize()) {
                    player.sendMessage(Component.text("That does not fit in one shulker box. Sell at most "
                            + 27 * item.getMaxStackSize() + ".", NamedTextColor.RED));
                    return false;
                }
                shop.item = item;
                shop.store = store;
                shop.payment = payment;
                shop.amount = amount;
                shop.payAmount = payAmount;
                return true;
            }
            default -> { }
        }
        draw();
        return false;
    }

    /** Shift-click in your own inventory: fills the item first, then the payment. */
    void pick(ItemStack stack) {
        if (item == null) setItem(stack);
        else setPayment(stack);
        draw();
    }

    private void setItem(ItemStack stack) {
        if (Tag.SHULKER_BOXES.isTagged(stack.getType())) return;
        item = stack.asOne();
        amount = stack.getAmount();
    }

    private void setPayment(ItemStack stack) {
        if (Tag.SHULKER_BOXES.isTagged(stack.getType())) return;
        payment = stack.asOne();
        payAmount = stack.getAmount();
    }

    private void cyclePayment() {
        int next = 0;
        for (int i = 0; i < CURRENCIES.length; i++) {
            if (payment != null && payment.getType() == CURRENCIES[i]) next = (i + 1) % CURRENCIES.length;
        }
        payment = new ItemStack(CURRENCIES[next]);
    }

    private static int clamp(int n) { return Math.max(1, Math.min(999, n)); }

    private void draw() {
        inventory.clear();
        for (int i = 0; i < 27; i++) inventory.setItem(i, button(Material.GRAY_STAINED_GLASS_PANE, " "));
        inventory.setItem(2, button(Material.PAPER, "You sell (left)", "Drop an item on the slot below,", "or shift-click it in your inventory."));
        inventory.setItem(6, button(Material.PAPER, "You get (right)", "Drop an item on the slot below,", "or click it to flip through currencies."));
        Store page = stores.get(store);
        inventory.setItem(STORE, button(Material.CHEST, "Store page: " + (page == null ? "?" : page.name),
                "Click to move to another store.", "Make more with /store"));
        inventory.setItem(ITEM, item == null ? null : preview(item, amount));
        inventory.setItem(PAY, payment == null ? null : preview(payment, payAmount));
        inventory.setItem(ITEM_LESS, button(Material.RED_CONCRETE, "Less to sell", "Shift = 16"));
        inventory.setItem(ITEM_MORE, button(Material.LIME_CONCRETE, "More to sell", "Shift = 16"));
        inventory.setItem(PAY_LESS, button(Material.RED_CONCRETE, "Lower price", "Shift = 16"));
        inventory.setItem(PAY_MORE, button(Material.LIME_CONCRETE, "Higher price", "Shift = 16"));
        inventory.setItem(SAVE, button(Material.EMERALD_BLOCK, "Save shop", amount + " for " + payAmount));
        inventory.setItem(CANCEL, button(Material.BARRIER, "Cancel"));
    }

    private static ItemStack preview(ItemStack base, int total) {
        ItemStack copy = base.clone();
        copy.setAmount(Math.min(total, base.getMaxStackSize()));
        ItemMeta meta = copy.getItemMeta();
        List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
        lore.add(Component.text("Amount: " + total, NamedTextColor.YELLOW));
        meta.lore(lore);
        copy.setItemMeta(meta);
        return copy;
    }

    private static ItemStack button(Material type, String name, String... lines) {
        ItemStack stack = new ItemStack(type);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text(name).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        for (String line : lines) lore.add(Component.text(line, NamedTextColor.GRAY));
        meta.lore(lore);
        stack.setItemMeta(meta);
        return stack;
    }
}
