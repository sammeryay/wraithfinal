package dev.wraithgem;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Sanctified Hearth: a campfire that turns the ground around it into magma, netherrack and basalt,
 * heals the holder and their trusted players, and burns everyone else standing in it.
 * <p>
 * Every block it changes is remembered (also in plugins/WraithGem/hearths.yml) and put back when the
 * campfire is gone, so a restart or a crash can't leave the world scarred.
 */
public final class CampfireManager {

    private static final long TICK = 10L;

    /** A block as it was before the Hearth changed it, and what the Hearth turned it into. */
    private record Snap(int x, int y, int z, String data, String placed) { }

    private static final class Hearth {
        final UUID id = UUID.randomUUID();
        final UUID owner;
        final String worldName;
        final Location base;
        final Location center;
        final double radius;
        final long endAt;
        final List<Snap> snaps = new ArrayList<>();
        final Set<String> keys = new HashSet<>();
        BukkitTask task;
        int ticks;

        Hearth(UUID owner, Block baseBlock, double radius, long endAt) {
            this.owner = owner;
            this.worldName = baseBlock.getWorld().getName();
            this.base = baseBlock.getLocation();
            this.center = baseBlock.getLocation().add(0.5, 0.5, 0.5);
            this.radius = radius;
            this.endAt = endAt;
        }
    }

    private final WraithGemPlugin plugin;
    private final GemManager gem;
    private final File file;
    private final YamlConfiguration data;

    private final Map<UUID, Hearth> hearths = new HashMap<>();
    private final Map<UUID, Hearth> byOwner = new HashMap<>();
    private final Map<String, Hearth> campfireKeys = new HashMap<>();
    private final Set<String> protectedKeys = new HashSet<>();
    /** Per player: when they started digging a Hearth campfire, and when we last saw them still digging. */
    private final Map<UUID, long[]> digging = new HashMap<>();

