package ir.erfan.jobs;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;

/** Craft restrictions (see "craft-restrictions" in config.yml). */
public class CraftListener implements Listener {

    private static final List<String> TIERS =
            List.of("WOODEN", "GOLDEN", "STONE", "COPPER", "IRON", "DIAMOND", "NETHERITE");

    private final JobsPlugin plugin;

    public CraftListener(JobsPlugin plugin) {
        this.plugin = plugin;
    }

    /** Returns null if allowed, otherwise the message to show. */
    private String denyReason(HumanEntity who, ItemStack result) {
        if (result == null || result.getType() == Material.AIR) return null;
        if (who instanceof Player p && p.hasPermission("jobs.craft.bypass")) return null;
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("craft-restrictions");
        if (c == null || !c.getBoolean("enabled", true)) return null;

        String type = result.getType().name();
        String job = who instanceof Player p ? plugin.data(p.getUniqueId()).job : null;
        String msg = c.getString("message", "You can't craft this item.");

        // 1) job-only items
        ConfigurationSection only = c.getConfigurationSection("job-only");
        if (only != null && only.getBoolean("enabled", true)) {
            String owner = only.getString("items." + type);
            if (owner != null) {
                return owner.equalsIgnoreCase(job) ? null : msg;
            }
        }

        // 2) tool tier limit
        ConfigurationSection tier = c.getConfigurationSection("tier-limit");
        if (tier != null && tier.getBoolean("enabled", true)) {
            int max = TIERS.indexOf(tier.getString("max-tier", "IRON").toUpperCase(Locale.ROOT));
            for (String tool : tier.getStringList("tools")) {
                String suffix = "_" + tool.toUpperCase(Locale.ROOT);
                if (!type.endsWith(suffix)) continue;
                int idx = TIERS.indexOf(type.substring(0, type.length() - suffix.length()));
                if (idx > max && max >= 0) return msg;
            }
        }
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepare(PrepareItemCraftEvent e) {
        if (e.getRecipe() == null) return;
        if (denyReason(e.getView().getPlayer(), e.getInventory().getResult()) != null) {
            e.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent e) {
        String why = denyReason(e.getWhoClicked(), e.getCurrentItem());
        if (why == null) return;
        e.setCancelled(true);
        if (e.getWhoClicked() instanceof Player p) plugin.msg(p, why, NamedTextColor.RED);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onSmith(PrepareSmithingEvent e) {
        if (denyReason(e.getView().getPlayer(), e.getResult()) != null) e.setResult(null);
    }
}
