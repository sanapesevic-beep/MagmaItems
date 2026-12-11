package ru.magmaworld.magmaitems;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class ItemManager {

    private final MagmaItems plugin;

    public ItemManager(MagmaItems plugin) {
        this.plugin = plugin;
    }

    public Set<String> getItemIds() {
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("items");
        return sec != null ? sec.getKeys(false) : Collections.emptySet();
    }

    public ItemStack createItem(String id, int amount) {
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("items." + id);
        if (sec == null) return null;

        Material mat = Material.matchMaterial(sec.getString("material", "STONE"));
        if (mat == null) mat = Material.STONE;

        ItemStack item = new ItemStack(mat, amount);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        String name = sec.getString("name", id);
        meta.displayName(plugin.format(name).decoration(TextDecoration.ITALIC, false));

        List<Component> lore = new ArrayList<>();
        for (String line : sec.getStringList("lore")) {
            lore.add(plugin.format(line).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lore);

        if (sec.getBoolean("glow", false)) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }

        meta.getPersistentDataContainer().set(plugin.getItemKey(), PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    public String getItemId(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(plugin.getItemKey(), PersistentDataType.STRING);
    }
}