    public CampfireManager(WraithGemPlugin plugin, GemManager gem) {
        this.plugin = plugin;
        this.gem = gem;
        plugin.getDataFolder().mkdirs();
        this.file = new File(plugin.getDataFolder(), "hearths.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    // ------------------------------------------------------------------
    // Placing
    // ------------------------------------------------------------------

    /** @return true if the campfire was placed (the ability then goes on cooldown). */
    public boolean place(Player p, Block ground) {
        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.HEARTH.base();

        if (!ground.getType().isSolid()) {
            return false;
        }
        Block base = ground.getRelative(BlockFace.UP);
        // Free space, or something soft like grass and flowers (never a sign, chest or other tile entity).
        boolean free = base.getType().isAir()
                || (base.isPassable() && !base.isLiquid() && !(base.getState() instanceof TileState));
        if (!free) {
            return false;
        }
        if (protectedKeys.contains(key(base))) {
            return false;
        }

        Hearth previous = byOwner.get(p.getUniqueId());
        if (previous != null) {
            remove(previous); // one Hearth per holder
        }

        double radius = Math.max(1.0, c.getDouble(b + "radius", 5.0));
        long endAt = System.currentTimeMillis()
                + (long) (Math.max(1.0, c.getDouble(b + "duration-seconds", 20.0)) * 1000);
        Hearth h = new Hearth(p.getUniqueId(), base, radius, endAt);

        replace(h, base, Material.CAMPFIRE);
        Block above = base.getRelative(BlockFace.UP);
        if (!above.getType().isAir() && above.isPassable() && !above.isLiquid()) {
            replace(h, above, Material.AIR); // tall grass and the like
        }
        if (c.getBoolean(b + "convert-ground", true)) {
            convertGround(h, base, radius, palette(c, b));
        }

        hearths.put(h.id, h);
        byOwner.put(h.owner, h);
        campfireKeys.put(key(base), h);
        persist(h);

        World w = base.getWorld();
        w.playSound(h.center, Sound.BLOCK_CAMPFIRE_CRACKLE, SoundCategory.PLAYERS, 1.5f, 0.8f);
        w.playSound(h.center, Sound.ENTITY_BLAZE_SHOOT, SoundCategory.PLAYERS, 1.0f, 0.6f);
        h.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(h), TICK, TICK);
        return true;
    }

    private List<Material> palette(FileConfiguration c, String b) {
        List<Material> out = new ArrayList<>();
        for (String s : c.getStringList(b + "ground-blocks")) {
            Material m = Material.matchMaterial(s);
            if (m != null && m.isBlock()) {
                out.add(m);
            }
        }
        if (out.isEmpty()) {
            out.add(Material.NETHERRACK);
        }
        return out;
    }

    /** Remembers what a block was, then changes it. */
    private void replace(Hearth h, Block block, Material mat) {
        h.snaps.add(new Snap(block.getX(), block.getY(), block.getZ(), block.getBlockData().getAsString(), mat.name()));
        h.keys.add(key(block));
        protectedKeys.add(key(block));
        block.setType(mat, false);
    }

    /** The top layer of the ground around the campfire turns into netherrack, magma and basalt. */
    private void convertGround(Hearth h, Block base, double radius, List<Material> palette) {
        World w = base.getWorld();
        int cx = base.getX();
        int cy = base.getY();
        int cz = base.getZ();
        int r = (int) Math.ceil(radius);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                Block ground = null;
                for (int dy = 2; dy >= -3; dy--) {
                    Block candidate = w.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (convertible(candidate) && !candidate.getRelative(BlockFace.UP).getType().isOccluding()) {
                        ground = candidate;
                        break;
                    }
                }
                if (ground == null) {
                    continue;
                }
                Block above = ground.getRelative(BlockFace.UP);
                if (!protectedKeys.contains(key(above)) && !above.getType().isAir()
                        && above.isPassable() && !above.isLiquid()) {
                    replace(h, above, Material.AIR); // grass and flowers can't stand on netherrack
                }
                replace(h, ground, palette.get(rnd.nextInt(palette.size())));
            }
        }
    }

    /** Solid terrain only: no chests, furnaces and other tile entities, nothing unbreakable. */
    private boolean convertible(Block b) {
        Material m = b.getType();
        if (!m.isSolid() || !m.isOccluding() || m.getHardness() < 0 || m == Material.BEDROCK) {
            return false;
        }
        if (protectedKeys.contains(key(b))) {
            return false;
        }
        return !(b.getState() instanceof TileState);
    }

    // ------------------------------------------------------------------
    // The campfire's effects, every half second
    // ------------------------------------------------------------------

    private void tick(Hearth h) {
        World w = h.center.getWorld();
        if (w == null || System.currentTimeMillis() >= h.endAt || h.base.getBlock().getType() != Material.CAMPFIRE) {
            remove(h);
            return;
        }
        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.HEARTH.base();
        h.ticks++;
        boolean healTick = h.ticks % 2 == 0; // once a second
        double healHearts = c.getDouble(b + "heal-hearts-per-second", 1.5);
        int mend = c.getInt(b + "mend-per-second", 4);
        double fire = c.getDouble(b + "fire-damage-hearts-per-second", 1.0) * (TICK / 20.0);
        boolean mobs = c.getBoolean("wraith-gem.affect-mobs", false);
        Player owner = Bukkit.getPlayer(h.owner);
        double rSq = h.radius * h.radius;

        for (Entity e : w.getNearbyEntities(h.center, h.radius, h.radius, h.radius)) {
            if (!(e instanceof LivingEntity le) || le instanceof ArmorStand || le.isDead()) {
                continue;
            }
            if (le.getLocation().distanceSquared(h.center) > rSq) {
                continue;
            }
            if (le instanceof Player pl) {
                if (pl.getGameMode() == GameMode.SPECTATOR) {
                    continue;
                }
                if (gem.isFriend(h.owner, pl)) {
                    // The holder and the people they trust: health and armor.
                    if (healTick) {
                        gem.heal(pl, healHearts, mend);
                    }
                } else {
                    burn(owner, pl, fire);
                }
            } else if (mobs) {
                burn(owner, le, fire);
            }
        }

        if (gem.abilityParticles(GemText.Ability.HEARTH)) {
            w.spawnParticle(Particle.FLAME, h.center.clone().add(0, 0.4, 0), 4, 0.2, 0.2, 0.2, 0.01);
            int points = (int) Math.max(16, Math.round(36 * gem.density()));
            for (int i = 0; i < points; i++) {
                double a = i * 2 * Math.PI / points + h.ticks * 0.2;
                gem.dust(w, h.center.getX() + Math.cos(a) * h.radius, h.center.getY() - 0.3,
                        h.center.getZ() + Math.sin(a) * h.radius, i % 2 == 0, 1.2);
            }
        }
    }

    private void burn(Player owner, LivingEntity target, double hearts) {
        target.setFireTicks(Math.max(target.getFireTicks(), 40));
        gem.fireHurt(owner, target, hearts);
    }

    // ------------------------------------------------------------------
    // Removing it (time ran out, broken, or the plugin is stopping)
    // ------------------------------------------------------------------

    private void remove(Hearth h) {
        if (h.task != null) {
            h.task.cancel();
            h.task = null;
        }
        if (hearths.remove(h.id) == null) {
            return;
        }
        byOwner.remove(h.owner, h);
        gem.state().endActive(h.owner, GemState.Slot.RIGHT); // the HUD stops saying "Active" (the cooldown keeps running)
        campfireKeys.remove(key(h.base.getBlock()));
        for (String k : h.keys) {
            protectedKeys.remove(k);
        }

        World w = h.center.getWorld();
        if (w != null) {
            boolean revert = plugin.getConfig().getBoolean(GemText.Ability.HEARTH.base() + "revert-blocks", true);
            restore(w, h.snaps, revert);
            w.playSound(h.center, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.PLAYERS, 1.0f, 1.0f);
        }
        data.set("hearths." + h.id, null);
        save();
    }

    /** Puts blocks back, newest change first. Blocks somebody has built over in the meantime are left alone. */
    private void restore(World w, List<Snap> snaps, boolean includeGround) {
        for (int i = snaps.size() - 1; i >= 0; i--) {
            Snap s = snaps.get(i);
            if (!includeGround && !s.placed().equals("CAMPFIRE") && !s.placed().equals("AIR")) {
                continue;
            }
            Block b = w.getBlockAt(s.x(), s.y(), s.z());
            Material current = b.getType();
            if (!current.name().equals(s.placed()) && !current.isAir()) {
                continue;
            }
            try {
                b.setBlockData(Bukkit.createBlockData(s.data()), false);
            } catch (IllegalArgumentException ignored) {
                // a block state this version doesn't know, leave it
            }
        }
    }

    /** Server stopping: every Hearth is cleaned up now. */
    public void shutdown() {
        for (Hearth h : new ArrayList<>(hearths.values())) {
            remove(h);
        }
        digging.clear();
    }

    /** On startup: put back anything a crash or a hard stop left behind. */
    public void recover() {
        ConfigurationSection section = data.getConfigurationSection("hearths");
        if (section == null) {
            return;
        }
        int fixed = 0;
        for (String id : new ArrayList<>(section.getKeys(false))) {
            String worldName = data.getString("hearths." + id + ".world");
            World w = worldName == null ? null : Bukkit.getWorld(worldName);
            if (w == null) {
                continue; // that world isn't loaded, try again next start
            }
            List<Snap> snaps = new ArrayList<>();
            for (String line : data.getStringList("hearths." + id + ".blocks")) {
                String[] parts = line.split("\\|", 5);
                if (parts.length < 5) {
                    continue;
                }
                try {
                    snaps.add(new Snap(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                            Integer.parseInt(parts[2]), parts[3], parts[4]));
                } catch (NumberFormatException ignored) {
                    // skip a corrupted line
                }
            }
            restore(w, snaps, true);
            data.set("hearths." + id, null);
            fixed++;
        }
        save();
        if (fixed > 0) {
            plugin.getLogger().info("Put back the ground of " + fixed + " Hearth(s) left over from the last run.");
        }
    }

    private void persist(Hearth h) {
        List<String> lines = new ArrayList<>();
        for (Snap s : h.snaps) {
            lines.add(s.x() + "|" + s.y() + "|" + s.z() + "|" + s.data() + "|" + s.placed());
        }
        data.set("hearths." + h.id + ".world", h.worldName);
        data.set("hearths." + h.id + ".blocks", lines);
        save();
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save hearths.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Breaking the campfire: 2 seconds with an axe, longer with anything else
    // ------------------------------------------------------------------

    public boolean isHearthCampfire(Block b) {
        return campfireKeys.containsKey(key(b));
    }

    /** True for the campfire and every block the Hearth changed (explosions and pistons leave these alone). */
    public boolean isProtected(Block b) {
        return protectedKeys.contains(key(b));
    }

    /** The player started digging. Keeps the original start time while they keep at it. */
    public void onDamage(BlockDamageEvent e) {
        if (!isHearthCampfire(e.getBlock())) {
            return;
        }
        UUID id = e.getPlayer().getUniqueId();
        long now = System.currentTimeMillis();
        long[] d = digging.get(id);
        if (d == null || now - d[1] > 1500) {
            digging.put(id, new long[] {now, now});
        } else {
            d[1] = now;
        }
    }

    /**
     * Mining finishes after about half a second with an axe, so a break that comes too early is cancelled.
     * The player keeps holding the button and it goes through once the full time has passed.
     */
    public void onBreak(BlockBreakEvent e) {
        Hearth h = campfireKeys.get(key(e.getBlock()));
        if (h == null) {
            return;
        }
        Player p = e.getPlayer();
        FileConfiguration c = plugin.getConfig();
        String b = GemText.Ability.HEARTH.base();

        if (p.getGameMode() != GameMode.CREATIVE) {
            boolean axe = p.getInventory().getItemInMainHand().getType().name().endsWith("_AXE");
            double needSeconds = axe ? c.getDouble(b + "break-seconds-axe", 2.0)
                    : c.getDouble(b + "break-seconds-other", 6.0);
            long now = System.currentTimeMillis();
            long[] d = digging.get(p.getUniqueId());
            long elapsed = d == null ? 0 : now - d[0];
            if (d != null) {
                d[1] = now;
            }
            if (elapsed + 100 < (long) (needSeconds * 1000)) {
                e.setCancelled(true);
                return;
            }
        }
        digging.remove(p.getUniqueId());
        e.setDropItems(false);
        Bukkit.getScheduler().runTask(plugin, () -> remove(h));
    }

    public void forget(UUID player) {
        digging.remove(player);
    }

    // ------------------------------------------------------------------
    // Queries for the listeners
    // ------------------------------------------------------------------

    /** Inside a Hearth that belongs to this player or to someone who trusts them (magma and fire can't hurt them). */
    public boolean inFriendlyZone(Player p) {
        String world = p.getWorld().getName();
        for (Hearth h : hearths.values()) {
            if (!h.worldName.equals(world)) {
                continue;
            }
            double reach = h.radius + 1.0;
            if (p.getLocation().distanceSquared(h.center) <= reach * reach && gem.isFriend(h.owner, p)) {
                return true;
            }
        }
        return false;
    }

    /** One line per Hearth that is up, for /wraith status. */
    List<String> describe() {
        List<String> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (Hearth h : hearths.values()) {
            String name = Bukkit.getOfflinePlayer(h.owner).getName();
            out.add((name != null ? name : h.owner.toString()) + " at " + h.base.getBlockX() + " " + h.base.getBlockY()
                    + " " + h.base.getBlockZ() + " in " + h.worldName + ", "
                    + Math.max(0, (h.endAt - now) / 1000) + "s left");
        }
        return out;
    }
}
