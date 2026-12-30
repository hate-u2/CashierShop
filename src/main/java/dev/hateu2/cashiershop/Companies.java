package dev.hateu2.cashiershop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Delivery companies (companies.yml), /delivery, hand deliveries and depot protection. Main thread only. */
final class Companies implements CommandExecutor, Listener {
    static final class Company {
        String id, name, world = "";
        UUID owner;
        int x, y, z;
        boolean auto;
        private long warned;

        /** Where golems set off from, or null without a depot. */
        Location location() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y + 1, z + 0.5);
        }

        boolean warn() {
            if (System.currentTimeMillis() - warned < 300_000) return false;
            warned = System.currentTimeMillis();
            return true;
        }
    }

    private record Offer(String order, UUID driver, long until) { }

    private final CashierShop plugin;
    private final Stores stores;
    private final Map<String, Company> companies = new LinkedHashMap<>();
    private final Map<UUID, Offer> offers = new HashMap<>();
    private Orders orders;
    private Pickup pickup;

    Companies(CashierShop plugin, Stores stores) {
        this.plugin = plugin;
        this.stores = stores;
        load();
    }

    void wire(Orders orders, Pickup pickup) {
        this.orders = orders;
        this.pickup = pickup;
    }

    Company get(String id) { return companies.get(id); }

    Collection<Company> all() { return companies.values(); }

    private Company of(UUID owner) {
        return companies.values().stream().filter(c -> c.owner.equals(owner)).findFirst().orElse(null);
    }

    Inventory depot(String id) {
        Company c = companies.get(id);
        if (c == null || Bukkit.getWorld(c.world) == null) return null;
        return Bukkit.getWorld(c.world).getBlockAt(c.x, c.y, c.z).getState(false) instanceof Chest chest
                ? chest.getInventory() : null;
    }

    void tell(Company c, String text) {
        Player p = Bukkit.getPlayer(c.owner);
        if (p != null) say(p, text, NamedTextColor.GOLD);
    }

    /** Sends the company the terms a store is offering. */
    void ask(Store s) {
        Company c = companies.get(s.courier);
        Player p = c == null ? null : Bukkit.getPlayer(c.owner);
        if (p == null) return;
        String cmd = "/delivery accept " + s.id + " " + s.split;
        p.sendMessage(Component.text(s.name + " offers you " + s.split + "% of their delivery fee. [Click to accept]",
                NamedTextColor.GOLD).clickEvent(ClickEvent.suggestCommand(cmd)));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;
        String what = args.length == 0 ? "help" : args[0].toLowerCase();
        String arg = args.length > 1 ? args[1] : "";
        Company mine = of(p.getUniqueId());
        switch (what) {
            case "create" -> {
                String name = args.length < 2 ? "" : String.join(" ", List.of(args).subList(1, args.length)).strip();
                if (mine != null) say(p, "You already run " + mine.name + ".", NamedTextColor.RED);
                else if (companies.values().stream().anyMatch(c -> c.name.equalsIgnoreCase(name))) say(p, "That name is taken.", NamedTextColor.RED);
                else if (name.isEmpty() || name.startsWith("<") || name.length() > 32) say(p, "/delivery create <name, up to 32 letters>", NamedTextColor.RED);
                else {
                    Company c = new Company();
                    c.id = UUID.randomUUID().toString().substring(0, 8);
                    c.name = name;
                    c.owner = p.getUniqueId();
                    companies.put(c.id, c);
                    save();
                    say(p, "Created " + name + ". Next, look at a chest and type /delivery depot.", NamedTextColor.GREEN);
                }
            }
            case "depot" -> {
                Block b = p.getTargetBlockExact(5);
                if (mine == null) say(p, "First: /delivery create <name>", NamedTextColor.RED);
                else if (b == null || !(b.getState(false) instanceof Chest)) say(p, "Look at a chest.", NamedTextColor.RED);
                else if (pickup.shops.byChest(b) != null || isDepot(b) && !depotOf(b).equals(mine)) {
                    say(p, "That chest is already in use.", NamedTextColor.RED);
                } else {
                    mine.world = b.getWorld().getName();
                    mine.x = b.getX();
                    mine.y = b.getY();
                    mine.z = b.getZ();
                    save();
                    say(p, "Depot set. Your share goes in here, golem copper comes out of here.", NamedTextColor.GREEN);
                }
            }
            case "auto" -> {
                if (mine == null || mine.location() == null) say(p, "Set up a company and depot first.", NamedTextColor.RED);
                else {
                    mine.auto = !mine.auto;
                    save();
                    say(p, "Golem couriers: " + (mine.auto ? "on" : "off"), NamedTextColor.GREEN);
                }
            }
            case "requests" -> {
                if (mine != null) stores.all().forEach(s -> { if (s.courier.equals(mine.id) && !s.accepted) ask(s); });
            }
            case "accept", "drop" -> {
                Store s = stores.get(arg);
                if (mine == null || s == null || !s.courier.equals(mine.id)) say(p, "No such request.", NamedTextColor.RED);
                else if (what.equals("drop")) {
                    s.courier = "off";
                    s.accepted = false;
                    stores.save();
                    say(p, "Dropped " + s.name + ".", NamedTextColor.GREEN);
                } else if (mine.location() == null) say(p, "Set a depot first: /delivery depot", NamedTextColor.RED);
                else if (args.length < 3 || !args[2].equals(String.valueOf(s.split))) {
                    say(p, "The split changed. Type /delivery requests.", NamedTextColor.RED);
                } else {
                    s.accepted = true;
                    stores.save();
                    say(p, "You now deliver for " + s.name + " at " + s.split + "%.", NamedTextColor.GREEN);
                    Player owner = Bukkit.getPlayer(s.owner);
                    if (owner != null) say(owner, mine.name + " accepted your delivery offer.", NamedTextColor.GREEN);
                }
            }
            case "jobs" -> jobs(p);
            case "hand" -> hand(p, arg);
            case "pay" -> pay(p);
            default -> say(p, "/delivery create, depot, auto, requests, drop <store id>, jobs, hand <order id>", NamedTextColor.YELLOW);
        }
        return true;
    }

    /** The store of an open delivery order that this player may deliver, or null. */
    Store job(Player driver, Orders.Order o) {
        Shop shop = pickup.shop(o.shop);
        Store s = shop == null ? null : stores.get(shop.store);
        if (s == null || !s.offersDelivery(this)) return null;
        UUID courier = s.courier.equals("self") ? s.owner : companies.get(s.courier).owner;
        return courier.equals(driver.getUniqueId()) ? s : null;
    }

    private void jobs(Player p) {
        int found = 0;
        for (Orders.Order o : orders.deliveries()) {
            Player buyer = Bukkit.getPlayer(o.buyer);
            if (buyer == null || job(p, o) == null) continue;
            found++;
            Location at = buyer.getLocation();
            p.sendMessage(Component.text("#" + o.id + " " + buyer.getName() + " at " + at.getBlockX() + " "
                            + at.getBlockY() + " " + at.getBlockZ() + " (" + at.getWorld().getName() + "): " + o.summary,
                    NamedTextColor.YELLOW).clickEvent(ClickEvent.suggestCommand("/delivery hand " + o.id)));
        }
        if (found == 0) say(p, "No deliveries waiting for online buyers.", NamedTextColor.YELLOW);
    }

    private static boolean near(Player a, Player b) {
        return a.getWorld().equals(b.getWorld()) && a.getLocation().distanceSquared(b.getLocation()) <= 36;
    }

    private void hand(Player driver, String id) {
        Orders.Order o = orders.deliveries().stream().filter(x -> x.id.equals(id)).findFirst().orElse(null);
        Player buyer = o == null ? null : Bukkit.getPlayer(o.buyer);
        if (buyer == null || job(driver, o) == null) say(driver, "No delivery of yours with that id.", NamedTextColor.RED);
        else if (!near(driver, buyer)) say(driver, "Stand within 6 blocks of " + buyer.getName() + ".", NamedTextColor.RED);
        else {
            offers.put(buyer.getUniqueId(), new Offer(id, driver.getUniqueId(), System.currentTimeMillis() + 60_000));
            buyer.sendMessage(Component.text(driver.getName() + " has your delivery. [Click to pay and receive]",
                    NamedTextColor.GOLD).clickEvent(ClickEvent.runCommand("/delivery pay")));
            say(driver, "Waiting for " + buyer.getName() + " to pay.", NamedTextColor.YELLOW);
        }
    }

    private void pay(Player buyer) {
        Offer offer = offers.remove(buyer.getUniqueId());
        Player driver = offer == null ? null : Bukkit.getPlayer(offer.driver);
        if (driver == null || offer.until < System.currentTimeMillis() || !near(driver, buyer)) {
            say(buyer, "Nobody is handing you a delivery right now.", NamedTextColor.RED);
            return;
        }
        Orders.Order first = orders.openOf(buyer.getUniqueId()).stream()
                .filter(o -> o.delivery && o.id.equals(offer.order)).findFirst().orElse(null);
        Store store = first == null ? null : job(driver, first);
        if (store == null) return;
        List<Orders.Order> all = orders.openOf(buyer.getUniqueId()).stream()
                .filter(o -> o.delivery && job(driver, o) == store).toList();
        pickup.collect(buyer, all, store, 0, true);
    }

    // ---- depot chests only open for their owner ----

    private Company depotOf(Block b) {
        return companies.values().stream().filter(c -> c.x == b.getX() && c.y == b.getY() && c.z == b.getZ()
                && c.world.equals(b.getWorld().getName())).findFirst().orElse(null);
    }

    private boolean isDepot(Block b) { return depotOf(b) != null; }

    private Company depotOf(Inventory inv) {
        if (inv instanceof DoubleChestInventory dc) {
            Company left = depotOf(dc.getLeftSide());
            return left != null ? left : depotOf(dc.getRightSide());
        }
        Location at = inv.getLocation();
        return at == null ? null : depotOf(at.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        Company c = depotOf(e.getInventory());
        if (c != null && !c.owner.equals(e.getPlayer().getUniqueId()) && !e.getPlayer().hasPermission("cashiershop.admin")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Company c = depotOf(e.getBlock());
        if (c == null) return;
        if (!c.owner.equals(e.getPlayer().getUniqueId()) && !e.getPlayer().hasPermission("cashiershop.admin")) {
            e.setCancelled(true);
        } else {
            c.world = "";
            c.auto = false;
            save();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHopper(InventoryMoveItemEvent e) {
        if (!companies.isEmpty() && depotOf(e.getSource()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) { e.blockList().removeIf(this::isDepot); }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) { e.blockList().removeIf(this::isDepot); }

    // ---- file ----

    void load() {
        File file = new File(plugin.getDataFolder(), "companies.yml");
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        companies.clear();
        for (String id : yml.getKeys(false)) {
            Company c = new Company();
            c.id = id;
            c.name = yml.getString(id + ".name", "Delivery");
            c.owner = UUID.fromString(yml.getString(id + ".owner"));
            c.world = yml.getString(id + ".world", "");
            c.x = yml.getInt(id + ".x");
            c.y = yml.getInt(id + ".y");
            c.z = yml.getInt(id + ".z");
            c.auto = yml.getBoolean(id + ".auto");
            companies.put(id, c);
        }
    }

    void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Company c : companies.values()) {
            yml.set(c.id + ".name", c.name);
            yml.set(c.id + ".owner", c.owner.toString());
            yml.set(c.id + ".world", c.world);
            yml.set(c.id + ".x", c.x);
            yml.set(c.id + ".y", c.y);
            yml.set(c.id + ".z", c.z);
            yml.set(c.id + ".auto", c.auto);
        }
        try {
            yml.save(new File(plugin.getDataFolder(), "companies.yml"));
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save companies.yml: " + e.getMessage());
        }
    }

    private static void say(Player p, String text, NamedTextColor color) {
        p.sendMessage(Component.text(text, color));
    }
}
