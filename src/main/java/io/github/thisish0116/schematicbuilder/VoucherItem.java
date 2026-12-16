package io.github.thisish0116.schematicbuilder;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;

/**
 * PDC 에 schematic_id 를 담은 설치권 아이템.
 * vouchers.yml 에 기본/스키매틱별 아이템 모양(/sb setitem)과 표시 이름(/sb setname)을 저장.
 */
public final class VoucherItem {
    private final SchematicBuilderPlugin plugin;
    private final NamespacedKey key;
    private final File file;
    private ItemStack defaultTemplate;
    private final Map<String, ItemStack> templates = new HashMap<>();
    private final Map<String, String> names = new HashMap<>();

    public VoucherItem(SchematicBuilderPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "schematic_id");
        this.file = new File(plugin.getDataFolder(), "vouchers.yml");
    }

    public void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        defaultTemplate = decode(y.getString("default-item"));
        templates.clear();
        names.clear();
        ConfigurationSection sec = y.getConfigurationSection("schematics");
        if (sec == null) return;
        for (String id : sec.getKeys(false)) {
            ItemStack item = decode(sec.getString(id + ".item"));
            if (item != null) templates.put(id, item);
            String name = sec.getString(id + ".name");
            if (name != null) names.put(id, name);
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("default-item", encode(defaultTemplate));
        templates.forEach((id, item) -> y.set("schematics." + id + ".item", encode(item)));
        names.forEach((id, name) -> y.set("schematics." + id + ".name", name));
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "vouchers.yml 저장 실패", e);
        }
    }

    /** id 가 null 이면 모든 설치권의 기본 모양. item 이 null 이면 초기화. */
    public void setTemplate(String id, ItemStack item) {
        ItemStack copy = item == null ? null : item.asOne();
        if (id == null) defaultTemplate = copy;
        else if (copy == null) templates.remove(id);
        else templates.put(id, copy);
        save();
    }

    /** name(MiniMessage) 이 null 이면 초기화. */
    public void setName(String id, String name) {
        if (name == null) names.remove(id);
        else names.put(id, name);
        save();
    }

    public boolean hasCustomItem(String id) { return templates.containsKey(id); }

    public Component displayName(String id) {
        String name = names.get(id);
        return name == null ? Component.text(id) : MiniMessage.miniMessage().deserialize(name);
    }

    public ItemStack create(String id, int amount) {
        FileConfiguration c = plugin.getConfig();
        ItemStack template = templates.getOrDefault(id, defaultTemplate);
        ItemStack item;
        if (template != null) {
            item = template.clone();
        } else {
            Material m = Material.matchMaterial(c.getString("voucher.material", "PAPER"));
            item = new ItemStack(m == null || !m.isItem() || m.isAir() ? Material.PAPER : m);
            String modelStr = c.getString("voucher.item-model", "");
            NamespacedKey model = modelStr.isBlank() ? null : NamespacedKey.fromString(modelStr.toLowerCase(java.util.Locale.ROOT));
            int cmd = c.getInt("voucher.custom-model-data", 0);
            item.editMeta(meta -> {
                if (model != null) meta.setItemModel(model);
                if (cmd != 0) meta.setCustomModelData(cmd);
            });
        }
        item.setAmount(amount);
        TagResolver ph = TagResolver.resolver(
                Placeholder.unparsed("schematic", id),
                Placeholder.component("name", displayName(id)));
        // 아이템 모델·인챈트 등 템플릿의 나머지 속성은 유지하고 이름/설명만 config 형식으로 덮어씀
        item.editMeta(meta -> {
            meta.displayName(mm(c.getString("voucher.name", "<name>"), ph));
            meta.lore(c.getStringList("voucher.lore").stream().map(line -> mm(line, ph)).toList());
            meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
        });
        return item;
    }

    /** 설치권이 아니면 null. 모양은 보지 않으므로 아이템을 바꿔도 이미 지급된 설치권이 계속 동작. */
    public String read(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    /** 인벤토리가 가득 차면 발밑에 드롭. */
    public void give(Player player, String id, int amount) {
        ItemStack proto = create(id, 1);
        int stack = proto.getMaxStackSize();
        while (amount > 0) {
            int n = Math.min(amount, stack);
            ItemStack it = proto.clone();
            it.setAmount(n);
            player.getInventory().addItem(it).values()
                    .forEach(left -> player.getWorld().dropItem(player.getLocation(), left));
            amount -= n;
        }
    }

    private static Component mm(String s, TagResolver r) {
        return MiniMessage.miniMessage().deserialize(s, r).decoration(TextDecoration.ITALIC, false);
    }

    /** Paper 의 바이트 직렬화: 서버 버전이 올라가도 데이터 업그레이드가 적용됨. */
    private static String encode(ItemStack item) {
        return item == null ? null : Base64.getEncoder().encodeToString(item.serializeAsBytes());
    }

    private ItemStack decode(String data) {
        if (data == null) return null;
        try {
            return ItemStack.deserializeBytes(Base64.getDecoder().decode(data));
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "vouchers.yml 아이템 읽기 실패", e);
            return null;
        }
    }
}
