package ru.magmaworld.magmaitems;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;

public final class MagmaItems extends JavaPlugin {

    private NamespacedKey itemKey;
    private ItemManager itemManager;
    private BackpackManager backpackManager;
    private final Map<Block, BlockData> protectedBlocks = new HashMap<>();
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.itemKey = new NamespacedKey(this, "magma_item_id");
        this.itemManager = new ItemManager(this);
        this.backpackManager = new BackpackManager(this);

        CommandHandler cmd = new CommandHandler(this);
        if (getCommand("magmaitems") != null) {
            getCommand("magmaitems").setExecutor(cmd);
            getCommand("magmaitems").setTabCompleter(cmd);
        }

        Bukkit.getPluginManager().registerEvents(new ItemListener(this), this);
        Bukkit.getPluginManager().registerEvents(this.backpackManager, this);
    }

    @Override
    public void onDisable() {
        if (this.backpackManager != null) {
            this.backpackManager.saveAllAndClose();
        }
        for (Map.Entry<Block, BlockData> entry : new HashMap<>(protectedBlocks).entrySet()) {
            entry.getKey().setBlockData(entry.getValue());
        }
        protectedBlocks.clear();
    }

    public Component format(String text) {
        return miniMessage.deserialize(text);
    }

    public NamespacedKey getItemKey() {
        return itemKey;
    }

    public ItemManager getItemManager() {
        return itemManager;
    }

    public BackpackManager getBackpackManager() {
        return backpackManager;
    }

    public Map<Block, BlockData> getProtectedBlocks() {
        return protectedBlocks;
    }
}
