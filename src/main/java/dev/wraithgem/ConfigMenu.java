package dev.wraithgem;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.function.Supplier;

/**
 * The in-game config menu, built with Paper's dialog API (Paper 1.21.7 or newer).
 * A main menu opens one page per area; Save writes config.yml and applies it straight away.
 */
public final class ConfigMenu {

    private static final String P = "wraith-gem.";
    private static final TextColor GOLD = TextColor.color(0xFFFFFF);

    /** Reads the submitted inputs of one page and writes them into the config. */
    private interface SaveHandler {
        void save(DialogResponseView view, Player player);
    }

    private static final ClickCallback.Options ONCE = ClickCallback.Options.builder()
            .uses(1)
            .lifetime(ClickCallback.DEFAULT_LIFETIME)
            .build();

    private final WraithGemPlugin plugin;

    public ConfigMenu(WraithGemPlugin plugin) {
        this.plugin = plugin;
    }

    public void open(Player player) {
        player.showDialog(mainMenu());
    }

    // ------------------------------------------------------------------
    // Main menu
    // ------------------------------------------------------------------

    private Dialog mainMenu() {
        FileConfiguration c = plugin.getConfig();
        List<ActionButton> buttons = List.of(
                pageButton("Left: " + GemText.name(c, GemText.Ability.PENANCE) + " & "
                                + GemText.name(c, GemText.Ability.HALO_RUSH),
                        "Cooldown, freeze time, damage, fling distance, flight speed", this::leftPage),
                pageButton("Middle: " + GemText.name(c, GemText.Ability.RECKONING),
                        "Cooldown, radius, pull, damage and the ender pearl / wind charge lock", this::middlePage),
                pageButton("Right: " + GemText.name(c, GemText.Ability.HEAVENS_DIVE),
                        "Right cooldown, launch, hitbox, damage and the height bonus, dives in a row", this::divePage),
                pageButton("Right: " + GemText.name(c, GemText.Ability.HEARTH),
                        "Campfire time, radius, healing, fire damage, break time, ground blocks", this::hearthPage),
                pageButton("Passives", "Double crit, fall immunity, permanent hearts, Hero of the Village, Weaving",
                        this::passivesPage),
                pageButton("General, HUD & particles",
                        "Soulbound, double click speed, armor, mobs, action bar, particles", this::generalPage)
        );
        ActionButton close = ActionButton.create(Component.text("Close", NamedTextColor.RED), null, 200, null);

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(Component.text("WraithGem Config", GOLD))
                        .canCloseWithEscape(true)
                        .body(List.of(DialogBody.plainMessage(Component.text(
                                "Pick a section. Pressing Save writes config.yml and applies it right away. "
                                        + "Trusted players are never affected by the gem (use /wraith trust).",
                                NamedTextColor.GRAY))))
                        .build())
                .type(DialogType.multiAction(buttons, close, 1)));
    }

    private ActionButton pageButton(String label, String tooltip, Supplier<Dialog> page) {
        return ActionButton.create(
                Component.text(label, GOLD),
                Component.text(tooltip),
                250,
                DialogAction.customClick((view, audience) -> {
                    if (audience instanceof Player player) {
                        Bukkit.getScheduler().runTask(plugin, () -> player.showDialog(page.get()));
                    }
                }, ONCE));
    }

    // ------------------------------------------------------------------
    // Pages
    // ------------------------------------------------------------------

    private Dialog leftPage() {
        FileConfiguration c = plugin.getConfig();
        String pen = GemText.Ability.PENANCE.base();
        String halo = GemText.Ability.HALO_RUSH.base();
        String pn = GemText.name(c, GemText.Ability.PENANCE);
        String hn = GemText.name(c, GemText.Ability.HALO_RUSH);

        List<DialogInput> inputs = List.of(
                slider("l_cd", "Left cooldown, shared by both (seconds)", 1, 300, 1, c.getDouble(P + "cooldowns.left", 45)),

                slider("p_freeze", pn + ": freeze time (seconds)", 1, 10, 0.5f, c.getDouble(pen + "freeze-seconds", 3)),
                slider("p_dmg", pn + ": damage per hit (hearts)", 0, 5, 0.5f, c.getDouble(pen + "damage-hearts-per-hit", 1)),
                slider("p_blocks", pn + ": blocks thrown per hit", 1, 8, 0.5f, c.getDouble(pen + "blocks-per-hit", 3)),
                slider("p_max", pn + ": most hits that count", 1, 15, 1, c.getDouble(pen + "max-hits", 8)),
                toggle("p_first", pn + ": the hit that freezes counts as hit 1", c.getBoolean(pen + "first-hit-counts", true)),

                slider("h_dur", hn + ": flight time (seconds)", 1, 15, 1, c.getDouble(halo + "duration-seconds", 5)),
                slider("h_speed", hn + ": flight speed (blocks per tick)", 0.3f, 2.0f, 0.05f, c.getDouble(halo + "speed", 0.9)),
                slider("h_dmg", hn + ": damage (hearts)", 0, 10, 0.5f, c.getDouble(halo + "damage-hearts", 3)),
                slider("h_shield", hn + ": durability a blocking shield loses", 0, 100, 5, c.getDouble(halo + "shield-durability", 25))
        );
        return page(pn + " & " + hn,
                "Penance = hit a player with the gem in your main hand. " + hn + " = hit the air twice. "
                        + "Both use the Left cooldown.",
                inputs, (view, p) -> {
                    FileConfiguration cfg = plugin.getConfig();
                    setNumber(view, cfg, "l_cd", P + "cooldowns.left", 1);
                    setNumber(view, cfg, "p_freeze", pen + "freeze-seconds", 0.5);
                    setNumber(view, cfg, "p_dmg", pen + "damage-hearts-per-hit", 0.5);
                    setNumber(view, cfg, "p_blocks", pen + "blocks-per-hit", 0.5);
                    setInt(view, cfg, "p_max", pen + "max-hits");
                    setBool(view, cfg, "p_first", pen + "first-hit-counts");
                    setNumber(view, cfg, "h_dur", halo + "duration-seconds", 1);
                    setNumber(view, cfg, "h_speed", halo + "speed", 0.05);
                    setNumber(view, cfg, "h_dmg", halo + "damage-hearts", 0.5);
                    setInt(view, cfg, "h_shield", halo + "shield-durability");
                });
    }

    private Dialog middlePage() {
        FileConfiguration c = plugin.getConfig();
        String r = GemText.Ability.RECKONING.base();
        String rn = GemText.name(c, GemText.Ability.RECKONING);

        List<DialogInput> inputs = List.of(
                slider("m_cd", "Middle cooldown (seconds)", 1, 300, 1, c.getDouble(P + "cooldowns.middle", 90)),
                slider("m_radius", rn + ": pull and explosion radius (blocks)", 4, 30, 1, c.getDouble(r + "radius", 12)),
                slider("m_dur", rn + ": longest it pulls before exploding (seconds)", 1, 30, 1,
                        c.getDouble(r + "duration-seconds", 5)),
                slider("m_pull", rn + ": pull speed", 0.1f, 1.0f, 0.05f, c.getDouble(r + "pull-speed", 0.45)),
                slider("m_dmg", rn + ": explosion damage (hearts)", 0, 20, 0.5f, c.getDouble(r + "damage-hearts", 4)),
                slider("m_min", rn + ": damage at the edge of the radius (percent)", 0, 100, 5,
                        c.getDouble(r + "min-damage-percent", 25)),
                slider("m_contact", rn + ": \"pulled all the way in\" distance (blocks)", 1, 6, 0.5f,
                        c.getDouble(r + "contact-distance", 2)),
                slider("m_lock", rn + ": ender pearl and wind charge lock (seconds)", 0, 30, 1,
                        c.getDouble(r + "lock-seconds", 5))
        );
        return page(rn,
                "Double right click with the gem in your offhand. Everyone in the radius gets their ender pearls "
                        + "and wind charges put on cooldown when it explodes, with no message.",
                inputs, (view, p) -> {
                    FileConfiguration cfg = plugin.getConfig();
                    setNumber(view, cfg, "m_cd", P + "cooldowns.middle", 1);
                    setNumber(view, cfg, "m_radius", r + "radius", 1);
                    setNumber(view, cfg, "m_dur", r + "duration-seconds", 1);
                    setNumber(view, cfg, "m_pull", r + "pull-speed", 0.05);
                    setNumber(view, cfg, "m_dmg", r + "damage-hearts", 0.5);
                    setNumber(view, cfg, "m_min", r + "min-damage-percent", 5);
                    setNumber(view, cfg, "m_contact", r + "contact-distance", 0.5);
                    setNumber(view, cfg, "m_lock", r + "lock-seconds", 1);
                });
    }

    private Dialog divePage() {
        FileConfiguration c = plugin.getConfig();
        String d = GemText.Ability.HEAVENS_DIVE.base();
        String dn = GemText.name(c, GemText.Ability.HEAVENS_DIVE);

        List<DialogInput> inputs = List.of(
                slider("r_cd", "Right cooldown, shared with the Hearth (seconds)", 1, 300, 1,
                        c.getDouble(P + "cooldowns.right", 80)),
                slider("d_dur", dn + ": flight time per dive (seconds)", 1, 15, 1, c.getDouble(d + "duration-seconds", 5)),
                slider("d_speed", dn + ": flight speed (blocks per tick)", 0.3f, 2.0f, 0.05f, c.getDouble(d + "speed", 0.9)),
                slider("d_shield", dn + ": durability a blocking shield loses", 0, 100, 5,
                        c.getDouble(d + "shield-durability", 25)),
                slider("d_max", dn + ": dives in a row", 1, 5, 1, c.getDouble(d + "max-hits", 3)),

                slider("d_launch", dn + ": launch up at the start (power)", 0.2f, 2.5f, 0.05f, c.getDouble(d + "launch-lift", 1.1)),
                slider("d_ldelay", dn + ": time rising before the first dive (seconds)", 0.1f, 3, 0.1f,
                        c.getDouble(d + "launch-delay-seconds", 0.6)),
                slider("d_lift", dn + ": launch back up after a hit (power)", 0.2f, 2.5f, 0.05f, c.getDouble(d + "relaunch-lift", 0.9)),
                slider("d_delay", dn + ": time in the air before the next dive (seconds)", 0.1f, 3, 0.1f,
                        c.getDouble(d + "relaunch-delay-seconds", 0.5)),
                slider("d_ground", dn + ": touching the ground this long ends the dive (seconds, 0 = never)", 0, 5, 0.1f,
                        c.getDouble(d + "ground-stop-seconds", 1.5)),

                slider("d_hitbox", dn + ": bigger hitbox around players, only for this power (blocks)", 0, 4, 0.25f,
                        c.getDouble(d + "hitbox-expand", 1.5)),
                slider("d_dmg", dn + ": base damage (hearts)", 0, 10, 0.5f, c.getDouble(d + "damage-hearts", 3)),
                slider("d_bonus", dn + ": extra damage for every block above the ground (hearts)", 0, 2, 0.05f,
                        c.getDouble(d + "height-bonus-hearts-per-block", 0.25)),
                slider("d_cap", dn + ": most damage one hit can do (hearts, 0 = no cap)", 0, 30, 0.5f,
                        c.getDouble(d + "damage-cap-hearts", 10)),
                textInput("d_trail", dn + ": trail color (hex, like #FFFFFF)", c.getString(d + "trail-color", "#FFFFFF"))
        );
        return page(dn,
                "Right click the air. You are thrown up, then dive the way you look. The higher you are above the ground "
                        + "when you hit, the more damage it does, up to the cap. Every hit throws you back up for another "
                        + "dive. Touching the ground for too long, missing or being blocked ends it and starts the cooldown.",
                inputs, (view, p) -> {
                    FileConfiguration cfg = plugin.getConfig();
                    setNumber(view, cfg, "r_cd", P + "cooldowns.right", 1);
                    setNumber(view, cfg, "d_dur", d + "duration-seconds", 1);
                    setNumber(view, cfg, "d_speed", d + "speed", 0.05);
                    setInt(view, cfg, "d_shield", d + "shield-durability");
                    setInt(view, cfg, "d_max", d + "max-hits");
                    setNumber(view, cfg, "d_launch", d + "launch-lift", 0.05);
                    setNumber(view, cfg, "d_ldelay", d + "launch-delay-seconds", 0.1);
                    setNumber(view, cfg, "d_lift", d + "relaunch-lift", 0.05);
                    setNumber(view, cfg, "d_delay", d + "relaunch-delay-seconds", 0.1);
                    setNumber(view, cfg, "d_ground", d + "ground-stop-seconds", 0.1);
                    setNumber(view, cfg, "d_hitbox", d + "hitbox-expand", 0.25);
                    setNumber(view, cfg, "d_dmg", d + "damage-hearts", 0.5);
                    setNumber(view, cfg, "d_bonus", d + "height-bonus-hearts-per-block", 0.05);
                    setNumber(view, cfg, "d_cap", d + "damage-cap-hearts", 0.5);
                    setHex(view, cfg, "d_trail", d + "trail-color");
                });
    }

    private Dialog hearthPage() {
        FileConfiguration c = plugin.getConfig();
        String h = GemText.Ability.HEARTH.base();
        String hn = GemText.name(c, GemText.Ability.HEARTH);

        List<DialogInput> inputs = List.of(
                slider("hr_dur", hn + ": how long the campfire stays (seconds)", 5, 120, 5, c.getDouble(h + "duration-seconds", 20)),
                slider("hr_radius", hn + ": radius (blocks)", 2, 12, 1, c.getDouble(h + "radius", 5)),
                slider("hr_heal", hn + ": healing per second for you and trusted (hearts)", 0, 10, 0.5f,
                        c.getDouble(h + "heal-hearts-per-second", 1.5)),
                slider("hr_mend", hn + ": armor mending per second (durability)", 0, 20, 1, c.getDouble(h + "mend-per-second", 4)),
                slider("hr_fire", hn + ": fire damage per second to everyone else (hearts)", 0, 10, 0.5f,
                        c.getDouble(h + "fire-damage-hearts-per-second", 1)),
                slider("hr_axe", hn + ": break time with an axe (seconds)", 0.5f, 10, 0.5f, c.getDouble(h + "break-seconds-axe", 2)),
                slider("hr_other", hn + ": break time with anything else (seconds)", 0.5f, 20, 0.5f,
                        c.getDouble(h + "break-seconds-other", 6)),
                toggle("hr_convert", "Turn the ground into magma, netherrack and basalt", c.getBoolean(h + "convert-ground", true)),
                toggle("hr_revert", "Put the ground back when the campfire is gone", c.getBoolean(h + "revert-blocks", true))
        );
        return page(hn,
                "Right click the top of a block with the gem in your main hand. You and the players you trust are healed "
                        + "inside the radius and can't be hurt by its fire or magma.",
                inputs, (view, p) -> {
                    FileConfiguration cfg = plugin.getConfig();
                    setNumber(view, cfg, "hr_dur", h + "duration-seconds", 5);
                    setNumber(view, cfg, "hr_radius", h + "radius", 1);
                    setNumber(view, cfg, "hr_heal", h + "heal-hearts-per-second", 0.5);
                    setInt(view, cfg, "hr_mend", h + "mend-per-second");
                    setNumber(view, cfg, "hr_fire", h + "fire-damage-hearts-per-second", 0.5);
                    setNumber(view, cfg, "hr_axe", h + "break-seconds-axe", 0.5);
                    setNumber(view, cfg, "hr_other", h + "break-seconds-other", 0.5);
                    setBool(view, cfg, "hr_convert", h + "convert-ground");
                    setBool(view, cfg, "hr_revert", h + "revert-blocks");
                });
    }

    private Dialog passivesPage() {
        FileConfiguration c = plugin.getConfig();
        String dc = P + "passives.double-crit.";
        String fi = P + "passives.fall-immunity.";
        String he = P + "passives.hearts.";
        String hv = P + "passives.hero-of-the-village.";
        String wv = P + "passives.weaving.";

        List<DialogInput> inputs = List.of(
                toggle("dc_on", "Double crit", c.getBoolean(dc + "enabled", true)),
                slider("dc_chance", "Double crit: chance on each hit (percent)", 0, 100, 5, c.getDouble(dc + "chance-percent", 25)),
                slider("dc_mult", "Double crit: damage multiplier", 1, 5, 0.25f, c.getDouble(dc + "multiplier", 2)),
                toggle("dc_full", "Double crit: only fully charged swings", c.getBoolean(dc + "require-full-charge", true)),
                toggle("fi_on", "Fall damage immunity", c.getBoolean(fi + "enabled", true)),
                toggle("he_on", "Permanent hearts", c.getBoolean(he + "enabled", true)),
                slider("he_hearts", "Permanent hearts: how many (10 is the normal bar)", 1, 40, 1, c.getDouble(he + "hearts", 15)),
                toggle("hv_on", "Permanent Hero of the Village", c.getBoolean(hv + "enabled", true)),
                slider("hv_level", "Hero of the Village: level", 1, 5, 1, c.getDouble(hv + "level", 1)),
                toggle("wv_on", "Infinite Weaving (cobwebs spread where you die)", c.getBoolean(wv + "enabled", true)),
                toggle("perm_hotbar", "Hearts, Hero of the Village and Weaving need the gem in the hotbar or offhand",
                        c.getBoolean(P + "passives.permanent-needs-hotbar", false))
        );
        return page("Passives",
                "Double crit and fall immunity need the gem in the hotbar or offhand. Hearts, Hero of the Village and "
                        + "Infinite Weaving work with the gem anywhere in the inventory, unless you turn on the last switch.",
                inputs, (view, p) -> {
                    FileConfiguration cfg = plugin.getConfig();
                    setBool(view, cfg, "dc_on", dc + "enabled");
                    setNumber(view, cfg, "dc_chance", dc + "chance-percent", 5);
                    setNumber(view, cfg, "dc_mult", dc + "multiplier", 0.25);
                    setBool(view, cfg, "dc_full", dc + "require-full-charge");
                    setBool(view, cfg, "fi_on", fi + "enabled");
                    setBool(view, cfg, "he_on", he + "enabled");
                    setNumber(view, cfg, "he_hearts", he + "hearts", 1);
                    setBool(view, cfg, "hv_on", hv + "enabled");
                    setInt(view, cfg, "hv_level", hv + "level");
                    setBool(view, cfg, "wv_on", wv + "enabled");
                    setBool(view, cfg, "perm_hotbar", P + "passives.permanent-needs-hotbar");
                });
    }

    private Dialog generalPage() {
        FileConfiguration c = plugin.getConfig();
        List<DialogInput> inputs = List.of(
                toggle("soulbound", "Soulbound (can't be dropped, stored or lost on death)", c.getBoolean(P + "soulbound", true)),
                slider("dc_ms", "Double click window (milliseconds)", 150, 1000, 50, c.getDouble(P + "double-click-ms", 400)),
                toggle("ignore_armor", "Ability damage ignores armor", c.getBoolean(P + "ignore-armor", true)),
                toggle("mobs", "Abilities also hit mobs", c.getBoolean(P + "affect-mobs", false)),
                toggle("hints", "Show hints like \"Hit a player\" in the tooltip", c.getBoolean(P + "show-hints", true)),
                toggle("hud_on", "Show the Ready! / Active / time action bar", c.getBoolean(P + "hud.enabled", true)),
                slider("hud_ticks", "Action bar update speed (ticks)", 2, 20, 1, c.getDouble(P + "hud.update-ticks", 4)),

                toggle("pt_pen", "Particles: " + GemText.name(c, GemText.Ability.PENANCE),
                        c.getBoolean(GemText.Ability.PENANCE.base() + "particles", true)),
                toggle("pt_halo", "Particles: " + GemText.name(c, GemText.Ability.HALO_RUSH),
                        c.getBoolean(GemText.Ability.HALO_RUSH.base() + "particles", true)),
                toggle("pt_reck", "Particles: " + GemText.name(c, GemText.Ability.RECKONING),
                        c.getBoolean(GemText.Ability.RECKONING.base() + "particles", true)),
                toggle("pt_dive", "Particles: " + GemText.name(c, GemText.Ability.HEAVENS_DIVE),
                        c.getBoolean(GemText.Ability.HEAVENS_DIVE.base() + "particles", true)),
                toggle("pt_hearth", "Particles: " + GemText.name(c, GemText.Ability.HEARTH),
                        c.getBoolean(GemText.Ability.HEARTH.base() + "particles", true)),
                slider("density", "Particle amount (1 = normal)", 0.2f, 3, 0.1f, c.getDouble(P + "particles.density", 1.0)),
                slider("psize", "Particle size (1 = normal)", 0.5f, 3, 0.1f, c.getDouble(P + "particles.size", 1.0)),
                textInput("primary", "Main particle color (hex, like #FFFFFF, white)",
                        c.getString(P + "particles.primary-color", "#FFFFFF")),
                textInput("secondary", "Second particle color (hex, like #9A9A9A)",
                        c.getString(P + "particles.secondary-color", "#9A9A9A"))
        );
        return page("General, HUD & particles",
                "Soulbound only affects gems from now on; the tooltip refreshes on a newly given gem. "
                        + "Turning particles off doesn't change what the abilities hit.",
                inputs, (view, p) -> {
                    FileConfiguration cfg = plugin.getConfig();
                    setBool(view, cfg, "soulbound", P + "soulbound");
                    setInt(view, cfg, "dc_ms", P + "double-click-ms");
                    setBool(view, cfg, "ignore_armor", P + "ignore-armor");
                    setBool(view, cfg, "mobs", P + "affect-mobs");
                    setBool(view, cfg, "hints", P + "show-hints");
                    setBool(view, cfg, "hud_on", P + "hud.enabled");
                    setInt(view, cfg, "hud_ticks", P + "hud.update-ticks");
                    setBool(view, cfg, "pt_pen", GemText.Ability.PENANCE.base() + "particles");
                    setBool(view, cfg, "pt_halo", GemText.Ability.HALO_RUSH.base() + "particles");
                    setBool(view, cfg, "pt_reck", GemText.Ability.RECKONING.base() + "particles");
                    setBool(view, cfg, "pt_dive", GemText.Ability.HEAVENS_DIVE.base() + "particles");
                    setBool(view, cfg, "pt_hearth", GemText.Ability.HEARTH.base() + "particles");
                    setNumber(view, cfg, "density", P + "particles.density", 0.1);
                    setNumber(view, cfg, "psize", P + "particles.size", 0.1);
                    setHex(view, cfg, "primary", P + "particles.primary-color");
                    setHex(view, cfg, "secondary", P + "particles.secondary-color");
                });
    }

    // ------------------------------------------------------------------
    // Page + input helpers
    // ------------------------------------------------------------------

    private Dialog page(String title, String help, List<DialogInput> inputs, SaveHandler handler) {
        ActionButton save = ActionButton.create(
                Component.text("Save", NamedTextColor.GREEN),
                Component.text("Write config.yml and apply it now"),
                120,
                DialogAction.customClick((view, audience) -> {
                    if (!(audience instanceof Player player)) {
                        return;
                    }
                    runOnMain(() -> {
                        try {
                            handler.save(view, player);
                            plugin.saveConfig();
                            plugin.reload();
                            player.sendMessage(Component.text("Saved and applied.", NamedTextColor.GREEN));
                        } catch (RuntimeException ex) {
                            player.sendMessage(Component.text("Could not save: " + ex.getMessage(), NamedTextColor.RED));
                        }
                        Bukkit.getScheduler().runTask(plugin, () -> player.showDialog(mainMenu()));
                    });
                }, ONCE));

        ActionButton back = ActionButton.create(
                Component.text("Back", NamedTextColor.GRAY),
                Component.text("Discard changes on this page"),
                120,
                DialogAction.customClick((view, audience) -> {
                    if (audience instanceof Player player) {
                        Bukkit.getScheduler().runTask(plugin, () -> player.showDialog(mainMenu()));
                    }
                }, ONCE));

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(Component.text(title, GOLD))
                        .canCloseWithEscape(true)
                        .body(List.of(DialogBody.plainMessage(Component.text(help, NamedTextColor.GRAY))))
                        .inputs(inputs)
                        .build())
                .type(DialogType.confirmation(save, back)));
    }

    private void runOnMain(Runnable r) {
        if (Bukkit.isPrimaryThread()) {
            r.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, r);
        }
    }

    private static DialogInput slider(String key, String label, float min, float max, float step, double current) {
        float initial = (float) Math.max(min, Math.min(max, current));
        return DialogInput.numberRange(key, 300, Component.text(label), "%s: %s", min, max, initial, step);
    }

    private static DialogInput toggle(String key, String label, boolean current) {
        return DialogInput.bool(key, Component.text(label), current, "true", "false");
    }

    private static DialogInput textInput(String key, String label, String current) {
        return DialogInput.text(key, 300, Component.text(label), true, current, 200, null);
    }

    private static void setNumber(DialogResponseView view, FileConfiguration cfg, String key, String path, double step) {
        Float f = view.getFloat(key);
        if (f == null) {
            return;
        }
        double v = Math.round(f / step) * step;
        cfg.set(path, Math.round(v * 1000.0) / 1000.0);
    }

    private static void setInt(DialogResponseView view, FileConfiguration cfg, String key, String path) {
        Float f = view.getFloat(key);
        if (f != null) {
            cfg.set(path, (int) Math.round(f));
        }
    }

    private static void setHex(DialogResponseView view, FileConfiguration cfg, String key, String path) {
        String t = view.getText(key);
        if (t == null) {
            return;
        }
        t = t.trim();
        if (!t.startsWith("#")) {
            t = "#" + t;
        }
        if (t.matches("#[0-9a-fA-F]{6}")) {
            cfg.set(path, t.toUpperCase());
        }
    }

    private static void setBool(DialogResponseView view, FileConfiguration cfg, String key, String path) {
        Boolean b = view.getBoolean(key);
        if (b != null) {
            cfg.set(path, b);
        }
    }
}
