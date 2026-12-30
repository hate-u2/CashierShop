package dev.hateu2.cashiershop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** /shopset, selling to buy orders, stock warnings, restock alerts and the weekly leaderboard. */
final class Features implements CommandExecutor {
    private static final long WEEK = 7 * 24 * 3_600_000L;

    private final CashierShop plugin;
    private final ShopStore shops;
    private final Orders orders;
    private final Companies companies;
    private final Sales sales;
    private final Discord discord;
    private final Set<String> wishes = new HashSet<>(); // "shop uuid"; the website thread adds
    private final Set<String> warned = new HashSet<>();
    private final Map<UUID, String> confirms = new HashMap<>();
    private final Map<UUID, Long> confirmUntil = new HashMap<>();

    Features(CashierShop plugin, ShopStore shops, Orders orders, Companies companies, Sales sales, Discord discord) {
        this.plugin = plugin;
        this.shops = shops;
        this.orders = orders;
        this.companies = companies;
        this.sales = sales;
        this.discord = discord;
        try {
            Path file = file("wishlist.txt");
            if (Files.exists(file)) wishes.addAll(Files.readAllLines(file));
        } catch (IOException e) {
            plugin.getLogger().warning("Could not read wishlist.txt: " + e.getMessage());
        }
    }

    private Path file(String name) { return plugin.getDataFolder().toPath().resolve(name); }

    synchronized void wish(String shop, UUID player) {
        if (wishes.add(shop + " " + player)) saveWishes();
    }

