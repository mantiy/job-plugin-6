package ir.erfan.jobs;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Admin editor for the item rewards of the battle pass (/job passedit).
 * Items are stored with all their data (name, enchants, lore) in passrewards.yml.
 */
public class PassEditor implements Listener {

    private static final int LEVEL_SIZE = 36;   // 27 item slots + a control row

    private final JobsPlugin plugin;
    private final File file;
    private final NamespacedKey actionKey;
    private YamlConfiguration store;

    /** Holder of the overview menu (list of levels). */
    private static class Overview implements InventoryHolder {
        final String track;
        final int page;
        Inventory inv;

        Overview(String track, int page) {
            this.track = track;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    /** Holder of the single level editor. */
    private static class LevelEditor implements InventoryHolder {
        final String track;
        final int level;
        Inventory inv;

        LevelEditor(String track, int level) {
            this.track = track;
            this.level = level;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public PassEditor(JobsPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "passrewards.yml");
        this.actionKey = new NamespacedKey(plugin, "passedit_action");
        this.store = YamlConfiguration.loadConfiguration(file);
    }

    // ------------------------------------------------------------------
    // Data
    // ------------------------------------------------------------------
    public List<ItemStack> items(String track, int level) {
        List<ItemStack> out = new ArrayList<>();
        List<?> raw = store.getList(track + "." + level);
        if (raw == null) return out;
        for (Object o : raw) {
            if (o instanceof ItemStack it && it.getType() != Material.AIR) out.add(it.clone());
        }
        return out;
    }

    private void setItems(String track, int level, List<ItemStack> items) {
        store.set(track + "." + level, items.isEmpty() ? null : items);
        try {
            plugin.getDataFolder().mkdirs();
            store.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not save passrewards.yml: " + ex.getMessage());
        }
    }

    public static String pretty(Material m) {
        StringBuilder sb = new StringBuilder();
        for (String w : m.name().split("_")) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    /** "Diamond x5, Golden Apple x3" */
    public String describe(List<ItemStack> items) {
        List<String> parts = new ArrayList<>();
        for (ItemStack it : items) parts.add(pretty(it.getType()) + " x" + it.getAmount());
        return String.join(", ", parts);
    }

    // ------------------------------------------------------------------
    // Menus
    // ------------------------------------------------------------------
    private ItemStack button(Material m, String name, TextColor color, List<Component> lore, String action) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(JobsPlugin.plain(name).color(color).decoration(TextDecoration.BOLD, true));
        if (!lore.isEmpty()) meta.lore(lore);
        if (action != null) meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, action);
        it.setItemMeta(meta);
        return it;
    }

    private void fillAll(Inventory inv) {
        ItemStack f = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta m = f.getItemMeta();
        m.displayName(JobsPlugin.plain(" "));
        f.setItemMeta(m);
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, f);
    }

    private static Component gray(String s) {
        return JobsPlugin.plain(s).color(NamedTextColor.GRAY);
    }

    public void openOverview(Player p, String track, int page) {
        int max = plugin.getConfig().getInt("battle-pass.max-level", 50);
        int pages = Math.max(1, (max + 44) / 45);
        page = Math.max(0, Math.min(page, pages - 1));
        boolean premium = track.equals("premium");

        Overview h = new Overview(track, page);
        Inventory inv = Bukkit.createInventory(h, 54, JobsPlugin.plain("Pass Editor - " + (premium ? "PREMIUM" : "FREE")
                + " (" + (page + 1) + "/" + pages + ")").color(premium ? NamedTextColor.GOLD : NamedTextColor.GREEN)
                .decoration(TextDecoration.BOLD, true));
        h.inv = inv;
        fillAll(inv);
        for (int i = 0; i < 45; i++) {
            int level = page * 45 + i + 1;
            if (level > max) {
                break;
            }
            List<ItemStack> items = items(track, level);
            List<Component> lore = new ArrayList<>();
            if (items.isEmpty()) {
                lore.add(gray("No item rewards"));
            } else {
                for (ItemStack it : items) lore.add(gray("- " + pretty(it.getType()) + " x" + it.getAmount()));
            }
            lore.add(Component.space());
            lore.add(JobsPlugin.plain("Click to edit").color(NamedTextColor.YELLOW));
            ItemStack b = button(items.isEmpty() ? Material.PAPER : Material.CHEST, "Level " + level,
                    items.isEmpty() ? NamedTextColor.GRAY : NamedTextColor.GOLD, lore, "LEVEL:" + level);
            b.setAmount(Math.min(64, level));
            inv.setItem(i, b);
        }
        if (page > 0) inv.setItem(45, button(Material.ARROW, "Previous page", NamedTextColor.YELLOW, List.of(), "PAGE:" + (page - 1)));
        if (page < pages - 1) inv.setItem(53, button(Material.ARROW, "Next page", NamedTextColor.YELLOW, List.of(), "PAGE:" + (page + 1)));
        inv.setItem(49, button(premium ? Material.EMERALD : Material.GOLD_INGOT,
                premium ? "Switch to FREE track" : "Switch to PREMIUM track", NamedTextColor.AQUA,
                List.of(gray("Click to switch track")), "TRACK:" + (premium ? "free" : "premium")));
        inv.setItem(47, button(Material.BOOK, "Info", NamedTextColor.GOLD,
                List.of(gray("Click a level to put item rewards in it."),
                        gray("Money and commands are set in config.yml.")), null));
        p.openInventory(inv);
    }

