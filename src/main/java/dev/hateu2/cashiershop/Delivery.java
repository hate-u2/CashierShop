package dev.hateu2.cashiershop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.CopperGolem;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Copper golem deliveries: walk out of the delivery section, step into a rift, wait out the distance,
 * step out next to the buyer. The golem has no AI and is moved by hand, so it costs no pathfinding,
 * and nothing exists in the world while it travels. Items only move when the buyer pays at the golem.
 */
final class Delivery implements Listener {
    private enum Phase { LEAVING, TRAVEL, ARRIVING, WAITING }

    private static final class Trip {
        String key;
        UUID buyer;
        List<Orders.Order> orders;
        Store store;
        Location from;
        Phase phase;
        CopperGolem golem;
        Location rift;
        int age; // ticks in this phase
        int travel;
        int waited; // ticks since the golem first arrived, kept across hops
    }

    private static final double SPEED = 0.18; // blocks per tick

    private final CashierShop plugin;
    private final Orders orders;
    private final ShopStore shops;
    private final Stores stores;
    private final Pickup pickup;
    Companies companies;
    private final NamespacedKey key;
    private final Map<String, Trip> trips = new HashMap<>();

    Delivery(CashierShop plugin, Orders orders, ShopStore shops, Stores stores, Pickup pickup) {
        this.plugin = plugin;
        this.orders = orders;
        this.shops = shops;
        this.stores = stores;
        this.pickup = pickup;
        this.key = new NamespacedKey(plugin, "courier");
    }

    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::dispatch, 40L, 40L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    void stop() {
        trips.values().forEach(this::removeGolem);
        trips.clear();
    }

    /** One golem per buyer and store, only for companies that switched golems on. */
    private void dispatch() {
        Map<String, List<Orders.Order>> groups = new LinkedHashMap<>();
        for (Orders.Order o : orders.deliveries()) {
            Shop shop = pickup.shop(o.shop);
            Store store = shop == null ? null : stores.get(shop.store);
            if (store == null || !o.fee.equals(store.feeKey(companies))) {
                fail(o, "The store changed its delivery terms.");
                continue;
            }
            groups.computeIfAbsent(o.buyer + " " + store.id, k -> new ArrayList<>()).add(o);
        }
        for (var group : groups.entrySet()) {
            List<Orders.Order> list = group.getValue();
            Store store = stores.get(pickup.shop(list.getFirst().shop).store);
            Companies.Company company = companies.get(store.courier);
            Player buyer = Bukkit.getPlayer(list.getFirst().buyer);
            Location from = company == null ? null : company.location();
            if (buyer == null || from == null || !company.auto || trips.containsKey(group.getKey())) continue;
            if (!pickup.depotCanPay(store, cost(from, buyer))) {
                if (company.warn()) companies.tell(company, "Your depot needs copper ingots to send golems.");
                continue; // stays open, so it can still be delivered by hand
            }
            Trip t = new Trip();
            t.key = group.getKey();
            t.buyer = buyer.getUniqueId();
            t.orders = list;
            t.store = store;
            t.from = from;
            t.travel = travelTicks(from, buyer.getLocation());
            trips.put(t.key, t);
            if (from.getWorld().isChunkLoaded(from.getBlockX() >> 4, from.getBlockZ() >> 4)) {
                t.phase = Phase.LEAVING;
                t.golem = spawn(from);
            } else {
                t.phase = Phase.TRAVEL; // nobody is there to watch
            }
            say(buyer, "Your delivery from " + company.name + " is on the way, about " + (t.travel / 20 + 1) + " seconds.", NamedTextColor.GOLD);
        }
    }

    private int travelTicks(Location from, Location to) {
        double distance = from.getWorld().equals(to.getWorld()) ? from.distance(to)
                : plugin.getConfig().getDouble("delivery.other-world-blocks", 2000);
        double seconds = plugin.getConfig().getDouble("delivery.base-seconds", 5)
                + distance / Math.max(1, plugin.getConfig().getDouble("delivery.blocks-per-second", 20));
        return (int) (Math.min(seconds, plugin.getConfig().getDouble("delivery.max-seconds", 600)) * 20);
    }

