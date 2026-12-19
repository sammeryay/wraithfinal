package dev.wraithgem;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Each gem holder has their own trusted list. The gem's abilities never affect those players
 * (and the Sanctified Hearth heals them). Anyone who is not on the list is a normal target.
 */
public final class TrustManager {

    private final WraithGemPlugin plugin;
    private final File file;
    private final YamlConfiguration data;

    public TrustManager(WraithGemPlugin plugin) {
        this.plugin = plugin;
        plugin.getDataFolder().mkdirs();
        this.file = new File(plugin.getDataFolder(), "trusted.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    private String path(UUID owner) {
        return "trusted." + owner;
    }

    public boolean isTrusted(UUID owner, UUID target) {
        return data.getStringList(path(owner)).contains(target.toString());
    }

    /** @return true if the player was newly added. */
    public boolean add(UUID owner, UUID target) {
        List<String> list = new ArrayList<>(data.getStringList(path(owner)));
        if (list.contains(target.toString())) {
            return false;
        }
        list.add(target.toString());
        data.set(path(owner), list);
        save();
        return true;
    }

    /** @return true if the player was on the list. */
    public boolean remove(UUID owner, UUID target) {
        List<String> list = new ArrayList<>(data.getStringList(path(owner)));
        if (!list.remove(target.toString())) {
            return false;
        }
        data.set(path(owner), list.isEmpty() ? null : list);
        save();
        return true;
    }

    public List<UUID> list(UUID owner) {
        List<UUID> out = new ArrayList<>();
        for (String s : data.getStringList(path(owner))) {
            try {
                out.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
                // skip a corrupted entry
            }
        }
        return out;
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save trusted.yml: " + e.getMessage());
        }
    }
}