    private void openLevel(Player p, String track, int level) {
        LevelEditor h = new LevelEditor(track, level);
        Inventory inv = Bukkit.createInventory(h, LEVEL_SIZE, JobsPlugin.plain("Level " + level + " - "
                + (track.equals("premium") ? "Premium" : "Free")).color(NamedTextColor.GOLD)
                .decoration(TextDecoration.BOLD, true));
        h.inv = inv;
        List<ItemStack> items = items(track, level);
        for (int i = 0; i < items.size() && i < 27; i++) inv.setItem(i, items.get(i));
        for (int i = 27; i < LEVEL_SIZE; i++) {
            ItemStack f = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
            ItemMeta m = f.getItemMeta();
            m.displayName(JobsPlugin.plain(" "));
            f.setItemMeta(m);
            inv.setItem(i, f);
        }
        inv.setItem(31, button(Material.ARROW, "Save and go back", NamedTextColor.YELLOW,
                List.of(gray("Put the reward items in the top 27 slots."), gray("They are saved when you close this menu.")),
                "BACK"));
        p.openInventory(inv);
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------
    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top.getHolder() instanceof Overview o) {
            e.setCancelled(true);
            if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != top) return;
            String a = actionOf(e.getCurrentItem());
            if (a == null) return;
            if (a.startsWith("LEVEL:")) openLevel(p, o.track, Integer.parseInt(a.substring(6)));
            else if (a.startsWith("PAGE:")) openOverview(p, o.track, Integer.parseInt(a.substring(5)));
            else if (a.startsWith("TRACK:")) openOverview(p, a.substring(6), 0);
        } else if (top.getHolder() instanceof LevelEditor le) {
            // the control row (slots 27-35) is locked, the 27 item slots are free
            boolean inControlRow = e.getRawSlot() >= 27 && e.getRawSlot() < LEVEL_SIZE;
            if (inControlRow) e.setCancelled(true);
            if (e.getClick().isKeyboardClick() && e.getHotbarButton() >= 0 && inControlRow) e.setCancelled(true);
            if (inControlRow && e.getWhoClicked() instanceof Player p && "BACK".equals(actionOf(e.getCurrentItem()))) {
                Bukkit.getScheduler().runTask(plugin, () -> openOverview(p, le.track, (le.level - 1) / 45));
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (h instanceof Overview) {
            e.setCancelled(true);
        } else if (h instanceof LevelEditor) {
            for (int slot : e.getRawSlots()) {
                if (slot >= 27 && slot < LEVEL_SIZE) {
                    e.setCancelled(true);
                    return;
                }
            }
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof LevelEditor le)) return;
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < 27; i++) {
            ItemStack it = e.getInventory().getItem(i);
            if (it != null && it.getType() != Material.AIR) items.add(it);
        }
        setItems(le.track, le.level, items);
        if (e.getPlayer() instanceof Player p) {
            plugin.msg(p, "Saved " + items.size() + " reward item(s) for level " + le.level + " ("
                    + le.track + ").", NamedTextColor.GREEN);
        }
    }

    private String actionOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(actionKey, PersistentDataType.STRING);
    }
}
