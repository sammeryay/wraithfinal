package dev.wraithgem;

import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Wraith Gem input (clicks), the double crit and fall immunity passives, and soulbinding. */
public final class GemListener implements Listener {

    private static final String P = "wraith-gem.";
    private static final int LEFT = 0;
    private static final int MIDDLE = 1;

    private final WraithGemPlugin plugin;
    private final GemManager gem;
    private final Map<UUID, long[]> lastClick = new HashMap<>();

    // Gems taken off a dying player, handed back when they respawn.
    private final File pendingFile;
    private final YamlConfiguration pending;

    public GemListener(WraithGemPlugin plugin, GemManager gem) {
        this.plugin = plugin;
        this.gem = gem;
        plugin.getDataFolder().mkdirs();
        this.pendingFile = new File(plugin.getDataFolder(), "soulbound-pending.yml");
        this.pending = YamlConfiguration.loadConfiguration(pendingFile);
    }

    private boolean soulbound() {
        return plugin.getConfig().getBoolean(P + "soulbound", true);
    }

    // ------------------------------------------------------------------
    // Using the gem
    //   Penance (left):            hit a player with the gem in your main hand (see AbilityListener)
    //   Halo Rush (left):          gem in main hand, double left click in the air
    //   Reckoning (middle):        gem in offhand, double right click
    //   Heaven's Dive (right):     gem in main hand, right click in the air
    //   Sanctified Hearth (right): gem in main hand, right click the top of a block
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        Action action = e.getAction();
        EquipmentSlot hand = e.getHand();
        if (hand == null || !gem.isGem(e.getItem())) {
            return;
        }
        Player p = e.getPlayer();

        if (action == Action.LEFT_CLICK_AIR) {
            if (hand == EquipmentSlot.HAND && doubleClick(p, LEFT)) {
                gem.activate(p, GemText.Ability.HALO_RUSH, null);
            }
            return;
        }

