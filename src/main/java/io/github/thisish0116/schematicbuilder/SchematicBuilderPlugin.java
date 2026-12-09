package io.github.thisish0116.schematicbuilder;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class SchematicBuilderPlugin extends JavaPlugin {
    public static final String PERM_ADMIN = "schematicbuilder.admin";
    public static final String PERM_USE = "schematicbuilder.use";
    public static final String PERM_BYPASS = "schematicbuilder.bypass.region";
    public static final String PERM_BYPASS_MATERIALS = "schematicbuilder.bypass.materials";

    private SchematicManager schematics;
    private VoucherItem vouchers;
    private RegionValidator validator;
    private MaterialCost materials;
    private PlacementService placement;
    private PreviewManager previews;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        schematics = new SchematicManager(this);
        vouchers = new VoucherItem(this);
        validator = new RegionValidator(this);
        materials = new MaterialCost(this);
        placement = new PlacementService(this);
        previews = new PreviewManager(this);

        validator.reload();
        materials.reload();
        vouchers.load();
        schematics.reload(null);
        previews.start();

        getServer().getPluginManager().registerEvents(new PlacementListener(this), this);
        CommandHandler handler = new CommandHandler(this);
        PluginCommand cmd = getCommand("sb");
        cmd.setExecutor(handler);
        cmd.setTabCompleter(handler);
    }

    @Override
    public void onDisable() {
        // 미리보기 엔티티는 setPersistent(false)라 청크에 저장되지 않지만, 런타임 잔존분도 전부 제거
        if (previews != null) previews.stop();
    }

    public void reloadAll(CommandSender sender) {
        reloadConfig();
        validator.reload();
        materials.reload();
        vouchers.load();
        previews.stop();
        previews.start();
        schematics.reload(() -> send(sender, "reloaded",
                Placeholder.unparsed("count", String.valueOf(schematics.ids().size()))));
    }

    public Component message(String key, TagResolver... resolvers) {
        return MiniMessage.miniMessage().deserialize(getConfig().getString("messages." + key, key), resolvers);
    }

    public void send(CommandSender to, String key, TagResolver... resolvers) {
        to.sendMessage(message("prefix").append(message(key, resolvers)));
    }

    public SchematicManager schematics() { return schematics; }
    public VoucherItem vouchers() { return vouchers; }
    public RegionValidator validator() { return validator; }
    public MaterialCost materials() { return materials; }
    public PlacementService placement() { return placement; }
    public PreviewManager previews() { return previews; }
}