    /** Copper ingots the company pays per golem trip. */
    private int cost(Location from, Player buyer) {
        double distance = from.getWorld().equals(buyer.getWorld()) ? from.distance(buyer.getLocation())
                : plugin.getConfig().getDouble("delivery.other-world-blocks", 2000);
        int per = Math.max(1, plugin.getConfig().getInt("delivery.blocks-per-extra-copper", 250));
        return Math.min(64, Math.max(1, plugin.getConfig().getInt("delivery.owner-base-copper", 3)) + (int) (distance / per));
    }

    private void tick() {
        if (trips.isEmpty()) return;
        Set<Trip> done = new HashSet<>();
        for (Trip t : trips.values()) {
            t.age++;
            Player buyer = Bukkit.getPlayer(t.buyer);
            if (t.orders.stream().anyMatch(o -> o.state != Orders.State.OPEN || !o.delivery) || buyer == null) {
                done.add(t); // cancelled, collected at the cashier, or logged off (it restarts on join)
                continue;
            }
            switch (t.phase) {
                case LEAVING -> leave(t, buyer);
                case TRAVEL -> {
                    if (t.age >= t.travel) arrive(t, buyer);
                }
                case ARRIVING -> {
                    if (!alive(t)) next(t, Phase.WAITING);
                    else if (!t.golem.getWorld().equals(buyer.getWorld())
                            || walk(t.golem, buyer.getLocation()) <= 2.5 || t.age > 200) next(t, Phase.WAITING);
                }
                case WAITING -> {
                    if (++t.waited > 20 * plugin.getConfig().getInt("delivery.wait-seconds", 60)) {
                        t.orders.forEach(o -> fail(o, "You did not collect from the courier."));
                        done.add(t);
                    } else if (t.age % 100 == 1) {
                        if (!alive(t) || !t.golem.getWorld().equals(buyer.getWorld())
                                || t.golem.getLocation().distanceSquared(buyer.getLocation()) > 36) {
                            removeGolem(t);
                            arrive(t, buyer); // the buyer moved away: hop through a new rift
                        } else {
                            buyer.sendActionBar(Component.text("Right-click the copper golem to pay and collect", NamedTextColor.GOLD));
                        }
                    }
                }
            }
        }
        for (Trip t : done) {
            if (alive(t)) rift(t.golem.getLocation());
            removeGolem(t);
            trips.remove(t.key);
        }
    }

    private void leave(Trip t, Player buyer) {
        if (!alive(t)) {
            next(t, Phase.TRAVEL);
            return;
        }
        Location here = t.golem.getLocation();
        if (t.rift == null) {
            boolean sameWorld = here.getWorld().equals(buyer.getWorld());
            double gone = here.distance(t.from);
            if (sameWorld && here.distanceSquared(buyer.getLocation()) <= 6) {
                next(t, Phase.WAITING);
            } else if (gone >= plugin.getConfig().getInt("delivery.rift-after-blocks", 30) || t.age > 260) {
                Vector ahead = here.getDirection().setY(0).normalize().multiply(1.5);
                t.rift = here.clone().add(ahead);
            } else {
                walk(t.golem, sameWorld ? buyer.getLocation() : here.clone().add(here.getDirection().setY(0)));
            }
        } else {
            if (t.age % 4 == 0) rift(t.rift);
            if (walk(t.golem, t.rift) < 0.3) {
                removeGolem(t);
                next(t, Phase.TRAVEL);
            }
        }
    }

    private void arrive(Trip t, Player buyer) {
        Location at = buyer.getLocation();
        Vector side = at.getDirection().setY(0);
        if (side.lengthSquared() < 0.01) side = new Vector(1, 0, 0);
        side.normalize();
        Location spot = null;
        for (double distance = 6; distance >= 1 && spot == null; distance -= 1) {
            spot = ground(at.clone().add(side.clone().multiply(distance)));
        }
        if (spot == null) spot = at.clone();
        rift(spot);
        t.golem = spawn(spot);
        next(t, Phase.ARRIVING);
    }