        if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
            e.setCancelled(true);
            if (hand == EquipmentSlot.HAND) {
                if (action == Action.RIGHT_CLICK_AIR) {
                    gem.activate(p, GemText.Ability.HEAVENS_DIVE, null);
                } else if (e.getBlockFace() == BlockFace.UP) {
                    // Aiming down at the ground also counts as the next dive while a Heaven's Dive is waiting.
                    if (!gem.abilities().continueDive(p)) {
                        gem.activate(p, GemText.Ability.HEARTH, e.getClickedBlock());
                    }
                }
            } else if (doubleClick(p, MIDDLE)) {
                gem.activate(p, GemText.Ability.RECKONING, null);
            }
        }
    }

    private boolean doubleClick(Player p, int kind) {
        long window = plugin.getConfig().getLong(P + "double-click-ms", 400);
        long now = System.currentTimeMillis();
        long[] times = lastClick.computeIfAbsent(p.getUniqueId(), k -> new long[2]);
        if (times[kind] != 0 && now - times[kind] <= window) {
            times[kind] = 0;
            return true;
        }
        times[kind] = now;
        return false;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastClick.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------
    // Passive: random double crit
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (gem.isDealing() || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || !(e.getDamager() instanceof Player p)) {
            return;
        }
        FileConfiguration c = plugin.getConfig();
        String b = P + "passives.double-crit.";
        if (!c.getBoolean(b + "enabled", true) || !gem.carriesGem(p)) {
            return;
        }
        if (c.getBoolean(b + "require-full-charge", true) && p.getAttackCooldown() < 0.9f) {
            return;
        }
        // Trusted players are safe from the gem, that includes its bonus damage.
        if (e.getEntity() instanceof Player victim && gem.trust().isTrusted(p.getUniqueId(), victim.getUniqueId())) {
            return;
        }
        double chance = c.getDouble(b + "chance-percent", 25.0) / 100.0;
        if (ThreadLocalRandom.current().nextDouble() >= chance) {
            return;
        }
        e.setDamage(e.getDamage() * Math.max(1.0, c.getDouble(b + "multiplier", 2.0)));
        Entity target = e.getEntity();
        target.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, target.getHeight() / 2, 0),
                18, 0.3, 0.4, 0.3, 0.25);
        target.getWorld().spawnParticle(Particle.END_ROD, target.getLocation().add(0, target.getHeight() / 2, 0),
                6, 0.3, 0.4, 0.3, 0.05);
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.8f);
    }

    // ------------------------------------------------------------------
    // Passive: fall damage immunity
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL || !(e.getEntity() instanceof Player p)) {
            return;
        }
        if (plugin.getConfig().getBoolean(P + "passives.fall-immunity.enabled", true) && gem.carriesGem(p)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------
    // Soulbound: can't be dropped, stored, or lost on death
    // ------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (soulbound() && gem.isGem(e.getItemDrop().getItemStack())) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(plugin.msg("gem-soulbound"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (!soulbound() || !(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        var top = e.getView().getTopInventory();
        int topSize = top.getSize();
        boolean clickedTop = e.getRawSlot() >= 0 && e.getRawSlot() < topSize;
        boolean block = false;

        // Putting it down in a chest, hopper, crafting grid, anvil...
        if (clickedTop && gem.isGem(e.getCursor())) {
            block = true;
        }
        // Shift-clicking it into another inventory.
        if (e.isShiftClick() && !clickedTop && gem.isGem(e.getCurrentItem()) && top.getType() != InventoryType.CRAFTING) {
            block = true;
        }
        // Swapping it into another inventory with a number key or the offhand key.
        if (e.getAction() == InventoryAction.HOTBAR_SWAP && clickedTop) {
            ItemStack swap = e.getClick() == ClickType.SWAP_OFFHAND
                    ? p.getInventory().getItemInOffHand()
                    : p.getInventory().getItem(e.getHotbarButton());
            if (gem.isGem(swap)) {
                block = true;
            }
        }
        if (block) {
            e.setCancelled(true);
            p.sendMessage(plugin.msg("gem-soulbound"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!soulbound() || !gem.isGem(e.getOldCursor())) {
            return;
        }
        int topSize = e.getView().getTopInventory().getSize();
        for (int slot : e.getRawSlots()) {
            if (slot < topSize) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onItemFrame(PlayerInteractEntityEvent e) {
        if (!soulbound() || !(e.getRightClicked() instanceof ItemFrame)) {
            return;
        }
        if (gem.isGem(e.getPlayer().getInventory().getItem(e.getHand()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (soulbound() && gem.isGem(e.getPlayerItem())) {
            e.setCancelled(true);
        }
    }

    /** The gem never drops on death; it is kept and handed back on respawn. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        if (!soulbound()) {
            return;
        }
        List<ItemStack> kept = new ArrayList<>();
        Iterator<ItemStack> it = e.getDrops().iterator();
        while (it.hasNext()) {
            ItemStack drop = it.next();
            if (gem.isGem(drop)) {
                kept.add(drop);
                it.remove();
            }
        }
        if (!kept.isEmpty()) {
            pending.set("pending." + e.getPlayer().getUniqueId(), kept);
            savePending();
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> returnGems(p));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && !p.isDead()) {
                returnGems(p);
            }
        });
    }

    private void returnGems(Player p) {
        String path = "pending." + p.getUniqueId();
        if (!pending.contains(path)) {
            return;
        }
        List<?> raw = pending.getList(path);
        pending.set(path, null);
        savePending();
        if (raw == null) {
            return;
        }
        for (Object o : raw) {
            if (o instanceof ItemStack item) {
                for (ItemStack leftover : p.getInventory().addItem(item).values()) {
                    p.getWorld().dropItemNaturally(p.getLocation(), leftover);
                }
            }
        }
    }

    private void savePending() {
        try {
            pending.save(pendingFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not save soulbound-pending.yml: " + ex.getMessage());
        }
    }
}
