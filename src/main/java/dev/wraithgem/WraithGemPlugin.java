package dev.wraithgem;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class WraithGemPlugin extends JavaPlugin {

    private final MiniMessage mm = MiniMessage.miniMessage();
    private ItemManager items;
    private TrustManager trust;
    private GemManager gem;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        this.items = new ItemManager(this);
        this.trust = new TrustManager(this);
        this.gem = new GemManager(this, trust);

        getServer().getPluginManager().registerEvents(new GemListener(this, gem), this);
        getServer().getPluginManager().registerEvents(new AbilityListener(this, gem), this);

        WraithCommand command = new WraithCommand(this);
        PluginCommand pc = getCommand("wraith");
        if (pc != null) {
            pc.setExecutor(command);
            pc.setTabCompleter(command);
        }

        // Once the server has finished starting: put back any ground a crash left changed, then start the timers.
        Bukkit.getScheduler().runTask(this, () -> {
            gem.abilities().campfire().recover();
            gem.start();
        });
    }

    @Override
    public void onDisable() {
        if (gem != null) {
            gem.shutdown();
        }
    }

    public void reload() {
        reloadConfig();
        gem.start();
    }

    public ItemManager items() {
        return items;
    }

    public TrustManager trust() {
        return trust;
    }

    public GemManager gem() {
        return gem;
    }

    /** Reads messages.<key> from config.yml and parses it as MiniMessage. */
    public Component msg(String key) {
        String raw = getConfig().getString("messages." + key, "<red>Missing message: " + key);
        return mm.deserialize(raw);
    }
}
