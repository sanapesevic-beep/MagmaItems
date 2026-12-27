package ru.magmaworld.magmaitems;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class BackpackManager implements Listener {

    private final MagmaItems plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    private final NamespacedKey tierKey;
    private final NamespacedKey uuidKey;

    private final File storageFolder;
    private final Map<UUID, Session> activeSessions = new HashMap<>();
    private final Set<UUID> lockedBackpacks = new HashSet<>();

    public BackpackManager(MagmaItems plugin) {
        this.plugin = plugin;
        this.tierKey = new NamespacedKey(plugin, "backpack_tier");
        this.uuidKey = new NamespacedKey(plugin, "backpack_uuid");
        this.storageFolder = new File(plugin.getDataFolder(), "backpacks");
        if (!storageFolder.exists()) {
            storageFolder.mkdirs();
        }
    }

    public enum Tier {
        MAGMA("magma", 18, "<gradient:#9D00FF:#C800FF>Магмовый рюкзак</gradient>"),
        CRYSTAL("crystal", 27, "<gradient:#C800FF:#E100FF>Кристальный рюкзак</gradient>"),
        ABYSS("abyss", 54, "<gradient:#9D00FF:#E100FF>Бездонный рюкзак</gradient>");

        public final String id;
        public final int size;
        public final String titleMini;

        Tier(String id, int size, String titleMini) {
            this.id = id;
            this.size = size;
            this.titleMini = titleMini;
        }

        public static Tier fromId(String id) {
            if (id == null) return null;
            return switch (id.toLowerCase(Locale.ROOT)) {
                case "magma", "1", "tier1" -> MAGMA;
                case "crystal", "2", "tier2" -> CRYSTAL;
                case "abyss", "3", "tier3" -> ABYSS;
                default -> null;
            };
        }
    }

    private record Session(int heldSlot, UUID backpackUuid, Tier tier) {}

    public ItemStack createBackpack(Tier tier) {
        ItemStack item = new ItemStack(Material.BUNDLE);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        Component name = miniMessage.deserialize(tier.titleMini)
                .decoration(TextDecoration.ITALIC, false);
        meta.displayName(name);

        List<Component> lore = List.of(
                miniMessage.deserialize("<gray>Уровень: <white>" + tier.size + " слотов").decoration(TextDecoration.ITALIC, false),
                miniMessage.deserialize("<color:#C800FF>ПКМ</color><gray> — открыть рюкзак").decoration(TextDecoration.ITALIC, false),
                miniMessage.deserialize("<dark_gray>Вложенные рюкзаки и шалкеры запрещены").decoration(TextDecoration.ITALIC, false)
        );
        meta.lore(lore);

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(tierKey, PersistentDataType.STRING, tier.id);
        pdc.set(uuidKey, PersistentDataType.STRING, UUID.randomUUID().toString());

        item.setItemMeta(meta);
        return item;
    }

    public boolean isBackpack(ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(tierKey, PersistentDataType.STRING);
    }

    private Tier getTier(ItemStack item) {
        if (!isBackpack(item)) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(tierKey, PersistentDataType.STRING);
        return Tier.fromId(id);
    }

    private UUID getOrAssignUuid(Player player, int slot, ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String raw = pdc.get(uuidKey, PersistentDataType.STRING);
        if (raw != null) {
            try {
                return UUID.fromString(raw);
            } catch (IllegalArgumentException ignored) {
            }
        }
        UUID generated = UUID.randomUUID();
        pdc.set(uuidKey, PersistentDataType.STRING, generated.toString());
        item.setItemMeta(meta);
        player.getInventory().setItem(slot, item);
        return generated;
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        int slot = player.getInventory().getHeldItemSlot();
        ItemStack item = player.getInventory().getItem(slot);
        if (!isBackpack(item)) return;

        event.setCancelled(true);

        if (activeSessions.containsKey(player.getUniqueId())) return;

        Tier tier = getTier(item);
        if (tier == null) return;

        UUID backpackUuid = getOrAssignUuid(player, slot, item);
        if (lockedBackpacks.contains(backpackUuid)) {
            player.sendMessage(miniMessage.deserialize("<red>Этот рюкзак уже открыт."));
            return;
        }

        Inventory inv = Bukkit.createInventory(null, tier.size,
                miniMessage.deserialize(tier.titleMini).decoration(TextDecoration.ITALIC, false));
        loadContents(backpackUuid, inv);

        lockedBackpacks.add(backpackUuid);
        activeSessions.put(player.getUniqueId(), new Session(slot, backpackUuid, tier));

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.ITEM_BUNDLE_INSERT, 0.9f, 1.0f);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Session session = activeSessions.get(player.getUniqueId());
        if (session == null) return;

        if (event.getClickedInventory() == player.getInventory() && event.getSlot() == session.heldSlot()) {
            event.setCancelled(true);
            return;
        }
        if (event.getHotbarButton() == session.heldSlot()) {
            event.setCancelled(true);
            return;
        }

        ItemStack cursor = event.getCursor();
        ItemStack current = event.getCurrentItem();
        Inventory top = event.getView().getTopInventory();

        if (event.getClickedInventory() == top && isForbiddenInside(cursor)) {
            event.setCancelled(true);
        } else if (event.isShiftClick() && event.getClickedInventory() == player.getInventory() && isForbiddenInside(current)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        Session session = activeSessions.get(event.getPlayer().getUniqueId());
        if (session != null && isBackpack(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Session session = activeSessions.remove(player.getUniqueId());
        if (session == null) return;

        try {
            saveContents(session.backpackUuid(), event.getInventory());
        } finally {
            lockedBackpacks.remove(session.backpackUuid());
        }

        player.playSound(player.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, 0.9f, 1.0f);
    }

    public void saveAllAndClose() {
        for (Map.Entry<UUID, Session> entry : Map.copyOf(activeSessions).entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            Session session = entry.getValue();
            if (player != null) {
                saveContents(session.backpackUuid(), player.getOpenInventory().getTopInventory());
                player.closeInventory();
            }
            lockedBackpacks.remove(session.backpackUuid());
        }
        activeSessions.clear();
    }

    private boolean isForbiddenInside(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return false;
        return isBackpack(item) || item.getType().name().endsWith("SHULKER_BOX");
    }

    private File fileFor(UUID uuid) {
        return new File(storageFolder, uuid + ".yml");
    }

    private void loadContents(UUID uuid, Inventory inv) {
        File file = fileFor(uuid);
        if (!file.exists()) return;

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack stack = cfg.getItemStack("slots." + i);
            if (stack != null) {
                inv.setItem(i, stack);
            }
        }
    }

    private void saveContents(UUID uuid, Inventory inv) {
        YamlConfiguration cfg = new YamlConfiguration();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack != null && stack.getType() != Material.AIR) {
                cfg.set("slots." + i, stack);
            }
        }
        try {
            cfg.save(fileFor(uuid));
        } catch (IOException e) {
            plugin.getLogger().warning("Не удалось сохранить рюкзак " + uuid + ": " + e.getMessage());
        }
    }
}
