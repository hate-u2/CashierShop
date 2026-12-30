package dev.hateu2.cashiershop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Receipts and the exchange at the cashier. Main thread only. */
final class Pickup {
    private record Confirm(String order, long until) { }

    private final Orders orders;
    private final Accounts accounts;
    private final Values values;
    private final JavaPlugin plugin;
    private final Map<UUID, Confirm> confirms = new HashMap<>();

    private final Sales sales;
    private final Stores stores;

    Pickup(Orders orders, Accounts accounts, Values values, JavaPlugin plugin, Sales sales, Stores stores) {
        this.sales = sales;
        this.stores = stores;
        this.orders = orders;
        this.accounts = accounts;
        this.values = values;
        this.plugin = plugin;
    }

    /** Written to disk before and after items move, so an admin can repair a crash by hand. */
    private void journal(String step, Player player, Shop shop, Orders.Order order) throws IOException {
        String line = Instant.now() + " " + step + " order=" + order.id + " buyer=" + player.getName() + "/"
                + player.getUniqueId() + " shop=" + shop.id + " at=" + shop.chest.getWorld().getName() + ","
                + shop.chest.getX() + "," + shop.chest.getY() + "," + shop.chest.getZ()
                + " : " + order.summary + System.lineSeparator();
        Files.writeString(plugin.getDataFolder().toPath().resolve("trades.log"), line,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.SYNC);
    }

