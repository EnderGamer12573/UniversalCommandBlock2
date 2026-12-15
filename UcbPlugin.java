package dev.ucb;

import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class UcbPlugin extends JavaPlugin implements Listener, TabExecutor {

    /**
     * The block the Universal Command Block looks like. It has to be a block that has
     * block data (a "tile entity") so we can mark it, and it has to be breakable in survival.
     * (Real command blocks can't be broken by non-operators, so we don't use those.)
     */
    private static final Material BASE_MATERIAL = Material.CRAFTER;

    private static final Key RUN_KEY = Key.key("ucb:run");

    private NamespacedKey markerKey;
    private NamespacedKey lastKey;

    /** Which block each player has open, so a menu can only run if they really opened the block. */
    private final Map<UUID, Location> openBlocks = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        markerKey = new NamespacedKey(this, "ucb_block");
        lastKey = new NamespacedKey(this, "ucb_last_command");
        getServer().getPluginManager().registerEvents(this, this);
        var cmd = getCommand("ucb");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
    }

    // ------------------------------------------------------------------
    // The item and the placed block
    // ------------------------------------------------------------------

    private ItemStack createItem() {
        ItemStack item = new ItemStack(BASE_MATERIAL);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Universal Command Block", NamedTextColor.LIGHT_PURPLE)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("Place it, then right-click it to", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("type and run any command.", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(markerKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isUcbItem(ItemStack item) {
        if (item == null || item.getType() != BASE_MATERIAL || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(markerKey, PersistentDataType.BYTE);
    }

    private boolean isUcbBlock(Block block) {
        if (block.getType() != BASE_MATERIAL) return false;
        BlockState state = block.getState();
        if (!(state instanceof TileState tile)) return false;
        return tile.getPersistentDataContainer().has(markerKey, PersistentDataType.BYTE);
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent event) {
        if (!isUcbItem(event.getItemInHand())) return;
        BlockState state = event.getBlockPlaced().getState();
        if (state instanceof TileState tile) {
            tile.getPersistentDataContainer().set(markerKey, PersistentDataType.BYTE, (byte) 1);
            tile.update();
        }
    }

    @EventHandler
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!isUcbBlock(block)) return;
        event.setDropItems(false);
        if (event.getPlayer().getGameMode() != GameMode.CREATIVE) {
            block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), createItem());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        openBlocks.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------
    // Right-click: open the menu
    // ------------------------------------------------------------------

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return;
        Block block = event.getClickedBlock();
        if (block == null || !isUcbBlock(block)) return;

        Player player = event.getPlayer();

        // Sneaking while holding a block lets people build against it as normal
        if (player.isSneaking() && player.getInventory().getItemInMainHand().getType().isBlock()) return;

        event.setCancelled(true);

        if (!player.hasPermission("ucb.use")) {
            player.sendMessage(Component.text("You aren't allowed to use this block.", NamedTextColor.RED));
            return;
        }

        String last = "";
        if (block.getState() instanceof TileState tile) {
            String stored = tile.getPersistentDataContainer().get(lastKey, PersistentDataType.STRING);
            if (stored != null) last = stored;
        }

        openBlocks.put(player.getUniqueId(), block.getLocation());
        player.showDialog(buildDialog(last));
    }

    private Dialog buildDialog(String initial) {
        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(Component.text("Universal Command Block", NamedTextColor.LIGHT_PURPLE))
                        .body(List.of(
                                DialogBody.plainMessage(Component.text(
                                        "Type any command (the / is optional) and press Run."))))
                        .inputs(List.of(
                                DialogInput.text("cmd", Component.text("Command"))
                                        .width(400)
                                        .maxLength(500)
                                        .initial(initial)
                                        .build()))
                        .build())
                .type(DialogType.confirmation(
                        ActionButton.create(
                                Component.text("Run", NamedTextColor.GREEN),
                                Component.text("Run this command"),
                                100,
                                DialogAction.customClick(RUN_KEY, null)),
                        ActionButton.create(
                                Component.text("Cancel", NamedTextColor.RED),
                                Component.text("Close without running anything"),
                                100,
                                null))));
    }

    // ------------------------------------------------------------------
    // Run button: run the command
    // ------------------------------------------------------------------

    @EventHandler
    public void onSubmit(PlayerCustomClickEvent event) {
        if (!event.getIdentifier().equals(RUN_KEY)) return;
        if (!(event.getCommonConnection() instanceof PlayerGameConnection connection)) return;

        DialogResponseView view = event.getDialogResponseView();
        if (view == null) return;
        String text = view.getText("cmd");
        if (text == null) return;

        String typed = text.trim();
        while (typed.startsWith("/")) typed = typed.substring(1);
        if (typed.isEmpty()) return;

        final String command = typed;
        final Player player = connection.getPlayer();
        // always run on the main server thread
        Bukkit.getScheduler().runTask(this, () -> run(player, command));
    }

    private void run(Player player, String command) {
        if (!player.hasPermission("ucb.use")) return;

        // The player must really have opened a Universal Command Block, and still be next to it
        Location loc = openBlocks.remove(player.getUniqueId());
        if (loc == null || loc.getWorld() == null || !loc.getWorld().equals(player.getWorld())
                || loc.distanceSquared(player.getLocation()) > 100 || !isUcbBlock(loc.getBlock())) {
            player.sendMessage(Component.text("Open the Universal Command Block again to run a command.",
                    NamedTextColor.RED));
            return;
        }

        String blocked = findBlocked(command);
        if (blocked != null) {
            player.sendMessage(Component.text("The command '" + blocked + "' is blocked on this server.",
                    NamedTextColor.RED));
            return;
        }

        // remember the command so the block shows it next time
        if (loc.getBlock().getState() instanceof TileState tile) {
            tile.getPersistentDataContainer().set(lastKey, PersistentDataType.STRING, command);
            tile.update();
        }

        if (getConfig().getBoolean("log-usage", true)) {
            getLogger().info(player.getName() + " ran a command through a Universal Command Block: /" + command);
        }

        // Give the player operator status for just this one command, then put things back exactly as they were.
        boolean wasOp = player.isOp();
        boolean worked;
        try {
            if (!wasOp) player.setOp(true);
            worked = player.performCommand(command);
        } finally {
            if (!wasOp && player.isOp()) player.setOp(false);
        }

        if (!worked) {
            player.sendMessage(Component.text("That command failed or doesn't exist.", NamedTextColor.GRAY));
        }
    }

    /** Returns the blocked word if the command contains one, otherwise null. */
    private String findBlocked(String command) {
        List<String> blocked = getConfig().getStringList("blocked-commands");
        if (blocked.isEmpty()) return null;
        for (String raw : command.toLowerCase(Locale.ROOT).split("\\s+")) {
            String word = raw;
            int colon = word.lastIndexOf(':');
            if (colon >= 0) word = word.substring(colon + 1); // minecraft:op -> op
            for (String b : blocked) {
                if (word.equals(b.toLowerCase(Locale.ROOT))) return b;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // /ucb command
    // ------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(Component.text("/ucb give [player]  |  /ucb reload", NamedTextColor.GRAY));
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "reload" -> {
                reloadConfig();
                sender.sendMessage(Component.text("Config reloaded.", NamedTextColor.GREEN));
            }
            case "give" -> {
                Player target = args.length > 1
                        ? Bukkit.getPlayerExact(args[1])
                        : (sender instanceof Player p ? p : null);
                if (target == null) {
                    sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED));
                    return true;
                }
                target.getInventory().addItem(createItem());
                sender.sendMessage(Component.text("Gave " + target.getName() + " a Universal Command Block.",
                        NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Unknown subcommand.", NamedTextColor.RED));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.add("give");
            out.add("reload");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(prefix));
        return out;
    }
}
