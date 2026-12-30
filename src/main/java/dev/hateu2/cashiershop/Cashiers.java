package dev.hateu2.cashiershop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** The villager next to a shop. /cashier while looking at your shop sign or chest. */
final class Cashiers implements Listener, CommandExecutor {
    Features features;
    private final ShopStore store;
    private final Pickup pickup;
    private final NamespacedKey key;

    Cashiers(JavaPlugin plugin, ShopStore store, Pickup pickup) {
        this.pickup = pickup;
        this.store = store;
        this.key = new NamespacedKey(plugin, "cashier");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        Block target = player.getTargetBlockExact(5);
        Shop shop = target == null ? null : store.bySign(target);
        if (shop == null && target != null) shop = store.byChest(target);
        if (shop == null || !shop.owner.equals(player.getUniqueId())) {
            player.sendMessage(Component.text("Look at your shop sign or chest, then type /cashier.", NamedTextColor.RED));
            return true;
        }
        if (player.getLocation().distanceSquared(shop.chest.getLocation()) > 64) {
            player.sendMessage(Component.text("Stand closer to the shop.", NamedTextColor.RED));
            return true;
        }
        Entity old = shop.cashier == null ? null : Bukkit.getEntity(shop.cashier);
        if (old != null) old.remove(); // an unloaded old one is removed when its chunk loads

        Shop owned = shop;
        Villager villager = player.getWorld().spawn(player.getLocation(), Villager.class, v -> {
            v.setAI(false);
            v.setInvulnerable(true);
            v.setSilent(true);
            v.setCollidable(false);
            v.setPersistent(true);
            v.setRemoveWhenFarAway(false);
            v.customName(Component.text(owned.ownerName + "'s cashier"));
            v.setCustomNameVisible(true);
            v.getPersistentDataContainer().set(key, PersistentDataType.BOOLEAN, true);
        });
        shop.cashier = villager.getUniqueId();
        store.save();
        player.sendMessage(Component.text("Cashier placed where you are standing.", NamedTextColor.GREEN));
        return true;
    }

    private boolean isCashier(Entity entity) {
        return entity.getPersistentDataContainer().has(key, PersistentDataType.BOOLEAN);
    }

    private Shop shopOf(Entity entity) {
        return store.all().stream().filter(s -> entity.getUniqueId().equals(s.cashier)).findFirst().orElse(null);
    }

    @EventHandler
    public void onClick(PlayerInteractEntityEvent e) {
        if (!isCashier(e.getRightClicked())) return;
        e.setCancelled(true); // no villager trading
        if (e.getHand() != EquipmentSlot.HAND) return;
        Shop shop = shopOf(e.getRightClicked());
        if (shop == null) {
            e.getRightClicked().remove();
        } else if (shop.buying && shop.ready()) {
            features.sell(e.getPlayer(), shop);
        } else if (pickup.click(e.getPlayer(), shop)) {
            return;
        } else if (shop.ready()) {
            e.getPlayer().sendMessage(shop.item.effectiveName()
                    .append(Component.text(" x" + shop.amount + " costs x" + shop.payAmount + " "))
                    .append(shop.payment.effectiveName()));
        } else {
            e.getPlayer().sendMessage(Component.text("This shop is not set up yet."));
        }
    }

    /** Removes cashiers whose shop is gone or who were replaced. */
    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity entity : e.getEntities()) {
            if (isCashier(entity) && shopOf(entity) == null) entity.remove();
        }
    }

    /** Called every couple of seconds for cashiers in loaded chunks. */
    void sweep() {
        for (var world : Bukkit.getWorlds()) {
            for (Villager v : world.getEntitiesByClass(Villager.class)) {
                if (isCashier(v) && shopOf(v) == null) v.remove();
            }
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (isCashier(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onTransform(EntityTransformEvent e) {
        if (isCashier(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onVehicle(VehicleEnterEvent e) {
        if (isCashier(e.getEntered())) e.setCancelled(true);
    }
}
