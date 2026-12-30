package dev.hateu2.cashiershop;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

final class ShopStore {
    private final JavaPlugin plugin;
    private final File file;
    private final Map<Block, Shop> bySign = new LinkedHashMap<>();
    private final Map<String, ConfigurationSection> unloaded = new LinkedHashMap<>();

    Consumer<Shop> onRemove = shop -> { };

    ShopStore(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "shops.yml");
    }

    Shop bySign(Block sign) { return bySign.get(sign); }

    Collection<Shop> all() { return bySign.values(); }

    /** The shop using this chest block, including the other half of a double chest. */
    Shop byChest(Block block) {
        // Cheap type check first: hoppers call this constantly.
        if (block.getType() != Material.CHEST && block.getType() != Material.TRAPPED_CHEST) return null;
        if (!(block.getState(false) instanceof Chest chest)) return null;
        List<Block> halves = new ArrayList<>();
        halves.add(block);
        if (chest.getInventory() instanceof DoubleChestInventory dc) {
            if (dc.getLeftSide().getLocation() != null) halves.add(dc.getLeftSide().getLocation().getBlock());
            if (dc.getRightSide().getLocation() != null) halves.add(dc.getRightSide().getLocation().getBlock());
        }
        for (Shop shop : bySign.values()) {
            if (halves.contains(shop.chest)) return shop;
        }
        return null;
    }

    void add(Shop shop) {
        bySign.put(shop.sign, shop);
        save();
    }

    void remove(Shop shop) {
        bySign.remove(shop.sign);
        onRemove.accept(shop);
        save();
    }

    void refreshStock() {
        // Forget shops whose sign is gone (pistons, world edits).
        for (Shop shop : List.copyOf(bySign.values())) {
            if (isLoaded(shop.sign) && !Tag.ALL_SIGNS.isTagged(shop.sign.getType())) remove(shop);
        }
        for (Shop shop : bySign.values()) {
            Block c = shop.chest;
            if (shop.item == null || !isLoaded(c)) continue;
            if (!(c.getState() instanceof Chest chest)) { shop.stock = 0; continue; }
            Inventory inv = chest.getInventory();
            if (shop.buying) { // how much it can still afford
                shop.stock = shop.payment == null ? 0 : count(inv, shop.payment) / shop.payAmount * shop.amount;
                continue;
            }
            int count = count(inv, shop.item);
            for (ItemStack extra : shop.extras) {
                count = Math.min(count, count(inv, extra) / extra.getAmount() * shop.amount);
            }
            shop.stock = count;
        }
    }

    static int count(Inventory inv, ItemStack like) {
        int n = 0;
        for (ItemStack stack : inv.getStorageContents()) {
            if (stack != null && stack.isSimilar(like)) n += stack.getAmount();
        }
        return n;
    }

    private static boolean isLoaded(Block b) {
        return b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4);
    }

    /** Reads shops.yml again. Keeps the old shops if that fails. */
    void reload() {
        Map<Block, Shop> oldShops = new LinkedHashMap<>(bySign);
        Map<String, ConfigurationSection> oldUnloaded = new LinkedHashMap<>(unloaded);
        bySign.clear();
        unloaded.clear();
        try {
            load();
        } catch (RuntimeException e) {
            bySign.clear();
            bySign.putAll(oldShops);
            unloaded.clear();
            unloaded.putAll(oldUnloaded);
            throw e;
        }
    }

    void load() {
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        for (String key : yml.getKeys(false)) {
            ConfigurationSection s = yml.getConfigurationSection(key);
            if (s == null) continue;
            World world = Bukkit.getWorld(s.getString("world", ""));
            List<Integer> at = s.getIntegerList("sign");
            List<Integer> chest = s.getIntegerList("chest");
            if (world == null || at.size() != 3 || chest.size() != 3) {
                plugin.getLogger().warning("Shop " + key + " could not be loaded, keeping it in shops.yml");
                unloaded.put(key, s);
                continue;
            }
            Shop shop = new Shop(world.getBlockAt(at.get(0), at.get(1), at.get(2)),
                    world.getBlockAt(chest.get(0), chest.get(1), chest.get(2)),
                    UUID.fromString(s.getString("owner")), s.getString("owner-name", "?"));
            shop.id = s.getString("id", shop.id);
            shop.store = s.getString("store", "");
            shop.item = decode(s.getString("item"));
            shop.payment = decode(s.getString("payment"));
            shop.amount = s.getInt("amount", 1);
            shop.payAmount = s.getInt("pay-amount", 1);
            shop.stock = s.getInt("stock", 0);
            for (String text : s.getStringList("extras")) shop.extras.add(decode(text));
            shop.salePercent = s.getInt("sale");
            shop.saleUntil = s.getLong("sale-until");
            shop.coupon = s.getString("coupon", "");
            shop.couponPercent = s.getInt("coupon-percent");
            shop.buying = s.getBoolean("buying");
            String cashier = s.getString("cashier");
            if (cashier != null) shop.cashier = UUID.fromString(cashier);
            bySign.put(shop.sign, shop);
        }
        save(); // keeps the ids given to shops from older versions
    }

    void save() {
        YamlConfiguration yml = new YamlConfiguration();
        unloaded.forEach(yml::set);
        for (Shop shop : bySign.values()) {
            Block b = shop.sign;
            String key = b.getWorld().getName() + "_" + b.getX() + "_" + b.getY() + "_" + b.getZ();
            ConfigurationSection s = yml.createSection(key.replace('.', '-'));
            s.set("world", b.getWorld().getName());
            s.set("sign", List.of(b.getX(), b.getY(), b.getZ()));
            s.set("chest", List.of(shop.chest.getX(), shop.chest.getY(), shop.chest.getZ()));
            s.set("owner", shop.owner.toString());
            s.set("owner-name", shop.ownerName);
            s.set("id", shop.id);
            s.set("store", shop.store);
            s.set("item", encode(shop.item));
            s.set("payment", encode(shop.payment));
            s.set("amount", shop.amount);
            s.set("pay-amount", shop.payAmount);
            s.set("stock", shop.stock);
            s.set("extras", shop.extras.stream().map(ShopStore::encode).toList());
            s.set("sale", shop.salePercent);
            s.set("sale-until", shop.saleUntil);
            s.set("coupon", shop.coupon);
            s.set("coupon-percent", shop.couponPercent);
            s.set("buying", shop.buying);
            s.set("cashier", shop.cashier == null ? null : shop.cashier.toString());
        }
        try {
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save shops.yml: " + e.getMessage());
        }
    }

    private static String encode(ItemStack stack) {
        return stack == null ? null : Base64.getEncoder().encodeToString(stack.serializeAsBytes());
    }

    private static ItemStack decode(String text) {
        return text == null ? null : ItemStack.deserializeBytes(Base64.getDecoder().decode(text));
    }
}
