package dev.wraithgem;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/** Builds and recognizes the Wraith Gem item. */
public final class ItemManager {

    private static final String TYPE = "wraith_gem";

    private final WraithGemPlugin plugin;
    private final NamespacedKey typeKey;
    private final MiniMessage mm = MiniMessage.miniMessage();

    public ItemManager(WraithGemPlugin plugin) {
        this.plugin = plugin;
        this.typeKey = new NamespacedKey(plugin, "item_type");
    }

    /** Builds a fresh Wraith Gem from config.yml. */
    public ItemStack createGem() {
        FileConfiguration c = plugin.getConfig();

        Material material = Material.ECHO_SHARD;
        Material m = Material.matchMaterial(c.getString("items.wraith_gem.material", "ECHO_SHARD"));
        if (m != null && m.isItem()) {
            material = m;
        }

        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();

        meta.displayName(mm.deserialize(c.getString("items.wraith_gem.name",
                "<!italic><#FFFFFF><bold>Wraith</bold></#FFFFFF> <gradient:#FFFFFF:#8C8C8C>Gem</gradient>")));
        meta.lore(lore());
        meta.setMaxStackSize(1);

        NamespacedKey model = NamespacedKey.fromString(
                c.getString("items.wraith_gem.item-model", "wraithgem:wraith_gem"));
        if (model != null) {
            meta.setItemModel(model);
        }
        String style = c.getString("items.wraith_gem.tooltip-style", "");
        if (style != null && !style.isEmpty()) {
            NamespacedKey styleKey = NamespacedKey.fromString(style);
            if (styleKey != null) {
                meta.setTooltipStyle(styleKey);
            }
        }

        meta.getPersistentDataContainer().set(typeKey, PersistentDataType.STRING, TYPE);
        stack.setItemMeta(meta);
        return stack;
    }

    /** True if this stack is a Wraith Gem. */
    public boolean isGem(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        String id = item.getItemMeta().getPersistentDataContainer().get(typeKey, PersistentDataType.STRING);
        return TYPE.equals(id);
    }

    // ------------------------------------------------------------------
    // Tooltip: Passives, then the Ability (middle), then the Powers (left and right)
    // ------------------------------------------------------------------

    private List<Component> lore() {
        FileConfiguration c = plugin.getConfig();
        String p = "wraith-gem.";
        List<Component> lore = new ArrayList<>();

        String tagline = c.getString("items.wraith_gem.tagline", "Unchained");
        lore.add(mm.deserialize("<!italic><white><bold>" + escape(tagline) + "</bold></white>"));
        // A line of spaces: the tooltip is as wide as its widest line, so this stops it being slim.
        int pad = Math.max(0, c.getInt("items.wraith_gem.tooltip-padding-spaces", 36));
        lore.add(pad > 0 ? Component.text(" ".repeat(pad)) : Component.empty());

        lore.add(heading(c, "passives", "Passives", "#F2F2F2"));
        lore.add(passive("Double Crit"));
        lore.add(passive("Fall Damage Immunity"));
        lore.add(passive(trim(c.getDouble(p + "passives.hearts.hearts", 15)) + " Permanent Hearts"));
        lore.add(passive("Hero of the Village"));
        lore.add(passive("Infinite Weaving"));
        lore.add(Component.empty());

        lore.add(heading(c, "ability", "Ability", "#D0D0D0"));
        lore.add(abilityLine(c, GemText.Ability.RECKONING));
        lore.add(Component.empty());

        lore.add(heading(c, "powers", "Powers", "#D0D0D0"));
        lore.add(abilityLine(c, GemText.Ability.PENANCE));
        lore.add(abilityLine(c, GemText.Ability.HALO_RUSH));
        lore.add(Component.empty());
        lore.add(abilityLine(c, GemText.Ability.HEAVENS_DIVE));
        lore.add(abilityLine(c, GemText.Ability.HEARTH));

        if (c.getBoolean(p + "soulbound", true)) {
            lore.add(Component.empty());
            lore.add(mm.deserialize("<!italic><dark_gray>Soulbound"));
        }
        return lore;
    }

    private Component heading(FileConfiguration c, String iconKey, String text, String hex) {
        String icon = c.getString("wraith-gem.icons." + iconKey, "");
        String prefix = (icon == null || icon.isEmpty()) ? "" : icon + " ";
        return mm.deserialize("<!italic>" + prefix + "<" + hex + "><bold>" + text + "</bold></" + hex + ">");
    }

    private Component passive(String text) {
        return mm.deserialize("<!italic><gray>- " + escape(text));
    }

    /** "- [icon] Name  hint". The icon sits outside the color tag so it keeps its own colors. */
    private Component abilityLine(FileConfiguration c, GemText.Ability a) {
        String name = escape(GemText.name(c, a));
        String hex = GemText.colorHex(c, a);
        String icon = c.getString("wraith-gem.icons.line-" + a.key(), "");
        String iconPart = (icon == null || icon.isEmpty()) ? "" : "<white>" + icon + "</white> ";
        String hint = c.getBoolean("wraith-gem.show-hints", true)
                ? " <dark_gray>(" + escape(a.hint()) + ")</dark_gray>" : "";
        return mm.deserialize("<!italic><gray>- </gray>" + iconPart + "<" + hex + ">" + name + "</" + hex + ">" + hint);
    }

    /** Stops config text from being read as MiniMessage tags. */
    private static String escape(String s) {
        return s.replace("<", "\\<");
    }

    /** 15.0 -> "15", 7.5 -> "7.5" */
    private static String trim(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
