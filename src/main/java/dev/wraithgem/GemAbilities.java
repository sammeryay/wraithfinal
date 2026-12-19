package dev.wraithgem;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Wraith Gem's powers.
 * <ul>
 *   <li>LEFT: Penance (hit a player) or Halo Rush (double hit the air), one shared cooldown</li>
 *   <li>MIDDLE: Reckoning (pull everyone in, then explode)</li>
 *   <li>RIGHT: Heaven's Dive (right click the air, you are thrown up and dive, up to 3 dives) or
 *       Sanctified Hearth (right click the ground)</li>
 * </ul>
 */
public final class GemAbilities {

    /** How a flight ended. */
    private enum Result { HIT, BLOCKED, MISS }

    private interface FlightEnd {
        void done(Result result);
    }

    /** A target held in place by Penance. */
    private static final class Frozen {
        final UUID holder;
        final UUID target;
        int hits;
        Vector dir = new Vector(0, 0, 1);
        BukkitTask task;

        Frozen(UUID holder, UUID target) {
            this.holder = holder;
            this.target = target;
        }
    }

    /** One Heaven's Dive sequence: up to N dives, each one started by being thrown up. */
    private static final class Chain {
        int hits;
        boolean flying;
        BukkitTask relaunch;   // the rise before a dive
    }

    private final WraithGemPlugin plugin;
    private final GemManager gem;
    private final CampfireManager campfire;

    private final Map<UUID, Frozen> frozenTargets = new HashMap<>();
    private final Map<UUID, Frozen> frozenByHolder = new HashMap<>();
    private final Set<UUID> flying = new HashSet<>();
    private final Map<UUID, Chain> chains = new HashMap<>();
    private final Set<BukkitTask> tasks = new HashSet<>();

    public GemAbilities(WraithGemPlugin plugin, GemManager gem) {
        this.plugin = plugin;
        this.gem = gem;
        this.campfire = new CampfireManager(plugin, gem);
    }

    public CampfireManager campfire() {
        return campfire;
    }

    public boolean isFrozen(UUID id) {
        return frozenTargets.containsKey(id);
    }

    public boolean isFlying(UUID id) {
        return flying.contains(id);
    }

    private BukkitTask run(BukkitRunnable r, long delay, long period) {
        BukkitTask t = r.runTaskTimer(plugin, delay, period);
        tasks.removeIf(BukkitTask::isCancelled);
        tasks.add(t);
        return t;
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    // ==================================================================
    // LEFT (hit a player): PENANCE
    // Freezes the target like shackles for a few seconds. Every hit while they are frozen counts.
    // At the end they take 1 heart per hit and are flung 3 blocks per hit in the direction you face.
    // ==================================================================

    /** Called for every melee hit a player lands (before the damage is applied). */
    public void onMeleeHit(Player holder, LivingEntity victim) {
        UUID hid = holder.getUniqueId();
        FileConfiguration c = plugin.getConfig();

        Frozen f = frozenByHolder.get(hid);
        if (f != null) {
            // A Penance is already running: count hits on the frozen target.
            if (f.target.equals(victim.getUniqueId())) {
                int max = Math.max(1, c.getInt(GemText.Ability.PENANCE.base() + "max-hits", 8));
                if (f.hits < max) {
                    f.hits++;
                    World w = victim.getWorld();
                    float pitch = (float) Math.min(2.0, 0.6 + 0.12 * f.hits);
                    w.playSound(victim.getLocation(), Sound.BLOCK_ANVIL_LAND, SoundCategory.PLAYERS, 0.6f, pitch);
                    w.spawnParticle(Particle.CRIT, victim.getLocation().add(0, victim.getHeight() / 2, 0),
                            8, 0.3, 0.4, 0.3, 0.1);
                }
            }
            return;
        }

        if (!gem.isGem(holder.getInventory().getItemInMainHand())) {
            return;
        }
        if (gem.state().status(hid, GemState.Slot.LEFT).phase() != GemState.Phase.READY) {
            return;
        }
        if (!gem.isTarget(holder, victim)) {
            return; // yourself, trusted players and spectators are never frozen
        }
        startPenance(holder, victim);
    }

    private void startPenance(Player holder, LivingEntity victim) {
        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.PENANCE.base();
        UUID hid = holder.getUniqueId();
        final int freezeTicks = (int) Math.max(10, c.getDouble(b + "freeze-seconds", 3.0) * 20);
        final boolean particles = gem.abilityParticles(GemText.Ability.PENANCE);

        gem.state().begin(hid, GemState.Slot.LEFT);
        gem.announce(holder, GemText.Ability.PENANCE);

        final Frozen f = new Frozen(hid, victim.getUniqueId());
        f.hits = c.getBoolean(b + "first-hit-counts", true) ? 1 : 0;
        Vector flat = holder.getLocation().getDirection();
        flat.setY(0);
        f.dir = flat;
        frozenTargets.put(f.target, f);
        frozenByHolder.put(hid, f);

        if (!(victim instanceof Player)) {
            // Players are held by the move listener, mobs get a hard slowness instead.
            victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, freezeTicks, 9, false, false, false));
        }

