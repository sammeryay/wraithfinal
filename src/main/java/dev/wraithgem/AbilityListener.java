package dev.wraithgem;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Everything the abilities need from the server's events: holding frozen players in place, counting Penance
 * hits, flights replacing the riptide damage, the Hearth's protections, and clean-up when somebody leaves.
 */
public final class AbilityListener implements Listener {

    private final WraithGemPlugin plugin;
    private final GemManager gem;
    private final GemAbilities abilities;
    private final CampfireManager campfire;

    public AbilityListener(WraithGemPlugin plugin, GemManager gem) {
        this.plugin = plugin;
        this.gem = gem;
        this.abilities = gem.abilities();
        this.campfire = abilities.campfire();
    }

    // ------------------------------------------------------------------
    // Penance: frozen players can't move, jump, or teleport away
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!abilities.isFrozen(e.getPlayer().getUniqueId())) {
            return;
        }
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null) {
            return;
        }
        if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) {
            // Stay where they are, but let them look around.
            Location stay = from.clone();
            stay.setYaw(to.getYaw());
            stay.setPitch(to.getPitch());
            e.setTo(stay);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (!abilities.isFrozen(e.getPlayer().getUniqueId())) {
            return;
        }
        PlayerTeleportEvent.TeleportCause cause = e.getCause();
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || cause == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------
    // Hits: count Penance hits, and stop the server's own riptide damage during a flight
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (gem.isDealing()) {
            return; // the gem's own damage is never counted as a normal hit
        }
        if (e.getDamager() instanceof Player flier && abilities.isFlying(flier.getUniqueId())) {
            // The flight deals its own damage (and respects trust and shields), so the vanilla riptide hit is dropped.
            e.setCancelled(true);
            return;
        }
        if (e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && e.getDamager() instanceof Player p && e.getEntity() instanceof LivingEntity victim) {
            abilities.onMeleeHit(p, victim);
        }
    }

    // ------------------------------------------------------------------
    // Hearth: magma and fire can't hurt the holder or the people they trust
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEnvironmentDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) {
            return;
        }
        EntityDamageEvent.DamageCause cause = e.getCause();
        if (cause != EntityDamageEvent.DamageCause.HOT_FLOOR
                && cause != EntityDamageEvent.DamageCause.FIRE
                && cause != EntityDamageEvent.DamageCause.FIRE_TICK) {
            return;
        }
        if (gem.isDealing()) {
            return; // that is the Hearth burning an enemy
        }
        if (campfire.inFriendlyZone(p)) {
            e.setCancelled(true);
            p.setFireTicks(0);
        }
    }

    // ------------------------------------------------------------------
    // Hearth campfire: tough to break, can't be cooked on, can't be blown up or pushed
    // ------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onBlockDamage(BlockDamageEvent e) {
        campfire.onDamage(e);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent e) {
        campfire.onBreak(e);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUseCampfire(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block clicked = e.getClickedBlock();
        if (clicked != null && campfire.isHearthCampfire(clicked)) {
            e.setCancelled(true); // no cooking on it, no putting it out with a shovel
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(campfire::isProtected);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(campfire::isProtected);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (campfire.isProtected(b)) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (campfire.isProtected(b)) {
                e.setCancelled(true);
                return;
            }
        }
    }

    // ------------------------------------------------------------------
    // Clean-up
    // ------------------------------------------------------------------

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        abilities.onQuit(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        abilities.onDeath(e.getPlayer());
    }
}
