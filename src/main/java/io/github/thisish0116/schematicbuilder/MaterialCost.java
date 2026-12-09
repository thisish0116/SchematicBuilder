package io.github.thisish0116.schematicbuilder;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * config 의 materials.required 가 true 일 때, 건물을 이루는 블록 아이템을 인벤토리에서 소모/반환.
 * 이름·인챈트 등이 붙은 아이템은 세지도 소모하지도 않음(isSimilar 로 일반 아이템만).
 */
public final class MaterialCost {
    private final SchematicBuilderPlugin plugin;
    private boolean required;
    private Set<Material> exclude = Set.of();

    public MaterialCost(SchematicBuilderPlugin plugin) {
        this.plugin = plugin;
    }

    public void reload() {
        FileConfiguration c = plugin.getConfig();
        required = c.getBoolean("materials.required", false);
        Set<Material> set = new HashSet<>();
        for (String name : c.getStringList("materials.exclude")) {
            Material m = Material.matchMaterial(name);
            if (m != null) set.add(m);
            else plugin.getLogger().warning("알 수 없는 재료: " + name);
        }
        exclude = set;
    }

    public boolean enabled() { return required; }

    public boolean appliesTo(Player p) {
        return required && !p.hasPermission(SchematicBuilderPlugin.PERM_BYPASS_MATERIALS);
    }

    public Map<Material, Integer> required(SchematicManager.Schematic s) {
        Map<Material, Integer> map = new LinkedHashMap<>();
        s.materials().forEach((m, n) -> {
            if (!exclude.contains(m)) map.put(m, n);
        });
        return map;
    }

    public Map<Material, Integer> missing(Player p, SchematicManager.Schematic s) {
        Map<Material, Integer> missing = new LinkedHashMap<>();
        required(s).forEach((m, need) -> {
            int have = count(p, m);
            if (have < need) missing.put(m, need - have);
        });
        return missing;
    }

    /** 재료 차감. 적용 대상이 아니면 빈 맵. 반환값은 되돌리기/실패 시 반환용. */
    public Map<Material, Integer> take(Player p, SchematicManager.Schematic s) {
        if (!appliesTo(p)) return Map.of();
        Map<Material, Integer> req = required(s);
        req.forEach((m, n) -> stacks(m, n, st -> p.getInventory().removeItem(st)));
        return req;
    }

    public static void refund(Player p, Map<Material, Integer> items) {
        items.forEach((m, n) -> stacks(m, n, st -> p.getInventory().addItem(st).values()
                .forEach(left -> p.getWorld().dropItem(p.getLocation(), left))));
    }

    /** "참나무 판자 x12, 유리 x4 외 3종" (아이템 이름은 클라이언트 언어로 표시). */
    public Component format(Map<Material, Integer> items, int limit) {
        TextComponent.Builder b = Component.text();
        int i = 0;
        for (Map.Entry<Material, Integer> e : items.entrySet()) {
            if (i == limit) {
                b.append(plugin.message("materials-more",
                        Placeholder.unparsed("count", String.valueOf(items.size() - limit))));
                break;
            }
            if (i++ > 0) b.append(Component.text(", "));
            b.append(Component.translatable(e.getKey())).append(Component.text(" x" + e.getValue()));
        }
        return b.build();
    }

    private static int count(Player p, Material m) {
        ItemStack plain = new ItemStack(m);
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (it != null && it.isSimilar(plain)) n += it.getAmount();
        }
        return n;
    }

    private static void stacks(Material m, int amount, Consumer<ItemStack> action) {
        int max = m.getMaxStackSize();
        while (amount > 0) {
            int n = Math.min(amount, max);
            action.accept(new ItemStack(m, n));
            amount -= n;
        }
    }
}
