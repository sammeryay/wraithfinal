package dev.wraithgem;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Core of the Wraith Gem: cooldowns, the action bar, the always-on passives (permanent hearts, Hero of the
 * Village and Infinite Weaving) and the helpers (targeting, damage, healing, particles) the abilities share.
 */
public final class GemManager {

    private static final String P = "wraith-gem.";

    private static final TextColor READY_COLOR = TextColor.color(0xFFFFFF);
    private static final TextColor ACTIVE_COLOR = TextColor.color(0xB8B8B8);
    private static final TextColor COOLDOWN_COLOR = TextColor.color(0x7C7C7C);

    private final WraithGemPlugin plugin;
    private final TrustManager trust;
    private final GemState state = new GemState();
    private final GemAbilities abilities;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final NamespacedKey heartsKey;

    private BukkitTask hudTask;
    private BukkitTask passiveTask;

    /** True while the gem itself is dealing damage, so its own damage isn't counted as a normal hit. */
    private boolean dealing;

    // Cached particle settings (refreshed on start/reload).
    private Color primary = Color.fromRGB(0xFFFFFF);
    private Color secondary = Color.fromRGB(0x9A9A9A);
    private double density = 1.0;
    private double sizeMul = 1.0;

    public GemManager(WraithGemPlugin plugin, TrustManager trust) {
        this.plugin = plugin;
        this.trust = trust;
        this.heartsKey = new NamespacedKey(plugin, "granted_hearts");
        this.abilities = new GemAbilities(plugin, this);
    }

    public GemState state() {
        return state;
    }

    public TrustManager trust() {
        return trust;
    }

