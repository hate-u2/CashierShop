package dev.hateu2.cashiershop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Chest;
import org.bukkit.block.TileState;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class ShopListener implements Listener {
    private final JavaPlugin plugin;
    private final ShopStore store;
    private final Stores stores;
    private final NamespacedKey placerKey;

    Features features;

    ShopListener(JavaPlugin plugin, ShopStore store, Stores stores) {
        this.stores = stores;
        this.plugin = plugin;
        this.store = store;
        this.placerKey = new NamespacedKey(plugin, "placed_by");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSign(SignChangeEvent e) {
        boolean wantsShop = e.lines().stream().anyMatch(line ->
                PlainTextComponentSerializer.plainText().serialize(line).trim().equalsIgnoreCase("[shop]"));
        if (!wantsShop || store.bySign(e.getBlock()) != null) return;

        // Wall sign: the block it hangs on. Standing sign: the block under it.
        Block sign = e.getBlock();
        Block chest = sign.getBlockData() instanceof WallSign wall
                ? sign.getRelative(wall.getFacing().getOppositeFace())
                : sign.getRelative(BlockFace.DOWN);
        Player player = e.getPlayer();
        if (chest.getType() != Material.CHEST && chest.getType() != Material.TRAPPED_CHEST) {
            player.sendMessage(Component.text("Put the [shop] sign on a chest.", NamedTextColor.RED));
            return;
        }
        if (store.byChest(chest) != null) {
            player.sendMessage(Component.text("That chest already is a shop.", NamedTextColor.RED));
            return;
        }
        if (!player.isOp() && !placedBy(chest, player.getUniqueId())) {
            player.sendMessage(Component.text("You can only make a shop on a chest you placed. "
                    + "Break it and place it again.", NamedTextColor.RED));
            return;
        }
        store.add(new Shop(sign, chest, player.getUniqueId(), player.getName()));
        e.line(0, Component.text("[Shop]", NamedTextColor.DARK_GREEN));
        e.line(1, Component.text(player.getName()));
        e.line(2, Component.text("Right-click"));
        e.line(3, Component.empty());
        // Wax it on the next tick (after the text is applied) so it cannot be edited.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (sign.getState() instanceof Sign state) {
                state.setWaxed(true);
                state.update();
            }
        });
        player.sendMessage(Component.text("Shop created. Right-click the sign to set it up.", NamedTextColor.GREEN));
    }

    @EventHandler
    public void onClickSign(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Player player = e.getPlayer();
        Block block = e.getClickedBlock();
        Shop shop = store.bySign(block);
        if (shop != null) {
            e.setCancelled(true);
            if (e.getHand() != EquipmentSlot.HAND) return;
            if (shop.owner.equals(player.getUniqueId())) {
                player.openInventory(new SetupGui(shop, stores).getInventory());
            } else if (shop.buying && shop.ready()) {
                features.sell(player, shop);
            } else if (shop.ready()) {
                player.sendMessage(shop.item.effectiveName()
                        .append(Component.text(" x" + shop.amount + " costs x" + shop.payAmount + " "))
                        .append(shop.payment.effectiveName()));
            } else {
                player.sendMessage(Component.text("This shop is not set up yet."));
            }
            return;
        }
        Shop chestShop = store.byChest(block);
        if (chestShop != null && !mayManage(player, chestShop)) {
            e.setCancelled(true);
            player.sendMessage(Component.text("That is " + chestShop.ownerName + "'s shop chest.", NamedTextColor.RED));
        }
    }

    @EventHandler
    public void onGuiClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof SetupGui gui)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player player) || e.getClickedInventory() == null) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) {
            if (e.isShiftClick()) {
                if (e.getCurrentItem() != null && !e.getCurrentItem().isEmpty()) gui.pick(e.getCurrentItem());
            } else if (e.getClick() != ClickType.DOUBLE_CLICK) {
                // Plain pickup is fine. Double-click would also pull items out of the menu.
                e.setCancelled(false);
            }
            return;
        }
        if (!gui.click(player, e.getRawSlot(), e.getCursor(), e.isShiftClick() ? 16 : 1)) return;
        if (store.bySign(gui.shop.sign) == gui.shop) {
            store.refreshStock();
            store.save();
            player.sendMessage(Component.text("Shop saved. It is now on the website.", NamedTextColor.GREEN));
        }
        // Closing inside a click event is unsafe, so do it next tick.
        Bukkit.getScheduler().runTask(plugin, () -> player.closeInventory());
    }

    @EventHandler
    public void onGuiDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof SetupGui) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Shop shop = store.bySign(e.getBlock());
        if (shop == null) shop = store.byChest(e.getBlock());
        if (shop == null) return;
        if (!mayManage(e.getPlayer(), shop)) {
            e.setCancelled(true);
            return;
        }
        // Breaking the other half of a double chest leaves the shop in place.
        if (e.getBlock().equals(shop.sign) || e.getBlock().equals(shop.chest)) {
            store.remove(shop);
            e.getPlayer().sendMessage(Component.text("Shop removed."));
        }
    }

    /** Stops others from extending a shop chest into a double chest they can open. */
    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Block placed = e.getBlockPlaced();
        if (placed.getType() != Material.CHEST && placed.getType() != Material.TRAPPED_CHEST) return;
        if (placed.getState(false) instanceof TileState state) {
            state.getPersistentDataContainer().set(placerKey, PersistentDataType.STRING,
                    e.getPlayer().getUniqueId().toString());
        }
        for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
            Block next = placed.getRelative(face);
            Shop shop = next.getType() == placed.getType() ? store.byChest(next) : null;
            if (shop != null && !mayManage(e.getPlayer(), shop)) e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHopper(InventoryMoveItemEvent e) {
        if (e.getSource().getLocation() != null
                && store.byChest(e.getSource().getLocation().getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (isShopBlock(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isShopBlock);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::isShopBlock);
    }

    /** True when every half of this (double) chest was placed by the player. */
    private boolean placedBy(Block chest, UUID player) {
        if (!(chest.getState(false) instanceof Chest state)) return false;
        List<Block> halves = new ArrayList<>(List.of(chest));
        if (state.getInventory() instanceof DoubleChestInventory dc) {
            halves.add(dc.getLeftSide().getLocation().getBlock());
            halves.add(dc.getRightSide().getLocation().getBlock());
        }
        return halves.stream().allMatch(b -> b.getState(false) instanceof TileState half && player.toString().equals(
                half.getPersistentDataContainer().get(placerKey, PersistentDataType.STRING)));
    }

    private boolean isShopBlock(Block block) {
        return store.bySign(block) != null || store.byChest(block) != null;
    }

    private static boolean mayManage(Player player, Shop shop) {
        return player.isOp() || shop.owner.equals(player.getUniqueId());
    }
}
