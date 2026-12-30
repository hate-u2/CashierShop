package dev.hateu2.cashiershop;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import org.bukkit.block.Block;
import java.util.List;

public final class CashierShop extends JavaPlugin implements Listener {
    private ShopStore store;
    private WebServer web;
    private Accounts accounts;
    private Cashiers cashiers;
    private Orders orders;
    private Pickup pickup;
    private Values values;
    private volatile List<Listing> listings = List.of();
    private volatile List<StorePage> pages = List.of();
    private Stores stores;
    private Companies companies;
    private Features features;
    private volatile List<CompanyPage> companyPages = List.of();
    private Delivery delivery;
    private Reviews reviews;
    private Sales sales;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        store = new ShopStore(this);
        store.load();
        stores = new Stores(this);
        companies = new Companies(this, stores);
        ShopListener shopListener = new ShopListener(this, store, stores);
        getServer().getPluginManager().registerEvents(shopListener, this);
        try {
            accounts = new Accounts(getDataFolder().toPath().resolve("players.properties"), System::currentTimeMillis);
            orders = new Orders(getDataFolder().toPath().resolve("orders.properties"), System::currentTimeMillis);
            reviews = new Reviews(getDataFolder().toPath().resolve("reviews.properties"));
            sales = new Sales(getDataFolder().toPath().resolve("sales.log"));
        } catch (IOException e) {
            getLogger().severe("Could not read saved data, disabling: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        Values values = new Values(this);
        getCommand("value").setExecutor(values);
        this.values = values;
        pickup = new Pickup(orders, accounts, values, this, sales, stores);
        store.onRemove = shop -> orders.invalidate(shop.id, null);
        cashiers = new Cashiers(this, store, pickup);
        delivery = new Delivery(this, orders, store, stores, pickup);
        StoreGui storeGui = new StoreGui(this, stores, store);
        companies.wire(orders, pickup);
        pickup.shops = store;
        pickup.companies = companies;
        delivery.companies = companies;
        storeGui.companies = companies;
        getServer().getPluginManager().registerEvents(companies, this);
        getCommand("delivery").setExecutor(companies);
        features = new Features(this, store, orders, companies, sales, new Discord(getLogger()));
        getCommand("shopset").setExecutor(features);
        cashiers.features = features;
        Hints hints = new Hints(stores, orders, companies);
        for (String name : List.of("cashier", "store", "value", "delivery", "shopset")) getCommand(name).setTabCompleter(hints);
        shopListener.features = features;
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(storeGui, this);
        getServer().getPluginManager().registerEvents(cashiers, this);
        getServer().getPluginManager().registerEvents(delivery, this);
        getCommand("store").setExecutor(storeGui);
        getCommand("cashier").setExecutor(cashiers);
        new AdminCommand(this, store, stores, orders, accounts, reviews, storeGui).register();
        getServer().getOnlinePlayers().forEach(this::seen);
        // Snapshot on the main thread every 2 seconds; the website only reads the snapshot.
        Bukkit.getScheduler().runTaskTimer(this, this::snapshot, 1L, 40L);
        delivery.start();
        Bukkit.getScheduler().runTaskTimer(this, features::check, 200L, 1200L);
        if (getServer().getPluginManager().getPlugin("DiscordSRV") == null) {
            getLogger().warning("DiscordSRV is not installed: nobody can log in on the website.");
        }
        startWeb();
    }

    @Override
    public void onDisable() {
        if (web != null) web.stop();
        if (delivery != null) delivery.stop();
        if (store != null) store.save();
        if (stores != null) stores.save();
        if (companies != null) companies.save();
    }

    /** what = all, config, shops or web. Returns an error message, or null. Main thread only. */
    String reload(String what) {
        boolean all = what.equals("all");
        // Check every file first: a typo must never wipe shops.
        for (String file : List.of("config.yml", "values.yml", "shops.yml", "stores.yml", "companies.yml")) {
            var path = new java.io.File(getDataFolder(), file);
            if (!path.exists()) continue;
            try {
                new org.bukkit.configuration.file.YamlConfiguration().load(path);
            } catch (IOException | org.bukkit.configuration.InvalidConfigurationException e) {
                getLogger().warning(file + " is broken: " + e.getMessage());
                return "Nothing reloaded: " + file + " has a mistake, see the console.";
            }
        }
        try {
            if (all || what.equals("config")) {
                reloadConfig();
                values.reload();
            }
            if (all || what.equals("shops")) {
                // Open menus and couriers point at the old objects.
                for (var player : getServer().getOnlinePlayers()) {
                    var holder = player.getOpenInventory().getTopInventory().getHolder(false);
                    if (holder != null && holder.getClass().getPackageName().equals(getClass().getPackageName())) {
                        player.closeInventory();
                    }
                }
                delivery.stop(); // delivery orders set off again by themselves
                stores.reload();
                companies.load();
                store.reload();
                for (var order : orders.allOpen()) {
                    if (store.all().stream().noneMatch(s -> s.id.equals(order.shop))) orders.adminCancel(order.id);
                }
            }
            snapshot();
        } catch (RuntimeException e) {
            getLogger().log(java.util.logging.Level.SEVERE, "Reload failed", e);
            return "Reload failed, see the console.";
        }
        // A changed address, port or certificate needs a website restart.
        if (all || what.equals("web") || what.equals("config")) {
            if (web != null) web.stop();
            web = null;
            startWeb();
            if (web == null) return "Reloaded, but the website did not start. See the console.";
        }
        return null;
    }

    String websiteStatus() {
        if (web == null) return "not running";
        String url = getConfig().getString("web.public-url", "").trim();
        return url.isEmpty() ? "http on port " + getConfig().getInt("web.port", 8001) : url;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        seen(e.getPlayer());
    }

    private void seen(org.bukkit.entity.Player player) {
        var url = player.getPlayerProfile().getTextures().getSkin();
        try {
            accounts.seen(player.getUniqueId(), player.getName(), url == null ? "" : url.toString());
        } catch (IOException e) {
            getLogger().severe("Could not save players: " + e.getMessage());
        }
    }

    private void startWeb() {
        String url = getConfig().getString("web.public-url", "").trim();
        int port = getConfig().getInt("web.port", 8001);
        String bind = url.isEmpty() ? "0.0.0.0" : getConfig().getString("web.bind", "127.0.0.1");
        String certificate = getConfig().getString("web.certificate", "self-signed");
        String password = getConfig().getString("web.keystore-password", "changeit");
        try {
            Path keystore = null;
            if (url.startsWith("https://") && !certificate.equalsIgnoreCase("proxy")) {
                if (certificate.equalsIgnoreCase("file")) {
                    keystore = getDataFolder().toPath().resolve(getConfig().getString("web.keystore-file", "keystore.p12"));
                } else {
                    keystore = getDataFolder().toPath().resolve("self-signed.p12");
                    WebServer.selfSigned(keystore, password);
                }
            }
            web = new WebServer(bind, port, keystore, password,
                    getConfig().getString("web.assets-url"), () -> listings, accounts,
                    url.startsWith("https://"), certificate.equalsIgnoreCase("proxy"), orders,
                    () -> pages, reviews, sales, new Discord(getLogger()), () -> companyPages, features);
            String ip = Bukkit.getIp().isBlank() ? "YOUR-SERVER-IP" : Bukkit.getIp();
            if (keystore == null && !url.startsWith("https://")) {
                getLogger().warning("Plain http: website logins are not encrypted. Use https for real players.");
            }
            getLogger().info("Shop website: " + (url.isEmpty() ? "http://" + ip + ":" + port : url));
        } catch (Exception e) {
            getLogger().severe("Website did not start: " + e);
        }
    }

    private void snapshot() {
        store.refreshStock();
        cashiers.sweep();
        store.all().stream().filter(Shop::ready).forEach(s -> orders.invalidate(s.id, s.offer()));
        pickup.notifyPlayers();
        List<Listing> rows = new ArrayList<>();
        for (Shop s : store.all()) {
            if (!s.ready()) continue;
            Store page = stores.forShop(s);
            Block c = s.chest;
            rows.add(new Listing(s.id, s.offer(), assetId(s.item), name(s.item), s.amount,
                    assetId(s.payment), name(s.payment), s.payAmount, s.ownerName, s.stock, isCustom(s.item),
                    values.of(s.payment, s.payAmount).toPlainString(), page.id, c.getWorld().getName(),
                    c.getX(), c.getY(), c.getZ(), page.feeKey(companies), page.feeText(companies), page.courierName(companies), details(s),
                    s.sale(), s.saleUntil, s.buying, s.coupon, s.couponPercent));
        }
        listings = List.copyOf(rows);
        companyPages = companies.all().stream().map(c -> new CompanyPage(c.id, c.name, c.owner)).toList();
        List<StorePage> snapshot = new ArrayList<>();
        for (Store s : stores.all()) {
            Accounts.Player owner = accounts.player(s.owner);
            String ownerName = owner != null ? owner.name()
                    : java.util.Objects.requireNonNullElse(Bukkit.getOfflinePlayer(s.owner).getName(), "?");
            List<String> decor = new ArrayList<>();
            for (ItemStack item : s.decor) if (item != null) decor.add(assetId(item));
            snapshot.add(new StorePage(s.id, s.owner, ownerName, owner == null ? "" : owner.skin(), s.name,
                    s.description, s.wall.getKey().getKey(), s.awning.getKey().getKey(),
                    s.stripe.getKey().getKey(), s.painting, List.copyOf(decor), s.feeText(companies),
                    s.courierName(companies), s.news, s.titleColor, s.effect,
                    s.backdrop == null ? "" : s.backdrop.getKey().getKey()));
        }
        pages = List.copyOf(snapshot);
    }

    static String name(ItemStack stack) {
        return PlainTextComponentSerializer.plainText().serialize(stack.effectiveName());
    }

    private static List<String> details(Shop s) {
        List<String> out = info(s.item);
        for (ItemStack e : s.extras) out.add("+ " + e.getAmount() + " x " + name(e));
        return out;
    }

    /** Enchants, stored enchants (books) and durability, shown on the website. */
    private static List<String> info(ItemStack stack) {
        List<String> out = new ArrayList<>();
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return out;
        var enchants = new java.util.LinkedHashMap<>(meta.getEnchants());
        if (meta instanceof org.bukkit.inventory.meta.EnchantmentStorageMeta book) enchants.putAll(book.getStoredEnchants());
        enchants.forEach((e, level) -> {
            String[] words = e.getKey().getKey().replace('_', ' ').split(" ");
            for (int i = 0; i < words.length; i++) words[i] = Character.toUpperCase(words[i].charAt(0)) + words[i].substring(1);
            String roman = level >= 1 && level <= 10
                    ? List.of("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X").get(level - 1) : level.toString();
            out.add(String.join(" ", words) + (e.getMaxLevel() == 1 && level == 1 ? "" : " " + roman));
        });
        int max = stack.getType().getMaxDurability();
        if (max > 0 && meta instanceof org.bukkit.inventory.meta.Damageable d && d.hasDamage()) {
            out.add("Durability " + (max - d.getDamage()) + "/" + max);
        }
        return out;
    }

    /** The vanilla id used to find the picture. Never a resource pack texture. */
    private static String assetId(ItemStack stack) {
        ItemMeta meta = stack.getItemMeta();
        if (meta != null && meta.hasItemModel()) {
            NamespacedKey model = meta.getItemModel();
            if (model != null && model.getNamespace().equals("minecraft")) return model.getKey();
        }
        return stack.getType().getKey().getKey();
    }

    private static boolean isCustom(ItemStack stack) {
        return !stack.isSimilar(new ItemStack(stack.getType()));
    }
}
