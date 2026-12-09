package io.github.thisish0116.schematicbuilder;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 월드 높이 + WorldGuard 소유권 + 기존 블록 충돌 + (옵션) 재료 검사. 메인 스레드 전용. */
public final class RegionValidator {

    public record Result(boolean ok, String reasonKey, TagResolver placeholders) {
        static final Result OK = new Result(true, null, TagResolver.empty());

        static Result fail(String key, TagResolver... r) {
            return new Result(false, key, TagResolver.resolver(r));
        }
    }

    private final SchematicBuilderPlugin plugin;
    private boolean allowReplaceable;
    private Set<Material> replaceable = Set.of();

    public RegionValidator(SchematicBuilderPlugin plugin) {
        this.plugin = plugin;
    }

    public void reload() {
        FileConfiguration c = plugin.getConfig();
        allowReplaceable = c.getBoolean("placement.allow-replaceable", true);
        Set<Material> set = new HashSet<>();
        for (String entry : c.getStringList("placement.replaceable-blocks")) {
            if (entry.startsWith("#")) {
                NamespacedKey key = NamespacedKey.fromString(entry.substring(1));
                Tag<Material> tag = key == null ? null : Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
                if (tag != null) set.addAll(tag.getValues());
                else plugin.getLogger().warning("알 수 없는 블록 태그: " + entry);
            } else {
                Material m = Material.matchMaterial(entry);
                if (m != null) set.add(m);
                else plugin.getLogger().warning("알 수 없는 블록: " + entry);
            }
        }
        replaceable = set;
    }

    public Result validate(Player player, Placement pl) {
        World world = pl.world();
        BlockVector3 min = pl.min(), max = pl.max();

        if (min.y() < world.getMinHeight() || max.y() >= world.getMaxHeight()) {
            return Result.fail("reason-world-height");
        }

        if (!player.hasPermission(SchematicBuilderPlugin.PERM_BYPASS)) {
            RegionManager rm = WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(world));
            if (rm == null) return Result.fail("reason-no-regions");
            LocalPlayer lp = WorldGuardPlugin.inst().wrapPlayer(player);
            List<BlockVector3> corners = pl.corners();
            boolean inside = false;
            // 꼭짓점 8개가 모두 "한 개의" 내 소유 영역 안에 있어야 함. 그 영역은 min 꼭짓점도 포함하므로 min 에서 조회.
            // ponytail: 꼭짓점 검사는 직육면체 영역에 정확. 오목한 폴리곤 영역은 꼭짓점이 다 안이어도 중간이 밖일 수 있음
            for (ProtectedRegion region : rm.getApplicableRegions(min)) {
                if (region.isOwner(lp) && corners.stream().allMatch(region::contains)) {
                    inside = true;
                    break;
                }
            }
            if (!inside) return Result.fail("reason-outside-region");
        }

        // 스키매틱에서 공기가 아닌 칸(=붙여넣기로 덮어쓰는 칸)만 검사. ignoreAirBlocks 이므로 공기 칸은 건드리지 않음.
        SchematicManager.Schematic s = pl.schematic();
        int[] solid = s.solid();
        int r = pl.rotation();
        BlockVector3 to = pl.to();
        for (int i = 0; i < solid.length; i += 3) {
            int x = to.x() + Placement.rx(solid[i], solid[i + 2], r);
            int y = to.y() + solid[i + 1];
            int z = to.z() + Placement.rz(solid[i], solid[i + 2], r);
            Material m = world.getBlockAt(x, y, z).getType();
            if (m.isAir() || (allowReplaceable && replaceable.contains(m))) continue;
            return Result.fail("reason-overlap",
                    Placeholder.unparsed("x", String.valueOf(x)),
                    Placeholder.unparsed("y", String.valueOf(y)),
                    Placeholder.unparsed("z", String.valueOf(z)));
        }

        MaterialCost cost = plugin.materials();
        if (cost.appliesTo(player)) {
            var missing = cost.missing(player, s);
            if (!missing.isEmpty()) {
                return Result.fail("reason-materials", Placeholder.component("items", cost.format(missing, 3)));
            }
        }
        return Result.OK;
    }
}
