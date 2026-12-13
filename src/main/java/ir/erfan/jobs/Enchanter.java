package ir.erfan.jobs;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;

import java.time.LocalDate;
import java.util.List;

/**
 * Enchanter job: crafts enchanted books above the vanilla max level (up to 10).
 * Used by the Enchanter's Tome menu (right click) and by /job enchant.
 */
public class Enchanter {

    private final JobsPlugin plugin;

    public Enchanter(JobsPlugin plugin) {
        this.plugin = plugin;
    }

    /** The "enchant-books" section of the player's job, or null if the job can't craft books. */
    public ConfigurationSection section(PlayerData d) {
        ConfigurationSection s = d.job == null ? null : plugin.job(d.job).getConfigurationSection("enchant-books");
        return s != null && s.getBoolean("enabled", true) ? s : null;
    }

    /** Highest book level this player can craft right now. */
    public int cap(PlayerData d, ConfigurationSection s) {
        return Math.max(0, Math.min(s.getInt("max-level", 10), d.itemLevel + s.getInt("level-bonus", 0)));
    }

    public boolean blacklisted(ConfigurationSection s, String name) {
        for (String b : s.getStringList("blacklist")) {
            if (b.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    public double price(ConfigurationSection s, int lvl) {
        return s.getDouble("price-per-level", 200.0) * lvl;
    }

    public int levelCost(ConfigurationSection s, int lvl) {
        return s.getInt("xp-levels-per-level", 2) * lvl;
    }

    /** /job enchant <enchantment> <level> (the menu is easier, but the command still works). */
    public void handle(Player p, String[] a) {
        PlayerData d = plugin.data(p.getUniqueId());
        ConfigurationSection s = section(d);
        if (s == null) {
            plugin.msg(p, "Only Enchanters can craft enchanted books.", NamedTextColor.RED);
            return;
        }
        if (a.length < 3) {
            plugin.menus().openEnchantList(p, 0);
            return;
        }
        try {
            craft(p, a[1].toLowerCase(), Integer.parseInt(a[2]));
        } catch (NumberFormatException ex) {
            plugin.msg(p, "The level must be a number.", NamedTextColor.RED);
        }
    }

    /** Crafts one book. Returns true on success. */
    public boolean craft(Player p, String name, int lvl) {
        PlayerData d = plugin.data(p.getUniqueId());
        ConfigurationSection s = section(d);
        if (s == null) {
            plugin.msg(p, "Only Enchanters can craft enchanted books.", NamedTextColor.RED);
            return false;
        }
        Enchantment ench = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(name));
        if (ench == null || blacklisted(s, name)) {
            plugin.msg(p, "This enchantment is not available.", NamedTextColor.RED);
            return false;
        }
        int cap = cap(d, s);
        if (lvl < 1 || lvl > cap) {
            plugin.msg(p, "You can craft levels 1 to " + cap + ". Upgrade your item and age to unlock more.", NamedTextColor.RED);
            return false;
        }

        String today = LocalDate.now().toString();
        if (!today.equals(d.enchantDay)) {
            d.enchantDay = today;
            d.enchantCount = 0;
        }
        int limit = s.getInt("daily-limit", 20);
        if (limit > 0 && d.enchantCount >= limit) {
            plugin.msg(p, "You reached today's limit of " + limit + " books.", NamedTextColor.RED);
            return false;
        }
        if (p.getInventory().firstEmpty() == -1) {
            plugin.msg(p, "Your inventory is full.", NamedTextColor.RED);
            return false;
        }

        double price = price(s, lvl);
        int levels = levelCost(s, lvl);
        if (p.getLevel() < levels) {
            plugin.msg(p, "You need " + levels + " XP levels for this book.", NamedTextColor.RED);
            return false;
        }
        if (!plugin.charge(p, price)) return false;
        p.giveExpLevels(-levels);

        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        EnchantmentStorageMeta meta = (EnchantmentStorageMeta) book.getItemMeta();
        meta.addStoredEnchant(ench, lvl, true);
        TextColor c = plugin.jobColor(d.job);
        meta.lore(List.of(JobsPlugin.plain("Crafted by " + p.getName()).color(c)));
        book.setItemMeta(meta);
        p.getInventory().addItem(book);

        d.enchantCount++;
        plugin.addXp(p, s.getInt("xp-per-level", 5) * lvl);
        p.sendMessage(Component.text("Crafted: ", NamedTextColor.GRAY)
                .append(Component.text(name + " " + lvl, NamedTextColor.LIGHT_PURPLE))
                .append(Component.text("  (-" + price + " $, -" + levels + " XP levels)", NamedTextColor.DARK_GRAY)));
        return true;
    }
}