    public GemAbilities abilities() {
        return abilities;
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    /** (Re)starts the action bar and passive timers. Abilities that are running are left alone. */
    public void start() {
        stopTasks();
        refreshParticleSettings();
        int hudTicks = Math.max(1, plugin.getConfig().getInt(P + "hud.update-ticks", 4));
        hudTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickHud, 20L, hudTicks);
        passiveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickPassives, 20L, 10L);
    }

    private void stopTasks() {
        if (hudTask != null) {
            hudTask.cancel();
            hudTask = null;
        }
        if (passiveTask != null) {
            passiveTask.cancel();
            passiveTask = null;
        }
    }

    /** Plugin is shutting down: stop everything, including running abilities. */
    public void shutdown() {
        stopTasks();
        abilities.shutdown();
    }

    private void refreshParticleSettings() {
        FileConfiguration c = plugin.getConfig();
        density = Math.max(0.1, c.getDouble(P + "particles.density", 1.0));
        sizeMul = Math.max(0.1, c.getDouble(P + "particles.size", 1.0));
        primary = parseColor(c.getString(P + "particles.primary-color", "#FFFFFF"), 0xFFFFFF);
        secondary = parseColor(c.getString(P + "particles.secondary-color", "#9A9A9A"), 0x9A9A9A);
    }

    static Color parseColor(String hex, int fallback) {
        try {
            String h = hex.startsWith("#") ? hex.substring(1) : hex;
            return Color.fromRGB(Integer.parseInt(h, 16) & 0xFFFFFF);
        } catch (RuntimeException e) {
            return Color.fromRGB(fallback);
        }
    }

    // ------------------------------------------------------------------
    // Item helpers
    // ------------------------------------------------------------------

    public boolean isGem(ItemStack item) {
        return plugin.items().isGem(item);
    }

    /** Gem in the hotbar or offhand (abilities and the combat passives need this). */
    public boolean carriesGem(Player p) {
        PlayerInventory inv = p.getInventory();
        if (isGem(inv.getItemInOffHand())) {
            return true;
        }
        for (int i = 0; i < 9; i++) {
            if (isGem(inv.getItem(i))) {
                return true;
            }
        }
        return false;
    }

    /** Gem anywhere in the inventory. */
    public boolean hasGem(Player p) {
        for (ItemStack item : p.getInventory().getContents()) {
            if (isGem(item)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Cooldowns and activating abilities
    // ------------------------------------------------------------------

    public long cooldownMs(GemState.Slot slot) {
        double def = switch (slot) {
            case LEFT -> 45;
            case MIDDLE -> 90;
            case RIGHT -> 80;
        };
        double secs = plugin.getConfig().getDouble(P + "cooldowns." + slot.name().toLowerCase(), def);
        return (long) (Math.max(0, secs) * 1000);
    }

    /**
     * Activates a power that does not start from hitting a player.
     * {@code clicked} is the block that was right clicked (only used by the Hearth).
     */
    public void activate(Player p, GemText.Ability ab, Block clicked) {
        if (p.isDead()) {
            return;
        }
        UUID id = p.getUniqueId();
        GemState.Slot slot = ab.slot();
        FileConfiguration c = plugin.getConfig();

        // A Heaven's Dive that is waiting for its next dive takes the click before the cooldown check.
        if (ab == GemText.Ability.HEAVENS_DIVE && abilities.continueDive(p)) {
            return;
        }
        if (state.status(id, slot).phase() != GemState.Phase.READY) {
            return;
        }

        switch (ab) {
            case HALO_RUSH -> {
                state.begin(id, slot);
                abilities.haloRush(p);
            }
            case HEAVENS_DIVE -> {
                state.begin(id, slot);
                abilities.heavensDive(p);
            }
            case RECKONING -> {
                long active = (long) (c.getDouble(ab.base() + "duration-seconds", 5) * 1000);
                state.start(id, slot, cooldownMs(slot), active);
                abilities.reckoning(p);
            }
            case HEARTH -> {
                if (clicked == null || !abilities.hearth(p, clicked)) {
                    return;
                }
                long active = (long) (c.getDouble(ab.base() + "duration-seconds", 20) * 1000);
                state.start(id, slot, cooldownMs(slot), active);
            }
            case PENANCE -> {
                return; // Penance starts from hitting a player, see GemAbilities#onMeleeHit
            }
        }
        announce(p, ab);
    }

    /** Only the holder sees this:  <middle icon> You have activated <icon> <ability name> */
    public void announce(Player p, GemText.Ability ab) {
        FileConfiguration c = plugin.getConfig();
        Component msg = Component.empty();
        Component prefix = icon(c.getString(P + "icons.chat-prefix", c.getString(P + "icons.hud-middle", "")));
        if (prefix != null) {
            msg = msg.append(prefix).append(Component.text(" "));
        }
        msg = msg.append(Component.text("You have activated ", NamedTextColor.WHITE));
        Component abilityIcon = icon(c.getString(P + "icons.hud-" + ab.slot().name().toLowerCase(), ""));
        if (abilityIcon != null) {
            msg = msg.append(abilityIcon).append(Component.text(" "));
        }
        msg = msg.append(Component.text(GemText.name(c, ab), GemText.color(c, ab)));
        p.sendMessage(msg);
    }

    /** An icon from config.yml (MiniMessage), or null if none is set. */
    private Component icon(String raw) {
        return (raw == null || raw.isEmpty()) ? null : mm.deserialize(raw);
    }

    // ------------------------------------------------------------------
    // Action bar: Ready! / Active / time left
    // ------------------------------------------------------------------

    private void tickHud() {
        if (!plugin.getConfig().getBoolean(P + "hud.enabled", true)) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || !carriesGem(p)) {
                continue;
            }
            p.sendActionBar(hudLine(p));
        }
    }

    private Component hudLine(Player p) {
        FileConfiguration c = plugin.getConfig();
        TextComponent.Builder b = Component.text();
        GemState.Slot[] order = {GemState.Slot.LEFT, GemState.Slot.MIDDLE, GemState.Slot.RIGHT};

        for (int i = 0; i < order.length; i++) {
            if (i > 0) {
                b.append(Component.text("   "));
            }
            String icon = c.getString(P + "icons.hud-" + order[i].name().toLowerCase(), "");
            if (icon != null && !icon.isEmpty()) {
                b.append(mm.deserialize(icon));
                b.append(Component.text(" "));
            }
            GemState.Status st = state.status(p.getUniqueId(), order[i]);
            switch (st.phase()) {
                case READY -> b.append(Component.text("Ready!", READY_COLOR));
                case ACTIVE -> b.append(Component.text("Active", ACTIVE_COLOR));
                case COOLDOWN -> b.append(Component.text(GemState.formatTime(st.remainingMs()), COOLDOWN_COLOR));
            }
        }
        return b.build();
    }

    // ------------------------------------------------------------------
    // Always-on passives: permanent hearts, Hero of the Village and Infinite Weaving
    // (double crit and fall immunity are in GemListener)
    // ------------------------------------------------------------------

    private void tickPassives() {
        FileConfiguration c = plugin.getConfig();
        boolean needHotbar = c.getBoolean(P + "passives.permanent-needs-hotbar", false);
        boolean heartsOn = c.getBoolean(P + "passives.hearts.enabled", true);
        boolean heroOn = c.getBoolean(P + "passives.hero-of-the-village.enabled", true);
        boolean weavingOn = c.getBoolean(P + "passives.weaving.enabled", true);

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead()) {
                continue;
            }
            boolean has = needHotbar ? carriesGem(p) : hasGem(p);
            syncHearts(p, has && heartsOn);
            syncHero(p, has && heroOn);
            syncWeaving(p, has && weavingOn);
        }
    }

    /** Sets max health to the gem's hearts while the player has it, and back to normal when they don't. */
    private void syncHearts(Player p, boolean on) {
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        if (max == null) {
            return;
        }
        FileConfiguration c = plugin.getConfig();
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        boolean granted = pdc.has(heartsKey, PersistentDataType.BYTE);

        if (on) {
            double target = Math.max(1.0, c.getDouble(P + "passives.hearts.hearts", 15)) * 2.0;
            double before = max.getBaseValue();
            if (Math.abs(before - target) > 0.01) {
                max.setBaseValue(target);
                double cap = max.getValue();
                if (!granted) {
                    p.setHealth(cap); // first time: the new hearts start full
                } else if (target > before) {
                    p.setHealth(Math.min(cap, p.getHealth() + (target - before)));
                } else if (p.getHealth() > cap) {
                    p.setHealth(cap);
                }
            }
            if (!granted) {
                pdc.set(heartsKey, PersistentDataType.BYTE, (byte) 1);
            }
        } else if (granted) {
            max.setBaseValue(Math.max(1.0, c.getDouble("default-hearts", 10)) * 2.0);
            double cap = max.getValue();
            if (p.getHealth() > cap) {
                p.setHealth(cap);
            }
            pdc.remove(heartsKey);
        }
    }

    /** Keeps an endless Hero of the Village effect on while the player has the gem. */
    private void syncHero(Player p, boolean on) {
        PotionEffect current = p.getPotionEffect(PotionEffectType.HERO_OF_THE_VILLAGE);
        if (on) {
            int amplifier = Math.max(0, plugin.getConfig().getInt(P + "passives.hero-of-the-village.level", 1) - 1);
            if (current == null || !current.isInfinite() || current.getAmplifier() != amplifier) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.HERO_OF_THE_VILLAGE,
                        PotionEffect.INFINITE_DURATION, amplifier, false, false, true));
            }
        } else if (current != null && current.isInfinite()) {
            // Only our endless one is removed, a real Hero of the Village (it has a timer) is left alone.
            p.removePotionEffect(PotionEffectType.HERO_OF_THE_VILLAGE);
        }
    }

    /**
     * Infinite Weaving: an endless Weaving effect while the player has the gem. Weaving makes cobwebs
     * spread around the place where the player dies. No particles, so it stays out of sight.
     */
    private void syncWeaving(Player p, boolean on) {
        PotionEffect current = p.getPotionEffect(PotionEffectType.WEAVING);
        if (on) {
            if (current == null || !current.isInfinite()) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.WEAVING,
                        PotionEffect.INFINITE_DURATION, 0, false, false, true));
            }
        } else if (current != null && current.isInfinite()) {
            // Only our endless one is removed, a real Weaving effect (it has a timer) is left alone.
            p.removePotionEffect(PotionEffectType.WEAVING);
        }
    }

    /** Takes the gem's hearts and effects away right now (used when an admin takes the gem). */
    public void clearPassives(Player p) {
        syncHearts(p, false);
        syncHero(p, false);
        syncWeaving(p, false);
    }

    // ------------------------------------------------------------------
    // Shared helpers for abilities
    // ------------------------------------------------------------------

    public boolean abilityParticles(GemText.Ability ab) {
        return plugin.getConfig().getBoolean(ab.base() + "particles", true);
    }

    public double density() {
        return density;
    }

    /** True while the gem is the one dealing damage (so listeners don't treat it as a normal hit). */
    public boolean isDealing() {
        return dealing;
    }

    /** One particle in the gem's main or second color. */
    public void dust(World w, double x, double y, double z, boolean usePrimary, double baseSize) {
        dustWith(w, x, y, z, usePrimary ? primary : secondary, baseSize);
    }

    /** One dust particle in any color. */
    public void dustWith(World w, double x, double y, double z, Color color, double baseSize) {
        float size = (float) Math.max(0.2, Math.min(4.0, baseSize * sizeMul));
        w.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, new Particle.DustOptions(color, size));
    }

    /** True if the holder's abilities may hit this entity: not the holder, not trusted, not a spectator. */
    public boolean isTarget(Player holder, LivingEntity le) {
        if (le.equals(holder) || le instanceof ArmorStand || le.isDead()) {
            return false;
        }
        if (le instanceof Player t) {
            return t.getGameMode() != GameMode.SPECTATOR
                    && !trust.isTrusted(holder.getUniqueId(), t.getUniqueId());
        }
        return plugin.getConfig().getBoolean(P + "affect-mobs", false);
    }

    /** The owner, or somebody the owner trusts. */
    public boolean isFriend(UUID owner, Player other) {
        return other.getUniqueId().equals(owner) || trust.isTrusted(owner, other.getUniqueId());
    }

    /** Everything the gem's abilities can hit near {@code center}. */
    public List<LivingEntity> targets(Player holder, Location center, double radius) {
        List<LivingEntity> out = new ArrayList<>();
        World w = center.getWorld();
        if (w == null) {
            return out;
        }
        double rSq = radius * radius;
        for (Entity e : w.getNearbyEntities(center, radius, radius, radius)) {
            if (!(e instanceof LivingEntity le) || !isTarget(holder, le)) {
                continue;
            }
            if (distanceSq(center, le.getBoundingBox()) > rSq) {
                continue;
            }
            out.add(le);
        }
        return out;
    }

    /** Squared distance from a point to the nearest point of a bounding box ("touching"). */
    static double distanceSq(Location p, BoundingBox bb) {
        double dx = Math.max(Math.max(bb.getMinX() - p.getX(), 0), p.getX() - bb.getMaxX());
        double dy = Math.max(Math.max(bb.getMinY() - p.getY(), 0), p.getY() - bb.getMaxY());
        double dz = Math.max(Math.max(bb.getMinZ() - p.getZ(), 0), p.getZ() - bb.getMaxZ());
        return dx * dx + dy * dy + dz * dz;
    }

    /** Deals {@code hearts} hearts of damage credited to the holder. */
    public void hurt(Player holder, LivingEntity target, double hearts) {
        double damage = hearts * 2.0;
        if (damage <= 0) {
            return;
        }
        dealing = true;
        try {
            target.setNoDamageTicks(0);
            if (plugin.getConfig().getBoolean(P + "ignore-armor", true)) {
                DamageSource source = DamageSource.builder(DamageType.MAGIC)
                        .withCausingEntity(holder)
                        .withDirectEntity(holder)
                        .build();
                target.damage(damage, source);
            } else {
                target.damage(damage, holder);
            }
        } finally {
            dealing = false;
        }
    }

    /** Fire damage for the Hearth. {@code owner} may be null if they are offline. */
    public void fireHurt(Player owner, LivingEntity target, double hearts) {
        double damage = hearts * 2.0;
        if (damage <= 0) {
            return;
        }
        var builder = DamageSource.builder(DamageType.IN_FIRE);
        if (owner != null) {
            builder = builder.withCausingEntity(owner).withDirectEntity(owner);
        }
        dealing = true;
        try {
            target.setNoDamageTicks(0);
            target.damage(damage, builder.build());
        } finally {
            dealing = false;
        }
    }

    /** Heals {@code hearts} and mends {@code mend} durability on every armor piece. */
    public void heal(Player p, double hearts, int mend) {
        double healHp = hearts * 2.0;
        if (healHp > 0) {
            AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
            double cap = max == null ? 20.0 : max.getValue();
            if (p.getHealth() < cap) {
                p.setHealth(Math.min(cap, p.getHealth() + healHp));
                p.getWorld().spawnParticle(Particle.HEART, p.getLocation().add(0, 2.1, 0), 1, 0.3, 0.1, 0.3, 0);
            }
        }
        if (mend > 0) {
            ItemStack[] armor = p.getInventory().getArmorContents();
            boolean changed = false;
            for (ItemStack piece : armor) {
                if (piece == null || piece.getType().isAir()) {
                    continue;
                }
                ItemMeta meta = piece.getItemMeta();
                if (meta instanceof Damageable d && d.getDamage() > 0) {
                    d.setDamage(Math.max(0, d.getDamage() - mend));
                    piece.setItemMeta(meta);
                    changed = true;
                }
            }
            if (changed) {
                p.getInventory().setArmorContents(armor);
            }
        }
    }
}
