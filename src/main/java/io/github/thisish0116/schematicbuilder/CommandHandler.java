package io.github.thisish0116.schematicbuilder;

import com.sk89q.worldedit.EmptyClipboardException;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.regex.Pattern;

/** /sb give|save|reload|undo|list|info|setitem|setmodel|setname */
public final class CommandHandler implements TabExecutor {
    /** 파일명으로 쓰이므로 경로 문자(/ \ ..) 차단. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final int MAX_AMOUNT = 2304;
    private static final List<String> ADMIN_SUBS = List.of("give", "save", "reload", "setitem", "setmodel", "setname");
    private static final List<String> USER_SUBS = List.of("undo", "list", "info");

    private final SchematicBuilderPlugin plugin;

    public CommandHandler(SchematicBuilderPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "give" -> give(sender, args);
            case "save" -> save(sender, args);
            case "reload" -> {
                if (admin(sender)) plugin.reloadAll(sender);
            }
            case "setitem" -> setItem(sender, args);
            case "setmodel" -> setModel(sender);
            case "setname" -> setName(sender, args);
            case "undo" -> {
                if (!(sender instanceof Player p)) plugin.send(sender, "player-only");
                else if (user(p)) plugin.placement().undo(p);
            }
            case "list" -> {
                if (user(sender)) list(sender);
            }
            case "info" -> {
                if (user(sender)) info(sender, args);
            }
            default -> {
                plugin.send(sender, "usage");
                if (sender.hasPermission(SchematicBuilderPlugin.PERM_ADMIN)) plugin.send(sender, "usage-admin");
            }
        }
        return true;
    }

    private void give(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (args.length < 3) {
            plugin.send(sender, "usage-admin");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            plugin.send(sender, "player-not-found");
            return;
        }
        String id = schematic(sender, args[2]);
        if (id == null) return;
        int amount = 1;
        if (args.length >= 4) {
            try {
                amount = Integer.parseInt(args[3]);
            } catch (NumberFormatException e) {
                amount = -1;
            }
            if (amount < 1 || amount > MAX_AMOUNT) {
                plugin.send(sender, "invalid-amount");
                return;
            }
        }
        plugin.vouchers().give(target, id, amount);
        plugin.send(sender, "given", Placeholder.unparsed("player", target.getName()),
                Placeholder.component("name", plugin.vouchers().displayName(id)),
                Placeholder.unparsed("amount", String.valueOf(amount)));
    }

    private void save(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "player-only");
            return;
        }
        if (args.length < 2 || !NAME.matcher(args[1]).matches()) {
            plugin.send(sender, "invalid-name");
            return;
        }
        String name = args[1].toLowerCase(Locale.ROOT);
        try {
            int blocks = plugin.schematics().save(p, name);
            plugin.send(p, "saved", Placeholder.unparsed("schematic", name),
                    Placeholder.unparsed("blocks", String.valueOf(blocks)));
        } catch (EmptyClipboardException e) {
            plugin.send(p, "no-selection");
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "스키매틱 저장 실패: " + name, e);
            plugin.send(p, "save-failed", Placeholder.unparsed("error", String.valueOf(e.getMessage())));
        }
    }

    /** /sb setitem [스키매틱] : 손에 든 아이템을 설치권 모양으로. 빈손이면 초기화. 스키매틱 생략 시 기본값. */
    private void setItem(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "player-only");
            return;
        }
        String id = null;
        if (args.length >= 2) {
            id = schematic(sender, args[1]);
            if (id == null) return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        boolean reset = hand.getType().isAir();
        plugin.vouchers().setTemplate(id, reset ? null : hand);
        TagResolver target = id == null
                ? Placeholder.component("target", plugin.message("default-target"))
                : Placeholder.component("target", plugin.vouchers().displayName(id));
        plugin.send(p, reset ? "item-reset" : "item-set", target);
    }

    /**
     * /sb setmodel : 손에 든 아이템의 재질·item_model·custom_model_data 만 config 에 저장.
     * 다른 플러그인의 태그는 복사하지 않음. 기본 setitem 템플릿은 config 를 가리므로 함께 해제.
     */
    private void setModel(CommandSender sender) {
        if (!admin(sender)) return;
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "player-only");
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            plugin.send(p, "need-hand");
            return;
        }
        ItemMeta meta = hand.getItemMeta();
        String model = meta.hasItemModel() ? meta.getItemModel().asString() : "";
        int cmd = meta.hasCustomModelData() ? meta.getCustomModelData() : 0;
        var c = plugin.getConfig();
        c.set("voucher.material", hand.getType().name());
        c.set("voucher.item-model", model);
        c.set("voucher.custom-model-data", cmd);
        plugin.saveConfig();
        plugin.vouchers().setTemplate(null, null);
        plugin.send(p, "model-set",
                Placeholder.unparsed("material", hand.getType().name()),
                Placeholder.unparsed("model", model.isEmpty() ? "-" : model),
                Placeholder.unparsed("cmd", String.valueOf(cmd)));
    }

    /** /sb setname <스키매틱> [이름...] : MiniMessage 표시 이름. 이름 생략 시 초기화. */
    private void setName(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (args.length < 2) {
            plugin.send(sender, "usage-admin");
            return;
        }
        String id = schematic(sender, args[1]);
        if (id == null) return;
        if (args.length == 2) {
            plugin.vouchers().setName(id, null);
            plugin.send(sender, "name-reset", Placeholder.unparsed("schematic", id));
            return;
        }
        plugin.vouchers().setName(id, String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
        plugin.send(sender, "name-set", Placeholder.unparsed("schematic", id),
                Placeholder.component("name", plugin.vouchers().displayName(id)));
    }

    private void list(CommandSender sender) {
        List<String> ids = plugin.schematics().ids().stream().sorted().toList();
        if (ids.isEmpty()) {
            plugin.send(sender, "list-empty");
            return;
        }
        plugin.send(sender, "list-header", Placeholder.unparsed("count", String.valueOf(ids.size())));
        for (String id : ids) {
            SchematicManager.Schematic s = plugin.schematics().get(id);
            sender.sendMessage(plugin.message("list-entry",
                            Placeholder.component("name", plugin.vouchers().displayName(id)),
                            Placeholder.unparsed("schematic", id),
                            Placeholder.unparsed("size", s.sizeText()),
                            Placeholder.unparsed("blocks", String.valueOf(s.solidCount())))
                    .clickEvent(ClickEvent.runCommand("/sb info " + id))
                    .hoverEvent(HoverEvent.showText(plugin.message("list-hover"))));
        }
    }

    private void info(CommandSender sender, String[] args) {
        if (args.length < 2) {
            plugin.send(sender, "usage");
            return;
        }
        String id = schematic(sender, args[1]);
        if (id == null) return;
        SchematicManager.Schematic s = plugin.schematics().get(id);
        plugin.send(sender, "info-header", Placeholder.component("name", plugin.vouchers().displayName(id)),
                Placeholder.unparsed("schematic", id));
        sender.sendMessage(plugin.message("info-size", Placeholder.unparsed("size", s.sizeText()),
                Placeholder.unparsed("blocks", String.valueOf(s.solidCount())),
                Placeholder.unparsed("preview", String.valueOf(s.surfaceStates().length)),
                Placeholder.unparsed("max", String.valueOf(plugin.getConfig().getInt("preview.max-entities", 3000)))));
        MaterialCost cost = plugin.materials();
        if (cost.enabled()) {
            sender.sendMessage(plugin.message("info-materials",
                    Placeholder.component("items", cost.format(cost.required(s), 20))));
        } else {
            sender.sendMessage(plugin.message("info-no-materials"));
        }
    }

    /** 존재하는 스키매틱이면 소문자 ID, 아니면 안내 후 null. */
    private String schematic(CommandSender sender, String arg) {
        String id = arg.toLowerCase(Locale.ROOT);
        if (plugin.schematics().get(id) != null) return id;
        plugin.send(sender, "unknown-schematic", Placeholder.unparsed("schematic", id));
        return null;
    }

    private boolean admin(CommandSender sender) {
        if (sender.hasPermission(SchematicBuilderPlugin.PERM_ADMIN)) return true;
        plugin.send(sender, "no-permission");
        return false;
    }

    private boolean user(CommandSender sender) {
        if (sender.hasPermission(SchematicBuilderPlugin.PERM_USE)) return true;
        plugin.send(sender, "no-permission");
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        boolean admin = sender.hasPermission(SchematicBuilderPlugin.PERM_ADMIN);
        List<String> options = new ArrayList<>();
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 1) {
            options.addAll(USER_SUBS);
            if (admin) options.addAll(ADMIN_SUBS);
        } else if (sub.equals("info") && args.length == 2) {
            options.addAll(plugin.schematics().ids());
        } else if (admin && sub.equals("give")) {
            switch (args.length) {
                case 2 -> Bukkit.getOnlinePlayers().forEach(pl -> options.add(pl.getName()));
                case 3 -> options.addAll(plugin.schematics().ids());
                case 4 -> options.addAll(List.of("1", "16", "64"));
                default -> { }
            }
        } else if (admin && args.length == 2 && List.of("save", "setitem", "setname").contains(sub)) {
            options.addAll(plugin.schematics().ids());
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList();
    }
}
