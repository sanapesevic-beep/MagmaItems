package ru.magmaworld.magmaitems;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

public class CommandHandler implements CommandExecutor, TabCompleter {

    private final MagmaItems plugin;

    public CommandHandler(MagmaItems plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        String prefix = plugin.getConfig().getString("messages.prefix", "");
        if (!sender.hasPermission("magmaitems.admin")) {
            sender.sendMessage(plugin.format(prefix + plugin.getConfig().getString("messages.no-permission", "")));
            return true;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            plugin.reloadConfig();
            sender.sendMessage(plugin.format(prefix + plugin.getConfig().getString("messages.reloaded", "")));
            return true;
        }

        if (args.length >= 3 && args[0].equalsIgnoreCase("give")) {
            Player target = Bukkit.getPlayer(args[1]);
            if (target == null) {
                sender.sendMessage(plugin.format(prefix + "<red>Игрок не найден!"));
                return true;
            }
            String id = args[2].toLowerCase();
            int amount = 1;
            if (args.length >= 4) {
                try {
                    amount = Math.max(1, Integer.parseInt(args[3]));
                } catch (NumberFormatException ignored) {}
            }

            BackpackManager backpackManager = plugin.getBackpackManager();
            BackpackManager.Tier tier = backpackManager != null ? BackpackManager.Tier.fromId(id) : null;

            if (tier != null) {
                for (int i = 0; i < amount; i++) {
                    ItemStack backpack = backpackManager.createBackpack(tier);
                    target.getInventory().addItem(backpack);
                }
                String msg = plugin.getConfig().getString("messages.given", "")
                        .replace("%amount%", String.valueOf(amount))
                        .replace("%item%", "backpack_" + tier.id)
                        .replace("%player%", target.getName());
                sender.sendMessage(plugin.format(prefix + msg));
                return true;
            }

            ItemStack item = plugin.getItemManager().createItem(id, amount);
            if (item == null) {
                sender.sendMessage(plugin.format(prefix + "<red>Предмет не найден!"));
                return true;
            }

            target.getInventory().addItem(item);
            String msg = plugin.getConfig().getString("messages.given", "")
                    .replace("%amount%", String.valueOf(amount))
                    .replace("%item%", id)
                    .replace("%player%", target.getName());
            sender.sendMessage(plugin.format(prefix + msg));
            return true;
        }

        sender.sendMessage(plugin.format(prefix + "<gray>Использование: <yellow>/mi give <игрок> <предмет|backpack_magma|backpack_crystal|backpack_abyss> [кол-во] <gray>| <yellow>/mi reload"));
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        List<String> list = new ArrayList<>();
        if (!sender.hasPermission("magmaitems.admin")) return list;

        if (args.length == 1) {
            list.add("give");
            list.add("reload");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            for (Player p : Bukkit.getOnlinePlayers()) list.add(p.getName());
        } else if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
            list.addAll(plugin.getItemManager().getItemIds());
            list.add("backpack_magma");
            list.add("backpack_crystal");
            list.add("backpack_abyss");
        } else if (args.length == 4 && args[0].equalsIgnoreCase("give")) {
            list.addAll(List.of("1", "4", "16", "64"));
        }
        return list;
    }
}