    /** Runs on a timer, so offline players get their receipt after they join. */
    void notifyPlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            for (Orders.Order o : orders.unnotified(player.getUniqueId())) {
                orders.markNotified(o);
                if (o.state != Orders.State.OPEN) {
                    say(player, "Order #" + o.id + " was " + o.state.name().toLowerCase() + ": " + o.summary,
                            NamedTextColor.RED);
                    continue;
                }
                say(player, "Receipt #" + o.id + ": " + o.summary + (o.delivery ? ". A courier will bring it." : ". Pick it up at the cashier within 3 days."),
                        NamedTextColor.GREEN);
                ItemStack paper = new ItemStack(Material.PAPER);
                ItemMeta meta = paper.getItemMeta();
                meta.displayName(Component.text("Receipt #" + o.id));
                meta.lore(List.of(Component.text(o.summary, NamedTextColor.GRAY)));
                paper.setItemMeta(meta);
                // Only a keepsake: pickup does not need it, so a full inventory is fine.
                player.getInventory().addItem(paper);
            }
        }
    }

    /** Returns false when the player has nothing to pick up here. */
    boolean click(Player player, Shop shop) {
        Orders.Order order = orders.open(player.getUniqueId(), shop.id);
        if (order == null) return false;
        // Collecting at the cashier never costs a delivery fee.
        collect(player, shop, order, null, 0);
        return true;
    }

    /** First click asks, second click trades. store != null means a delivery: fee and courier cost apply. */
    void collect(Player player, Shop shop, Orders.Order order, Store store, int copper) {
        if (!shop.ready() || !order.offer.equals(shop.offer())) {
            orders.invalidate(shop.id, shop.ready() ? shop.offer() : null);
            return;
        }
        if (store != null && !order.fee.equals(store.feeKey())) {
            orders.toPickup(order);
            say(player, "The delivery fee changed. Collect order #" + order.id + " at the cashier.", NamedTextColor.RED);
            return;
        }
        long now = System.currentTimeMillis();
        Confirm c = confirms.get(player.getUniqueId());
        if (c == null || !c.order.equals(order.id) || c.until < now) {
            confirms.put(player.getUniqueId(), new Confirm(order.id, now + 10_000));
            say(player, "Order #" + order.id + ": " + order.summary + ". Click again to pay and collect.",
                    NamedTextColor.YELLOW);
            return;
        }
        confirms.remove(player.getUniqueId());
        String problem = exchange(player, shop, order, store, copper);
        if (problem != null) say(player, problem, NamedTextColor.RED);
        else say(player, "Here is your order. Thanks for shopping!", NamedTextColor.GREEN);
    }

    boolean ownerCanPay(Shop shop, int copper) {
        if (!(shop.chest.getState() instanceof Chest chest)) return false;
        return take(copy(chest.getInventory().getStorageContents()), new ItemStack(Material.COPPER_INGOT), copper);
    }

    /** Works on copies first. Nothing changes unless every step fits. */
    private String exchange(Player player, Shop shop, Orders.Order order, Store courier, int copper) {
        Block block = shop.chest;
        if (!(block.getState(false) instanceof Chest chest)) return "The shop chest is missing.";
        Inventory stockInv = chest.getInventory();
        ItemStack[] stock = copy(stockInv.getStorageContents());
        ItemStack[] bag = copy(player.getInventory().getStorageContents());

        if (!take(bag, shop.payment, shop.payAmount)) return "You do not have the payment with you.";
        boolean fee = courier != null && courier.feeAmount > 0;
        if (fee && !take(bag, courier.fee, courier.feeAmount)) return "You do not have the delivery fee with you.";
        if (!take(stock, shop.item, shop.amount)) return "The shop is out of stock.";
        // The owner's running cost is used up: this is what stops free delivery being abused.
        if (courier != null && !take(stock, new ItemStack(Material.COPPER_INGOT), copper)) {
            return "The shop has no copper to pay the courier (" + copper + " ingots).";
        }
        ItemStack box = takeEmptyBox(stock);
        if (box == null) return "The shop has no empty shulker box. Tell " + shop.ownerName + ".";
        if (!put(stock, shop.payment, shop.payAmount)) return "The shop chest is full. Tell " + shop.ownerName + ".";

        if (fee && !put(stock, courier.fee, courier.feeAmount)) return "The shop chest is full. Tell " + shop.ownerName + ".";

        BlockStateMeta meta = (BlockStateMeta) box.getItemMeta();
        ShulkerBox inside = (ShulkerBox) meta.getBlockState();
        ItemStack[] contents = new ItemStack[27];
        if (!put(contents, shop.item, shop.amount)) return "The order does not fit in a shulker box.";
        inside.getInventory().setContents(contents);
        meta.setBlockState(inside);
        box.setItemMeta(meta);
        if (!put(bag, box, 1)) return "Free up an inventory slot first.";

        try {
            journal("BEGIN", player, shop, order); // no log, no trade
        } catch (IOException e) {
            plugin.getLogger().severe("Could not write trades.log: " + e.getMessage());
            return "Could not save the trade, tell an admin.";
        }
        orders.complete(order); // first, so a save error stops the trade before items move
        stockInv.setStorageContents(stock);
        player.getInventory().setStorageContents(bag);
        // Write inventories to disk right away to keep the crash window small.
        player.saveData();
        if (plugin.getConfig().getBoolean("save-world-after-pickup", true)) block.getWorld().save();
        try {
            journal("DONE", player, shop, order);
            accounts.addSpent(player.getUniqueId(), values.of(shop.payment, shop.payAmount));
            Store page = stores.forShop(shop);
            sales.add(new Sales.Sale(System.currentTimeMillis(), order.id, page.id, page.name, shop.owner,
                    shop.ownerName, player.getUniqueId(), player.getName(), order.summary,
                    courier == null ? "" : "delivered, fee " + courier.feeText() + ", courier cost " + copper + " copper"));
        } catch (IOException e) {
            plugin.getLogger().severe("Trade " + order.id + " happened but was not fully recorded: " + e.getMessage());
        }
        return null;
    }

    private static ItemStack[] copy(ItemStack[] from) {
        ItemStack[] to = new ItemStack[from.length];
        for (int i = 0; i < from.length; i++) to[i] = from[i] == null ? null : from[i].clone();
        return to;
    }

    private static boolean take(ItemStack[] slots, ItemStack like, int amount) {
        for (int i = 0; i < slots.length && amount > 0; i++) {
            if (slots[i] == null || !slots[i].isSimilar(like)) continue;
            int used = Math.min(amount, slots[i].getAmount());
            amount -= used;
            if (used == slots[i].getAmount()) slots[i] = null;
            else slots[i].setAmount(slots[i].getAmount() - used);
        }
        return amount == 0;
    }

    private static boolean put(ItemStack[] slots, ItemStack like, int amount) {
        for (ItemStack slot : slots) {
            if (slot == null || !slot.isSimilar(like)) continue;
            int added = Math.max(0, Math.min(amount, slot.getMaxStackSize() - slot.getAmount()));
            slot.setAmount(slot.getAmount() + added);
            amount -= added;
        }
        for (int i = 0; i < slots.length && amount > 0; i++) {
            if (slots[i] != null && !slots[i].isEmpty()) continue;
            int added = Math.min(amount, like.getMaxStackSize());
            slots[i] = like.asQuantity(added);
            amount -= added;
        }
        return amount == 0;
    }

    private static ItemStack takeEmptyBox(ItemStack[] slots) {
        for (int i = 0; i < slots.length; i++) {
            ItemStack s = slots[i];
            if (s == null || s.getAmount() != 1 || !Tag.SHULKER_BOXES.isTagged(s.getType())) continue;
            if (s.getItemMeta() instanceof BlockStateMeta meta && meta.getBlockState() instanceof ShulkerBox box
                    && box.getInventory().isEmpty()) {
                slots[i] = null;
                return s;
            }
        }
        return null;
    }

    private static void say(Player player, String text, NamedTextColor color) {
        player.sendMessage(Component.text(text, color));
    }
}