        World w = victim.getWorld();
        w.playSound(victim.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, 1.2f, 1.4f);
        w.playSound(victim.getLocation(), Sound.BLOCK_ANVIL_LAND, SoundCategory.PLAYERS, 0.8f, 1.5f);

        f.task = run(new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                Entity te = Bukkit.getEntity(f.target);
                if (!(te instanceof LivingEntity t) || t.isDead() || !t.isValid()) {
                    release(f, false);
                    return;
                }
                Player hp = Bukkit.getPlayer(hid);
                if (hp != null && hp.isOnline() && !hp.isDead()) {
                    Vector d = hp.getLocation().getDirection();
                    d.setY(0);
                    if (d.lengthSquared() > 1.0E-4) {
                        f.dir = d;
                    }
                }
                ticks += 2;
                if (particles) {
                    shackles(t, ticks);
                }
                if (ticks >= freezeTicks) {
                    release(f, true);
                }
            }
        }, 0L, 2L);
    }

    /** Rings around the frozen target's legs, body and head. */
    private void shackles(LivingEntity t, int ticks) {
        Location base = t.getLocation();
        World w = base.getWorld();
        if (w == null) {
            return;
        }
        double h = t.getHeight();
        int points = (int) Math.max(6, Math.round(12 * gem.density()));
        double[] heights = {0.15, h * 0.5, Math.max(0.3, h - 0.2)};
        for (int i = 0; i < points; i++) {
            double a = ticks * 0.15 + i * 2 * Math.PI / points;
            for (double y : heights) {
                gem.dust(w, base.getX() + Math.cos(a) * 0.55, base.getY() + y, base.getZ() + Math.sin(a) * 0.55,
                        i % 2 == 0, 1.1);
            }
        }
    }

    /** Ends a Penance. With {@code apply} the damage and the fling happen, otherwise the target is just released. */
    private void release(Frozen f, boolean apply) {
        if (f.task != null) {
            f.task.cancel();
        }
        frozenTargets.remove(f.target);
        frozenByHolder.remove(f.holder);
        gem.state().finish(f.holder, GemState.Slot.LEFT, gem.cooldownMs(GemState.Slot.LEFT));

        Entity te = Bukkit.getEntity(f.target);
        if (!(te instanceof LivingEntity target)) {
            return;
        }
        if (!(target instanceof Player)) {
            target.removePotionEffect(PotionEffectType.SLOWNESS);
        }
        Player holder = Bukkit.getPlayer(f.holder);
        if (!apply || target.isDead() || holder == null || !holder.isOnline() || holder.isDead()) {
            return;
        }

        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.PENANCE.base();
        int hits = f.hits;
        if (hits <= 0) {
            return;
        }
        World w = target.getWorld();

        // Right before the fling: 1 heart per hit.
        gem.hurt(holder, target, hits * c.getDouble(b + "damage-hearts-per-hit", 1.0));
        if (target.isDead()) {
            return;
        }

        // Then thrown 3 blocks per hit, up and the way the holder is facing.
        double blocks = hits * c.getDouble(b + "blocks-per-hit", 3.0);
        Vector flat = holder.getLocation().getDirection();
        flat.setY(0);
        if (flat.lengthSquared() < 1.0E-4) {
            flat = f.dir.clone();
        }
        if (flat.lengthSquared() < 1.0E-4) {
            flat = new Vector(0, 0, 1);
        }
        flat.normalize();
        double lift = Math.min(c.getDouble(b + "fling-max-lift", 1.1),
                c.getDouble(b + "fling-base-lift", 0.45) + c.getDouble(b + "fling-lift-per-block", 0.03) * blocks);
        double speed = FlingPhysics.speedFor(blocks, lift);
        Vector velocity = flat.multiply(speed);
        velocity.setY(lift);
        target.setVelocity(velocity);

        w.playSound(target.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_BLAST, SoundCategory.PLAYERS, 1.4f, 0.8f);
        w.playSound(target.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 0.8f, 1.6f);
        if (gem.abilityParticles(GemText.Ability.PENANCE)) {
            w.spawnParticle(Particle.END_ROD, target.getLocation().add(0, 1, 0), 30, 0.4, 0.6, 0.4, 0.15);
        }
    }

    // ==================================================================
    // FLIGHT: shared by HALO RUSH (left, double hit the air) and HEAVEN'S DIVE (right, right click the air)
    // The riptide spin, steered by where you look, for a few seconds. Touch an untrusted player: they take
    // damage and you land. A raised shield blocks it (and loses durability).
    // Heaven's Dive also has its own bigger hitbox, a damage bonus for height, and it ends when you land.
    // ==================================================================

    public void haloRush(Player p) {
        flight(p, GemText.Ability.HALO_RUSH, result -> {
            gem.state().finish(p.getUniqueId(), GemState.Slot.LEFT, gem.cooldownMs(GemState.Slot.LEFT));
        });
    }

    private void flight(Player p, GemText.Ability ab, FlightEnd end) {
        FileConfiguration c = plugin.getConfig();
        String b = ab.base();
        final boolean isDive = ab == GemText.Ability.HEAVENS_DIVE;
        final int maxTicks = (int) Math.max(10, c.getDouble(b + "duration-seconds", 5.0) * 20);
        final double speed = Math.max(0.1, c.getDouble(b + "speed", 0.9));
        final double hearts = c.getDouble(b + "damage-hearts", 3.0);
        final int shieldDamage = Math.max(0, c.getInt(b + "shield-durability", 25));
        final boolean particles = gem.abilityParticles(ab);
        // Only Heaven's Dive: a bigger hitbox around every target, and landing ends the dive.
        final double hitExpand = isDive ? Math.max(0.0, c.getDouble(b + "hitbox-expand", 1.5)) : 0.0;
        final int groundStopTicks = isDive
                ? (int) Math.round(Math.max(0.0, c.getDouble(b + "ground-stop-seconds", 1.5)) * 20.0) : 0;
        final Color trailColor = GemManager.parseColor(c.getString(b + "trail-color", "#FFFFFF"), 0xFFFFFF);
        final UUID id = p.getUniqueId();
        final World world = p.getWorld();

        p.setFallDistance(0f);
        flying.add(id);
        RiptideSpin.start(p, maxTicks + 5);
        world.playSound(p.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, SoundCategory.PLAYERS, 1.2f, 1.0f);

        run(new BukkitRunnable() {
            int t = 0;
            int stuck = 0;
            int groundTicks = 0;
            int airTicks = 0;
            Location last = p.getLocation();
            Location lastTrail = p.getLocation();

            private void stop(Result result) {
                cancel();
                flying.remove(id);
                if (p.isOnline()) {
                    RiptideSpin.stop(p);
                    p.setFallDistance(0f);
                    p.setVelocity(p.getEyeLocation().getDirection().multiply(0.25));
                }
                end.done(result);
            }

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead()) {
                    stop(Result.MISS);
                    return;
                }
                t++;
                // Always the way the player is looking right now, up and down included.
                Vector dir = p.getEyeLocation().getDirection().normalize();
                p.setVelocity(dir.clone().multiply(speed));
                p.setFallDistance(0f);
                // The server ends a spin when you bump into something, keep it going.
                if (RiptideSpin.available() && !p.isRiptiding()) {
                    RiptideSpin.start(p, Math.max(2, maxTicks - t + 2));
                }

                Location now = p.getLocation();
                if (particles) {
                    if (isDive) {
                        whiteTrail(world, lastTrail, now, trailColor);
                    } else {
                        trail(world, now, dir, t);
                    }
                }
                lastTrail = now;

                // Heaven's Dive ends once you have been on the ground a moment (a short hop doesn't count).
                boolean onGround = false;
                if (groundStopTicks > 0) {
                    onGround = touchingGround(p);
                    if (onGround) {
                        groundTicks++;
                        airTicks = 0;
                    } else if (++airTicks > 3) {
                        groundTicks = 0;
                    }
                    if (groundTicks >= groundStopTicks) {
                        stop(Result.MISS);
                        return;
                    }
                }

                // Touching somebody. For Heaven's Dive every target's hitbox is bigger.
                BoundingBox me = p.getBoundingBox().clone().expand(0.5);
                for (LivingEntity target : gem.targets(p, now.clone().add(0, 1, 0), 3.0 + hitExpand)) {
                    if (target.getBoundingBox().clone().expand(hitExpand).overlaps(me)) {
                        double dealt = isDive ? diveDamage(p, hearts) : hearts;
                        stop(resolveHit(p, target, dealt, shieldDamage));
                        return;
                    }
                }

                // Flying into a wall ends it too (diving into the ground is not "stuck", the ground stop handles it).
                if (last.getWorld() == null || !last.getWorld().equals(now.getWorld())) {
                    stop(Result.MISS);
                    return;
                }
                double moved = now.distance(last);
                last = now;
                boolean divingIntoGround = onGround && dir.getY() < -0.1;
                if (t > 5 && moved < speed * 0.2 && !divingIntoGround) {
                    stuck++;
                } else {
                    stuck = 0;
                }
                if (stuck >= 4 || t >= maxTicks) {
                    stop(Result.MISS);
                }
            }
        }, 1L, 1L);
    }

    /** On the ground, or standing right on top of a solid block. */
    private static boolean touchingGround(Player p) {
        if (p.isOnGround()) {
            return true;
        }
        BoundingBox box = p.getBoundingBox();
        World w = p.getWorld();
        int y = (int) Math.floor(box.getMinY() - 0.15);
        double[] xs = {box.getMinX(), box.getMaxX()};
        double[] zs = {box.getMinZ(), box.getMaxZ()};
        for (double x : xs) {
            for (double z : zs) {
                if (w.getBlockAt((int) Math.floor(x), y, (int) Math.floor(z)).getType().isSolid()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A line of {@code color} dust (plus a few white sparks) from where the player was to where they are. */
    private void whiteTrail(World w, Location from, Location to, Color color) {
        if (from.getWorld() == null || !from.getWorld().equals(to.getWorld())) {
            return;
        }
        Vector delta = to.toVector().subtract(from.toVector());
        double length = delta.length();
        int steps = (int) Math.max(1, Math.ceil(length / 0.3));
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int perStep = (int) Math.max(1, Math.round(2.0 * gem.density()));
        for (int i = 0; i <= steps; i++) {
            double f = (double) i / steps;
            double x = from.getX() + delta.getX() * f;
            double y = from.getY() + delta.getY() * f + 1.0;
            double z = from.getZ() + delta.getZ() * f;
            for (int k = 0; k < perStep; k++) {
                gem.dustWith(w, x + rnd.nextGaussian() * 0.12, y + rnd.nextGaussian() * 0.12,
                        z + rnd.nextGaussian() * 0.12, color, 1.7);
            }
            if (i % 2 == 0) {
                w.spawnParticle(Particle.END_ROD, x, y, z, 1, 0.05, 0.05, 0.05, 0);
            }
            if (i % 3 == 0) {
                w.spawnParticle(Particle.CLOUD, x, y, z, 1, 0.1, 0.1, 0.1, 0);
            }
        }
    }

    private void trail(World w, Location now, Vector dir, int t) {
        Location behind = now.clone().add(0, 1, 0).subtract(dir.clone().multiply(0.6));
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int count = (int) Math.max(3, Math.round(6 * gem.density()));
        for (int i = 0; i < count; i++) {
            gem.dust(w, behind.getX() + rnd.nextGaussian() * 0.3, behind.getY() + rnd.nextGaussian() * 0.3,
                    behind.getZ() + rnd.nextGaussian() * 0.3, i % 2 == 0, 1.4);
        }
        if (t % 3 == 0) {
            w.spawnParticle(Particle.END_ROD, behind, 2, 0.2, 0.2, 0.2, 0.02);
        }
    }

    private Result resolveHit(Player p, LivingEntity target, double hearts, int shieldDamage) {
        World w = target.getWorld();
        if (target instanceof Player tp && isBlocking(tp, p)) {
            damageShield(tp, shieldDamage);
            w.playSound(tp.getLocation(), Sound.ITEM_SHIELD_BLOCK, SoundCategory.PLAYERS, 1.2f, 0.8f);
            w.spawnParticle(Particle.CRIT, tp.getLocation().add(0, 1, 0), 15, 0.4, 0.5, 0.4, 0.2);
            return Result.BLOCKED;
        }
        gem.hurt(p, target, hearts);
        w.playSound(target.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 1.0f, 1.4f);
        w.spawnParticle(Particle.EXPLOSION_EMITTER, target.getLocation().add(0, 1, 0), 1);
        w.spawnParticle(Particle.END_ROD, target.getLocation().add(0, 1, 0), 25, 0.4, 0.6, 0.4, 0.2);
        return Result.HIT;
    }

    /** Holding a shield up and facing the attacker. */
    private boolean isBlocking(Player defender, Player attacker) {
        if (!defender.isBlocking()) {
            return false;
        }
        Vector facing = defender.getEyeLocation().getDirection();
        facing.setY(0);
        Vector toAttacker = attacker.getLocation().toVector().subtract(defender.getLocation().toVector());
        toAttacker.setY(0);
        if (facing.lengthSquared() < 1.0E-6 || toAttacker.lengthSquared() < 1.0E-6) {
            return true;
        }
        return facing.normalize().dot(toAttacker.normalize()) > 0;
    }

    private void damageShield(Player defender, int amount) {
        if (amount <= 0) {
            return;
        }
        PlayerInventory inv = defender.getInventory();
        boolean mainHand = inv.getItemInMainHand().getType() == Material.SHIELD;
        ItemStack shield = mainHand ? inv.getItemInMainHand() : inv.getItemInOffHand();
        if (shield.getType() != Material.SHIELD) {
            return;
        }
        ItemMeta meta = shield.getItemMeta();
        if (!(meta instanceof Damageable d)) {
            return;
        }
        int damage = d.getDamage() + amount;
        if (damage >= shield.getType().getMaxDurability()) {
            if (mainHand) {
                inv.setItemInMainHand(null);
            } else {
                inv.setItemInOffHand(null);
            }
            defender.getWorld().playSound(defender.getLocation(), Sound.ITEM_SHIELD_BREAK, SoundCategory.PLAYERS, 1.0f, 1.0f);
        } else {
            d.setDamage(damage);
            shield.setItemMeta(meta);
            if (mainHand) {
                inv.setItemInMainHand(shield);
            } else {
                inv.setItemInOffHand(shield);
            }
        }
    }

    // ==================================================================
    // RIGHT (right click the air): HEAVEN'S DIVE
    // You are thrown straight up first, then the dive starts by itself (right click during the rise to dive at
    // once). After you hit somebody you are thrown up again for the next dive, up to 3 dives in total.
    // Missing, being blocked, or landing on any dive puts it on cooldown. The HUD just says Active until then.
    // The harder you hit from high up, the more damage it does (up to a cap).
    // ==================================================================

    public void heavensDive(Player p) {
        Chain ch = new Chain();
        chains.put(p.getUniqueId(), ch);
        launch(p, ch, true); // thrown up first, the dive starts a moment later
    }

    private void dive(Player p, Chain ch) {
        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.HEAVENS_DIVE.base();
        UUID id = p.getUniqueId();
        ch.flying = true;
        flight(p, GemText.Ability.HEAVENS_DIVE, result -> {
            ch.flying = false;
            if (result == Result.HIT) {
                ch.hits++;
                int max = Math.max(1, c.getInt(b + "max-hits", 3));
                if (ch.hits < max && p.isOnline() && !p.isDead()) {
                    launch(p, ch, false); // a hit throws you back up into the next dive
                    return;
                }
            }
            endChain(id);
        });
    }

    /**
     * Throws the player straight up, trails them while they rise, and starts the next dive afterwards.
     * {@code first} is the launch at the very start of Heaven's Dive, otherwise it is the one after a hit.
     */
    private void launch(Player p, Chain ch, boolean first) {
        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.HEAVENS_DIVE.base();
        final UUID id = p.getUniqueId();
        double lift = clamp(c.getDouble(b + (first ? "launch-lift" : "relaunch-lift"), first ? 1.1 : 0.9), 0.2, 2.5);
        final int delay = (int) Math.max(1, Math.round(Math.max(0.0,
                c.getDouble(b + (first ? "launch-delay-seconds" : "relaunch-delay-seconds"), first ? 0.6 : 0.5)) * 20.0));
        final boolean particles = gem.abilityParticles(GemText.Ability.HEAVENS_DIVE);
        final Color trailColor = GemManager.parseColor(c.getString(b + "trail-color", "#FFFFFF"), 0xFFFFFF);
        final World w = p.getWorld();

        p.setFallDistance(0f);
        p.setVelocity(new Vector(0, lift, 0));
        playLaunchSound(w, p.getLocation());
        if (particles) {
            Location feet = p.getLocation();
            w.spawnParticle(Particle.CLOUD, feet, 14, 0.3, 0.1, 0.3, 0.06);
            w.spawnParticle(Particle.END_ROD, feet.clone().add(0, 0.5, 0), 14, 0.3, 0.4, 0.3, 0.12);
        }

        ch.relaunch = run(new BukkitRunnable() {
            int ticks = 0;
            Location prev = p.getLocation();

            @Override
            public void run() {
                if (chains.get(id) != ch || !p.isOnline() || p.isDead()) {
                    cancel();
                    if (chains.get(id) == ch) {
                        endChain(id);
                    }
                    return;
                }
                Location now = p.getLocation();
                p.setFallDistance(0f);
                if (particles) {
                    whiteTrail(w, prev, now, trailColor);
                }
                prev = now;
                if (++ticks >= delay) {
                    cancel();
                    ch.relaunch = null;
                    dive(p, ch);
                }
            }
        }, 1L, 1L);
    }

    /** The launch sound. It is a sound id from config.yml, so it can be changed there (or by a resource pack). */
    private void playLaunchSound(World w, Location at) {
        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.HEAVENS_DIVE.base();
        String sound = c.getString(b + "launch-sound", "minecraft:entity.wind_charge.wind_burst");
        if (sound == null || sound.isEmpty()) {
            return;
        }
        float volume = (float) c.getDouble(b + "launch-sound-volume", 1.2);
        float pitch = (float) c.getDouble(b + "launch-sound-pitch", 1.0);
        w.playSound(at, sound, SoundCategory.PLAYERS, volume, pitch);
    }

    /** Heaven's Dive damage: the base hit plus a bonus for every block above the ground, never more than the cap. */
    private double diveDamage(Player p, double baseHearts) {
        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.HEAVENS_DIVE.base();
        double perBlock = Math.max(0.0, c.getDouble(b + "height-bonus-hearts-per-block", 0.25));
        double cap = c.getDouble(b + "damage-cap-hearts", 10.0);
        double damage = baseHearts + perBlock * heightAboveGround(p);
        return cap > 0 ? Math.min(cap, damage) : damage; // a cap of 0 means no cap
    }

    /** How many blocks of air are between the player's feet and the ground below (at most 150). */
    private double heightAboveGround(Player p) {
        Location l = p.getLocation();
        World w = l.getWorld();
        if (w == null) {
            return 0.0;
        }
        RayTraceResult ray = w.rayTraceBlocks(l, new Vector(0, -1, 0), 150.0, FluidCollisionMode.NEVER, true);
        if (ray == null) {
            return 150.0;
        }
        return Math.max(0.0, l.getY() - ray.getHitPosition().getY());
    }

    /** A right click while a sequence is waiting for its next dive. Returns true if the click was used. */
    public boolean continueDive(Player p) {
        Chain ch = chains.get(p.getUniqueId());
        if (ch == null) {
            return false;
        }
        if (ch.flying) {
            return true; // already diving, ignore the click
        }
        if (ch.relaunch != null) {
            ch.relaunch.cancel(); // dive right now instead of waiting for the rise to finish
            ch.relaunch = null;
            dive(p, ch);
        }
        return true;
    }

    private void endChain(UUID id) {
        Chain ch = chains.remove(id);
        if (ch == null) {
            return;
        }
        if (ch.relaunch != null) {
            ch.relaunch.cancel();
        }
        gem.state().finish(id, GemState.Slot.RIGHT, gem.cooldownMs(GemState.Slot.RIGHT));
    }

    // ==================================================================
    // MIDDLE: RECKONING
    // Pulls everyone in the radius toward you. The first person to reach you (or the end of the timer) sets
    // off an explosion: full damage for anyone pulled all the way in, less the farther away they are.
    // Everyone in the radius then has ender pearls and wind charges on cooldown, with no message.
    // ==================================================================

    public void reckoning(Player p) {
        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.RECKONING.base();
        final double radius = Math.max(2.0, c.getDouble(b + "radius", 12.0));
        final int maxTicks = (int) (Math.max(1.0, c.getDouble(b + "duration-seconds", 5.0)) * 20);
        final double pullSpeed = Math.max(0.05, c.getDouble(b + "pull-speed", 0.45));
        final double hearts = c.getDouble(b + "damage-hearts", 4.0);
        final double minFraction = clamp(c.getDouble(b + "min-damage-percent", 25.0) / 100.0, 0.0, 1.0);
        final double contact = Math.max(0.5, c.getDouble(b + "contact-distance", 2.0));
        final int lockTicks = (int) Math.max(0, c.getDouble(b + "lock-seconds", 5.0) * 20);
        final boolean particles = gem.abilityParticles(GemText.Ability.RECKONING);
        final World world = p.getWorld();

        world.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, 1.6f, 0.6f);

        run(new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead()) {
                    finish();
                    return;
                }
                Location center = p.getLocation().add(0, 1.0, 0);
                BoundingBox touch = p.getBoundingBox().clone().expand(0.5);
                boolean touching = false;

                for (LivingEntity target : gem.targets(p, center, radius)) {
                    if (target.getBoundingBox().overlaps(touch)) {
                        touching = true;
                        continue;
                    }
                    // Drag them in. The velocity is reset every tick and slowness keeps them from walking away.
                    Vector toward = center.toVector().subtract(
                            target.getLocation().add(0, target.getHeight() / 2.0, 0).toVector());
                    if (toward.lengthSquared() < 1.0E-6) {
                        continue;
                    }
                    Vector vel = toward.normalize().multiply(pullSpeed);
                    vel.setY(Math.max(-0.25, Math.min(0.25, vel.getY())));
                    target.setVelocity(vel);
                    if (ticks % 5 == 0) {
                        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 12, 6, false, false, false));
                    }
                }

                if (particles) {
                    swirl(world, center, radius, ticks);
                }

                if (touching || ticks >= maxTicks) {
                    explode(p, center, radius, hearts, minFraction, contact, lockTicks, particles);
                    finish();
                    return;
                }
                ticks++;
            }

            private void finish() {
                cancel();
                gem.state().endActive(p.getUniqueId(), GemState.Slot.MIDDLE);
            }
        }, 0L, 1L);
    }

    /** A ring that keeps shrinking toward the holder, plus a pale core. */
    private void swirl(World w, Location center, double radius, int ticks) {
        double phase = (ticks % 16) / 16.0;
        double ringRadius = Math.max(0.8, radius * (1.0 - phase));
        int points = (int) Math.max(10, Math.round(24 * gem.density()));
        double spin = ticks * 0.35;
        for (int i = 0; i < points; i++) {
            double a = spin + i * 2 * Math.PI / points;
            double y = center.getY() + Math.sin(a * 2 + ticks * 0.2) * 0.6;
            gem.dust(w, center.getX() + Math.cos(a) * ringRadius, y, center.getZ() + Math.sin(a) * ringRadius,
                    i % 2 == 0, 1.5);
        }
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int i = 0; i < Math.max(3, Math.round(6 * gem.density())); i++) {
            gem.dust(w, center.getX() + rnd.nextGaussian() * 0.5, center.getY() + rnd.nextGaussian() * 0.5,
                    center.getZ() + rnd.nextGaussian() * 0.5, false, 2.2);
        }
    }

    private void explode(Player holder, Location center, double radius, double hearts, double minFraction,
                         double contact, int lockTicks, boolean particles) {
        World w = center.getWorld();
        if (w == null) {
            return;
        }
        w.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 2.0f, 0.8f);
        w.playSound(center, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, SoundCategory.PLAYERS, 1.5f, 1.2f);

        if (particles) {
            w.spawnParticle(Particle.EXPLOSION_EMITTER, center, 1);
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            int count = (int) Math.max(60, Math.round(220 * gem.density()));
            for (int i = 0; i < count; i++) {
                Vector d = new Vector(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian());
                if (d.lengthSquared() < 1.0E-6) {
                    continue;
                }
                d.normalize().multiply(radius * Math.cbrt(rnd.nextDouble()));
                gem.dust(w, center.getX() + d.getX(), center.getY() + d.getY(), center.getZ() + d.getZ(),
                        i % 2 == 0, 2.0);
            }
        }

        for (LivingEntity target : gem.targets(holder, center, radius)) {
            double distance = Math.sqrt(GemManager.distanceSq(center, target.getBoundingBox()));
            double fraction = distance <= contact ? 1.0 : clamp(1.0 - distance / radius, minFraction, 1.0);
            gem.hurt(holder, target, hearts * fraction);
            // Silent lock: no message, the items just go on cooldown whether they were used or not.
            if (target instanceof Player victim && lockTicks > 0) {
                victim.setCooldown(Material.ENDER_PEARL, lockTicks);
                victim.setCooldown(Material.WIND_CHARGE, lockTicks);
            }
        }
    }

    // ==================================================================
    // RIGHT (right click the ground): SANCTIFIED HEARTH (see CampfireManager)
    // ==================================================================

    /** @return true if the campfire was placed. */
    public boolean hearth(Player p, Block clicked) {
        return campfire.place(p, clicked);
    }

    // ==================================================================
    // Clean-up
    // ==================================================================

    /** A player left the server. */
    public void onQuit(UUID id) {
        Frozen asTarget = frozenTargets.get(id);
        if (asTarget != null) {
            release(asTarget, false);
        }
        Chain ch = chains.get(id);
        if (ch != null && !ch.flying) {
            endChain(id);
        }
        campfire.forget(id);
        // A running flight notices the player is gone on its next tick and ends itself.
    }

    /** A player died. */
    public void onDeath(Player p) {
        onQuit(p.getUniqueId());
    }

    public void shutdown() {
        for (BukkitTask t : new ArrayList<>(tasks)) {
            t.cancel();
        }
        tasks.clear();
        for (UUID id : new ArrayList<>(flying)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                RiptideSpin.stop(p);
            }
        }
        flying.clear();
        chains.clear();
        for (Frozen f : new ArrayList<>(frozenTargets.values())) {
            Entity te = Bukkit.getEntity(f.target);
            if (te instanceof LivingEntity t && !(t instanceof Player)) {
                t.removePotionEffect(PotionEffectType.SLOWNESS);
            }
        }
        frozenTargets.clear();
        frozenByHolder.clear();
        campfire.shutdown();
    }

    /** Lists every Hearth the gem has up (for /wraith status). */
    List<String> describeHearths() {
        return campfire.describe();
    }
}