    private void saveWishes() {
        try {
            Files.write(file("wishlist.txt"), wishes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- /shopset ----

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;
        Block b = p.getTargetBlockExact(5);
        Shop shop = b == null ? null : shops.bySign(b) != null ? shops.bySign(b) : shops.byChest(b);
        if (shop == null || !shop.owner.equals(p.getUniqueId())) {
            say(p, "Look at your own shop sign or chest.", NamedTextColor.RED);
            return true;
        }
        String what = args.length > 0 ? args[0].toLowerCase() : "";
        String a = args.length > 1 ? args[1] : "";
        String c = args.length > 2 ? args[2] : "";
        boolean off = a.equalsIgnoreCase("off");
        int percent = number(what.equals("sale") ? a : c);
        if (what.equals("bundle") && a.equalsIgnoreCase("clear")) shop.extras.clear();
        else if (what.equals("bundle") && a.equalsIgnoreCase("add")) {
            ItemStack held = p.getInventory().getItemInMainHand();
            if (held.isEmpty() || Tag.SHULKER_BOXES.isTagged(held.getType()) || shop.buying
                    || shop.item != null && held.isSimilar(shop.item)
                    || shop.extras.stream().anyMatch(held::isSimilar) || shop.extras.size() >= 8) {
                say(p, "Hold a different item (no shulkers, 8 at most, not for buy orders).", NamedTextColor.RED);
                return true;
            }
            shop.extras.add(held.clone());
        } else if (what.equals("sale") && off) shop.saleUntil = 0;
        else if (what.equals("sale") && percent >= 1 && percent <= 90 && number(c) >= 1 && number(c) <= 168) {
            shop.salePercent = percent;
            shop.saleUntil = System.currentTimeMillis() + number(c) * 3_600_000L;
        } else if (what.equals("coupon") && off) shop.coupon = "";
        else if (what.equals("coupon") && a.matches("[A-Za-z0-9]{3,16}") && percent >= 1 && percent <= 90) {
            shop.coupon = a;
            shop.couponPercent = percent;
        } else if (what.equals("buy")) {
            shop.buying = !shop.buying;
            shop.extras.clear();
        } else {
            say(p, "/shopset bundle add|clear, sale <percent> <hours>|off, coupon <code> <percent>|off, buy", NamedTextColor.YELLOW);
            return true;
        }
        shops.refreshStock();
        shops.save();
        say(p, what.equals("buy") ? "Buy order: " + (shop.buying ? "on" : "off") : "Shop updated.", NamedTextColor.GREEN);
        return true;
    }

    private static int number(String s) { return s.matches("\\d{1,3}") ? Integer.parseInt(s) : 0; }

    // ---- selling to a buy order: first click asks, second trades ----

    void sell(Player p, Shop shop) {
        if (p.getUniqueId().equals(shop.owner)) return;
        String offer = shop.id + shop.offer();
        long now = System.currentTimeMillis();
        String deal = shop.amount + " x " + CashierShop.name(shop.item) + " for " + shop.payAmount + " x " + CashierShop.name(shop.payment);
        if (!offer.equals(confirms.get(p.getUniqueId())) || confirmUntil.getOrDefault(p.getUniqueId(), 0L) < now) {
            confirms.put(p.getUniqueId(), offer);
            confirmUntil.put(p.getUniqueId(), now + 10_000);
            say(p, shop.ownerName + " buys " + deal + ". Click again to sell.", NamedTextColor.YELLOW);
            return;
        }
        confirms.remove(p.getUniqueId());
        if (!(shop.chest.getState(false) instanceof Chest chest)) return;
        Inventory inv = chest.getInventory();
        ItemStack[] stock = Pickup.copy(inv.getStorageContents());
        ItemStack[] bag = Pickup.copy(p.getInventory().getStorageContents());
        String problem = !Pickup.take(bag, shop.item, shop.amount) ? "You do not have the items."
                : !Pickup.take(stock, shop.payment, shop.payAmount) ? "The shop cannot pay right now."
                : !Pickup.put(stock, shop.item, shop.amount) ? "The shop chest is full."
                : !Pickup.put(bag, shop.payment, shop.payAmount) ? "Free up an inventory slot first." : null;
        if (problem != null) {
            say(p, problem, NamedTextColor.RED);
            return;
        }
        inv.setStorageContents(stock);
        p.getInventory().setStorageContents(bag);
        p.saveData();
        if (plugin.getConfig().getBoolean("save-world-after-pickup", true)) shop.chest.getWorld().save();
        say(p, "Sold " + deal + ".", NamedTextColor.GREEN);
        try {
            sales.add(new Sales.Sale(now, UUID.randomUUID().toString().substring(0, 8), shop.store, shop.ownerName,
                    shop.owner, shop.ownerName, p.getUniqueId(), p.getName(), "Buy order: " + deal, "buy order"));
        } catch (IOException e) {
            plugin.getLogger().severe("Could not record a buy order trade: " + e.getMessage());
        }
    }

    // ---- runs once a minute on the main thread ----

    void check() {
        for (Shop s : shops.all()) {
            if (!s.ready() || !s.chest.getWorld().isChunkLoaded(s.chest.getX() >> 4, s.chest.getZ() >> 4)) continue;
            if (!(s.chest.getState(false) instanceof Chest chest)) continue;
            String item = CashierShop.name(s.item);
            warn(s.id + "stock", s.stock / s.amount < 3, s.owner, s.buying
                    ? "Your buy order for " + item + " is running out of payment."
                    : "Your shop selling " + item + " is low on stock.");
            boolean noBox = !s.buying && java.util.Arrays.stream(chest.getInventory().getStorageContents())
                    .noneMatch(i -> i != null && Tag.SHULKER_BOXES.isTagged(i.getType()));
            warn(s.id + "box", noBox, s.owner, "Your shop selling " + item + " has no empty shulker boxes.");
        }
        for (Companies.Company c : companies.all()) {
            Inventory depot = c.auto ? companies.depot(c.id) : null;
            if (depot != null) {
                warn(c.id + "copper", ShopStore.count(depot, new ItemStack(Material.COPPER_INGOT)) < 10, c.owner,
                        c.name + " is low on golem copper.");
            }
        }
        restocked();
        weekly();
    }

    /** Warns once, and again only after the problem was fixed and came back. */
    private void warn(String key, boolean bad, UUID owner, String text) {
        if (!bad) warned.remove(key);
        else if (warned.add(key)) message(owner, text);
    }

    private void message(UUID to, String text) {
        Player p = Bukkit.getPlayer(to);
        if (p != null) say(p, text, NamedTextColor.GOLD);
        else discord.send(to, text);
    }

    private synchronized void restocked() {
        boolean changed = false;
        for (String wish : List.copyOf(wishes)) {
            String[] part = wish.split(" ");
            Shop s = shops.all().stream().filter(x -> x.id.equals(part[0])).findFirst().orElse(null);
            if (s != null && (!s.ready() || s.stock - orders.reserved(s.id, s.amount) < s.amount)) continue;
            if (s != null) message(UUID.fromString(part[1]), CashierShop.name(s.item) + " is back in stock at " + s.ownerName + "'s shop.");
            wishes.remove(wish);
            changed = true;
        }
        if (changed) saveWishes();
    }

    private void weekly() {
        String channel = plugin.getConfig().getString("leaderboard-channel-id", "");
        if (channel.isBlank()) return;
        try {
            Path last = file("leaderboard-posted.txt");
            long now = System.currentTimeMillis();
            if (Files.exists(last) && now - Long.parseLong(Files.readString(last).trim()) < WEEK) return;
            if (discord.post(channel, "**Market this week**\n" + leaderboard(sales))) {
                Files.writeString(last, Long.toString(now), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            }
        } catch (IOException | NumberFormatException e) {
            plugin.getLogger().warning("Leaderboard not posted: " + e.getMessage());
        }
    }

    /** Top shops by sales and fastest couriers by average delivery time, last 7 days. Any thread. */
    static String leaderboard(Sales sales) {
        long since = System.currentTimeMillis() - WEEK;
        List<Sales.Sale> week = sales.find(s -> s.time() > since && !s.delivery().equals("buy order"), 10_000);
        List<String> out = new ArrayList<>();
        out.add("Top shops:");
        week.stream().collect(Collectors.groupingBy(Sales.Sale::storeName, Collectors.counting())).entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(5)
                .forEach(e -> out.add(e.getKey() + ": " + e.getValue() + " sales"));
        var pattern = java.util.regex.Pattern.compile("delivered by (.+?) in (\\d+) min.*");
        Map<String, List<Integer>> times = new HashMap<>();
        for (Sales.Sale s : week) {
            var m = pattern.matcher(s.delivery());
            if (m.matches()) times.computeIfAbsent(m.group(1), k -> new ArrayList<>()).add(Integer.parseInt(m.group(2)));
        }
        out.add("Fastest couriers:");
        times.entrySet().stream().filter(e -> !e.getKey().equals("the shop owner"))
                .map(e -> Map.entry(e.getKey(), e.getValue().stream().mapToInt(Integer::intValue).average().orElse(0)))
                .sorted(Comparator.comparingDouble(Map.Entry<String, Double>::getValue)).limit(5)
                .forEach(e -> out.add(e.getKey() + ": " + Math.round(e.getValue()) + " min on average"));
        return String.join("\n", out);
    }

    private static void say(Player p, String text, NamedTextColor color) {
        p.sendMessage(Component.text(text, color));
    }
}
