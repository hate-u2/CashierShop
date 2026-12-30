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
    ShopStore shops;
    Companies companies;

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

    Shop shop(String id) {
        return shops.all().stream().filter(s -> s.id.equals(id)).findFirst().orElse(null);
    }

    /** Everything the buyer ordered from the same store is collected at once. */
    boolean click(Player player, Shop shop) {
        Orders.Order here = orders.open(player.getUniqueId(), shop.id);
        if (here == null) return false;
        String page = stores.forShop(shop).id;
        List<Orders.Order> all = orders.openOf(player.getUniqueId()).stream().filter(o -> {
            Shop s = shop(o.shop);
            return s != null && stores.forShop(s).id.equals(page);
        }).toList();
        // Collecting at the cashier never costs a delivery fee.
        collect(player, all, null, 0, false);
        return true;
    }

    /** Unconfirmed: first click asks, second click trades. store != null means a delivery. */
    void collect(Player player, List<Orders.Order> list, Store store, int copper, boolean confirmed) {
        for (Orders.Order order : list) {
            Shop shop = shop(order.shop);
            if (shop == null || !shop.ready() || !order.offer.equals(shop.offer())) {
                orders.invalidate(order.shop, shop != null && shop.ready() ? shop.offer() : null);
                return;
            }
            if (store != null && !order.fee.equals(store.feeKey(companies))) {
                orders.toPickup(order);
                say(player, "The delivery terms changed. Collect order #" + order.id + " at the cashier.", NamedTextColor.RED);
                return;
            }
        }
        if (list.isEmpty()) return;
        String key = list.stream().map(o -> o.id + "x" + o.qty).sorted().collect(java.util.stream.Collectors.joining(","));
        long now = System.currentTimeMillis();
        Confirm c = confirms.get(player.getUniqueId());
        if (!confirmed && (c == null || !c.order.equals(key) || c.until < now)) {
            confirms.put(player.getUniqueId(), new Confirm(key, now + 10_000));
            for (Orders.Order o : list) say(player, "#" + o.id + ": " + o.summary, NamedTextColor.YELLOW);
            say(player, "Click again to pay and collect everything.", NamedTextColor.GOLD);
            return;
        }
        confirms.remove(player.getUniqueId());
        String problem = exchange(player, list, store, copper);
        if (problem != null) say(player, problem, NamedTextColor.RED);
        else say(player, "Here is your order. Thanks for shopping!", NamedTextColor.GREEN);
    }

    boolean depotCanPay(Store store, int copper) {
        Inventory depot = companies.depot(store.courier);
        return depot != null && take(copy(depot.getStorageContents()), new ItemStack(Material.COPPER_INGOT), copper);
    }

    /** Works on copies first. Nothing changes unless every step fits. */
    private String exchange(Player player, List<Orders.Order> list, Store courier, int copper) {
        Map<Inventory, ItemStack[]> chests = new java.util.LinkedHashMap<>();
        Map<Block, Inventory> byBlock = new HashMap<>();
        ItemStack[] bag = copy(player.getInventory().getStorageContents());
        List<ItemStack[]> boxes = new ArrayList<>();
        ItemStack[] packed = new ItemStack[27 * 27];

        for (Orders.Order order : list) {
            Shop shop = shop(order.shop);
            if (!(shop.chest.getState(false) instanceof Chest chest)) return "A shop chest is missing.";
            Inventory inv = byBlock.computeIfAbsent(shop.chest, b -> chest.getInventory());
            ItemStack[] stock = chests.computeIfAbsent(inv, i -> copy(i.getStorageContents()));
            int price = Orders.total(shop.payAmount, order.qty, order.off);
            if (!take(bag, shop.payment, price)) return "You do not have all of the payment with you.";
            if (!take(stock, shop.item, shop.amount * order.qty)) return "The shop is out of stock.";
            for (ItemStack extra : shop.extras) {
                int n = extra.getAmount() * order.qty;
                if (!take(stock, extra, n)) return "The shop is out of a bundle item.";
                if (!put(packed, extra, n)) return "That is too much for one trip.";
            }
            if (!put(stock, shop.payment, price)) return "A shop chest is full. Tell " + shop.ownerName + ".";
            if (!put(packed, shop.item, shop.amount * order.qty)) return "That is too much for one trip.";
        }
        ItemStack[] first = chests.values().iterator().next();
        String seller = shop(list.getFirst().shop).ownerName;

        if (courier != null) {
            boolean company = !courier.courier.equals("self");
            Inventory depot = company ? companies.depot(courier.courier) : null;
            if (company && depot == null) return "The delivery company has no depot chest.";
            ItemStack[] till = company ? chests.computeIfAbsent(depot, i -> copy(i.getStorageContents())) : null;
            if (courier.feeAmount > 0) {
                if (!take(bag, courier.fee, courier.feeAmount)) return "You do not have the delivery fee with you.";
                int share = company ? courier.feeAmount * courier.split / 100 : 0;
                if (share > 0 && !put(till, courier.fee, share)) return "The delivery depot is full.";
                if (!put(first, courier.fee, courier.feeAmount - share)) return "The shop chest is full. Tell " + seller + ".";
            }
            if (copper > 0 && !take(till, new ItemStack(Material.COPPER_INGOT), copper)) {
                return "The delivery company has no copper for the golem (" + copper + " ingots).";
            }
        }

        // One shulker box per 27 slots of goods, not one per order.
        for (int from = 0; from < packed.length && packed[from] != null; from += 27) {
            ItemStack box = null;
            for (ItemStack[] stock : chests.values()) if ((box = takeEmptyBox(stock)) != null) break;
            if (box == null) return "The shop needs more empty shulker boxes. Tell " + seller + ".";
            BlockStateMeta meta = (BlockStateMeta) box.getItemMeta();
            ShulkerBox inside = (ShulkerBox) meta.getBlockState();
            inside.getInventory().setContents(java.util.Arrays.copyOfRange(packed, from, from + 27));
            meta.setBlockState(inside);
            box.setItemMeta(meta);
            if (!put(bag, box, 1)) return "Free up more inventory slots first.";
        }

        try {
            for (Orders.Order o : list) journal("BEGIN", player, shop(o.shop), o); // no log, no trade
        } catch (IOException e) {
            plugin.getLogger().severe("Could not write trades.log: " + e.getMessage());
            return "Could not save the trade, tell an admin.";
        }
        list.forEach(orders::complete); // first, so a save error stops the trade before items move
        chests.forEach(Inventory::setStorageContents);
        player.getInventory().setStorageContents(bag);
        // Write inventories to disk right away to keep the crash window small.
        player.saveData();
        if (plugin.getConfig().getBoolean("save-world-after-pickup", true)) {
            byBlock.keySet().stream().map(Block::getWorld).distinct().forEach(org.bukkit.World::save);
        }
        for (Orders.Order order : list) {
            Shop shop = shop(order.shop);
            try {
                journal("DONE", player, shop, order);
                accounts.addSpent(player.getUniqueId(), values.of(shop.payment, Orders.total(shop.payAmount, order.qty, order.off)));
                Store page = stores.forShop(shop);
                sales.add(new Sales.Sale(System.currentTimeMillis(), order.id, page.id, page.name, shop.owner,
                        shop.ownerName, player.getUniqueId(), player.getName(), order.summary,
                        courier == null ? "" : "delivered by " + courier.courierName(companies) + " in "
                                + Math.max(1, (System.currentTimeMillis() - order.created) / 60_000) + " min, fee "
                                + courier.feeText(companies) + ", company share " + (courier.courier.equals("self") ? 0 : courier.split) + "%"));
            } catch (IOException e) {
                plugin.getLogger().severe("Trade " + order.id + " happened but was not fully recorded: " + e.getMessage());
            }
        }
        return null;
    }

    static ItemStack[] copy(ItemStack[] from) {
        ItemStack[] to = new ItemStack[from.length];
        for (int i = 0; i < from.length; i++) to[i] = from[i] == null ? null : from[i].clone();
        return to;
    }

    static boolean take(ItemStack[] slots, ItemStack like, int amount) {
        for (int i = 0; i < slots.length && amount > 0; i++) {
            if (slots[i] == null || !slots[i].isSimilar(like)) continue;
            int used = Math.min(amount, slots[i].getAmount());
            amount -= used;
            if (used == slots[i].getAmount()) slots[i] = null;
            else slots[i].setAmount(slots[i].getAmount() - used);
        }
        return amount == 0;
    }

    static boolean put(ItemStack[] slots, ItemStack like, int amount) {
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