    /** Moves one step towards the target and returns the horizontal distance left. */
    private double walk(CopperGolem golem, Location target) {
        Location here = golem.getLocation();
        Vector to = target.toVector().subtract(here.toVector()).setY(0);
        double left = to.length();
        if (left < 0.05) return 0;
        to.multiply(Math.min(SPEED, left) / left);
        Location next = here.clone().add(to);
        Location floor = ground(next);
        if (floor != null) next.setY(floor.getY()); // otherwise clip through, a magic courier is allowed to
        next.setDirection(to);
        golem.teleport(next);
        return left - to.length();
    }

    /** A standable spot within 2 blocks up or down, or null. Never loads chunks. */
    private static Location ground(Location at) {
        World world = at.getWorld();
        if (!world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) return null;
        for (int dy : new int[]{0, 1, -1, 2, -2}) {
            Block feet = world.getBlockAt(at.getBlockX(), (int) Math.floor(at.getY() + 0.01) + dy, at.getBlockZ());
            if (feet.isPassable() && !feet.isLiquid() && !feet.getRelative(0, -1, 0).isPassable()) {
                Location l = at.clone();
                l.setY(feet.getY());
                return l;
            }
        }
        return null;
    }

    private CopperGolem spawn(Location at) {
        return at.getWorld().spawn(at, CopperGolem.class, g -> {
            g.setAI(false);
            g.setInvulnerable(true);
            g.setCollidable(false);
            g.setPersistent(false); // never saved, so a restart leaves no stray golems
            g.customName(Component.text("Courier", NamedTextColor.GOLD));
            g.setCustomNameVisible(true);
            g.getPersistentDataContainer().set(key, PersistentDataType.BOOLEAN, true);
        });
    }

    private static void rift(Location at) {
        Location middle = at.clone().add(0, 0.8, 0);
        at.getWorld().spawnParticle(Particle.REVERSE_PORTAL, middle, 25, 0.25, 0.5, 0.25, 0.02);
        at.getWorld().spawnParticle(Particle.END_ROD, middle, 3, 0.2, 0.4, 0.2, 0.01);
        at.getWorld().playSound(middle, Sound.BLOCK_PORTAL_AMBIENT, 0.15f, 1.6f);
    }

    private static boolean alive(Trip t) { return t.golem != null && t.golem.isValid(); }

    private static void next(Trip t, Phase phase) {
        t.phase = phase;
        t.age = 0;
    }

    private void removeGolem(Trip t) {
        if (t.golem != null) t.golem.remove();
        t.golem = null;
    }

    private void fail(Orders.Order o, String why) {
        orders.toPickup(o);
        Player buyer = Bukkit.getPlayer(o.buyer);
        if (buyer != null) say(buyer, why + " Order #" + o.id + " is now waiting at the cashier.", NamedTextColor.RED);
    }

    private boolean isCourier(Entity e) {
        return e.getPersistentDataContainer().has(key, PersistentDataType.BOOLEAN);
    }

    @EventHandler
    public void onClick(PlayerInteractEntityEvent e) {
        if (!isCourier(e.getRightClicked())) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player player = e.getPlayer();
        Trip t = trips.values().stream().filter(x -> x.golem != null
                && x.golem.getUniqueId().equals(e.getRightClicked().getUniqueId())).findFirst().orElse(null);
        if (t == null || !t.buyer.equals(player.getUniqueId())) {
            say(player, "This delivery is for someone else.", NamedTextColor.RED);
            return;
        }
        pickup.collect(player, t.orders, t.store, cost(t.from, player), false);
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (isCourier(e.getEntity())) e.setCancelled(true);
    }

    private static void say(Player player, String text, NamedTextColor color) {
        player.sendMessage(Component.text(text, color));
    }
}
