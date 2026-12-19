package dev.wraithgem;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;

/**
 * Starts the riptide "spin attack" animation on a player without needing a trident.
 * Paper has no API for this, so it calls the server's own startAutoSpinAttack through reflection.
 * If that fails on some version, the flight abilities still work, just without the spinning animation.
 */
final class RiptideSpin {

    private static boolean failed;
    private static boolean warned;
    private static Method getHandle;
    private static Method spin;
    private static Method asNmsCopy;

    private RiptideSpin() { }

    static boolean available() {
        return !failed;
    }

    /** Spin for this many ticks (use 1 to end a spin early). */
    static void start(Player player, int ticks) {
        if (failed) {
            return;
        }
        try {
            if (getHandle == null) {
                getHandle = player.getClass().getMethod("getHandle");
            }
            Object handle = getHandle.invoke(player);
            if (spin == null) {
                for (Method m : handle.getClass().getMethods()) {
                    if (m.getName().equals("startAutoSpinAttack")
                            && (spin == null || m.getParameterCount() > spin.getParameterCount())) {
                        spin = m;
                    }
                }
                if (spin == null) {
                    throw new NoSuchMethodException("startAutoSpinAttack");
                }
            }
            Class<?>[] types = spin.getParameterTypes();
            Object[] args = new Object[types.length];
            for (int i = 0; i < types.length; i++) {
                if (types[i] == int.class) {
                    args[i] = ticks;
                } else if (types[i] == float.class) {
                    args[i] = 0f;      // the spin itself deals no damage, the gem does it
                } else if (types[i] == double.class) {
                    args[i] = 0.0;
                } else {
                    args[i] = nmsTrident();
                }
            }
            spin.invoke(handle, args);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed = true;
            if (!warned) {
                warned = true;
                org.bukkit.Bukkit.getLogger().warning("[WraithGem] The riptide spin animation is not available on this "
                        + "server version (" + e + "). Flights still work, without the spinning.");
            }
        }
    }

    static void stop(Player player) {
        start(player, 1);
    }

    private static Object nmsTrident() throws ReflectiveOperationException {
        if (asNmsCopy == null) {
            Class<?> craft = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack");
            asNmsCopy = craft.getMethod("asNMSCopy", ItemStack.class);
        }
        return asNmsCopy.invoke(null, new ItemStack(Material.TRIDENT));
    }
}
