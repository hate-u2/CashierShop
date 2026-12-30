package dev.hateu2.cashiershop;

import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

public final class Shop {
    String id = UUID.randomUUID().toString();
    final Block sign;
    final Block chest;
    final UUID owner;
    final String ownerName;
    ItemStack item;      // full stack, so custom items keep their data
    ItemStack payment;
    int amount = 1;
    int payAmount = 1;
    UUID cashier;
    String store = "";   // id of the store page this shop belongs to        // current cashier entity, or null
    int stock;           // last count seen while the chunk was loaded

    Shop(Block sign, Block chest, UUID owner, String ownerName) {
        this.sign = sign;
        this.chest = chest;
        this.owner = owner;
        this.ownerName = ownerName;
    }

    boolean ready() {
        return item != null && payment != null
                && !Tag.SHULKER_BOXES.isTagged(item.getType())
                && !Tag.SHULKER_BOXES.isTagged(payment.getType());
    }

    /** Changes whenever the item, payment or either amount changes. */
    String offer() {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(item.serializeAsBytes());
            sha.update(payment.serializeAsBytes());
            sha.update((amount + ":" + payAmount).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(sha.digest(), 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
