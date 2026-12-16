package io.github.thisish0116.schematicbuilder;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.transform.BlockTransformExtent;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.world.block.BlockState;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 플레이어 전용 BlockDisplay 고스트 미리보기.
 * 위치는 우클릭한 순간에만 정해지고(매 틱 시선 추적 없음), 회전/위치 변경/리로드 때만 엔티티를 다시 만든다.
 * 모든 엔티티는 setVisibleByDefault(false) + showEntity 로 해당 플레이어에게만 보이고, setPersistent(false) 로 저장되지 않음.
 */
public final class PreviewManager {

    private static final class Session {
        final String schematicId;
        SchematicManager.Schematic schematic;
        int rotation;
        World world;
        int ax, ay, az;
        boolean anchored;
        Placement placement;
        final List<BlockDisplay> parts = new ArrayList<>();
        RegionValidator.Result result;
        int sinceValidate;
        String lastBarKey;
        long nextBar;
        long holdBarUntil;

        Session(String schematicId) { this.schematicId = schematicId; }
    }

    private static final float OUTLINE_THICKNESS = 0.08f;
    private static final int REVALIDATE_EVERY = 10;

    private final SchematicBuilderPlugin plugin;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private BukkitTask task;
    private int maxDistance;
    private int maxEntities;
    private Color validColor;
    private Color invalidColor;
    private BlockData outlineBlock;

    public PreviewManager(SchematicBuilderPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        FileConfiguration c = plugin.getConfig();
        maxDistance = c.getInt("preview.max-distance", 12);
        maxEntities = c.getInt("preview.max-entities", 3000);
        validColor = color(c.getString("preview.valid-color"), Color.LIME);
        invalidColor = color(c.getString("preview.invalid-color"), Color.RED);
        Material outline = Material.matchMaterial(c.getString("preview.outline-block", "WHITE_STAINED_GLASS"));
        outlineBlock = (outline != null && outline.isBlock() ? outline : Material.WHITE_STAINED_GLASS).createBlockData();
        int interval = Math.max(1, c.getInt("preview.update-interval-ticks", 2));
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) update(p);
        }, 1L, interval);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
        sessions.values().forEach(this::despawn);
        sessions.clear();
    }

    public void clear(Player player) {
        Session s = sessions.remove(player.getUniqueId());
        if (s != null) despawn(s);
    }

    public int maxDistance() { return maxDistance; }

    /** 현재 미리보기 중인 배치 (위치 미지정이면 null). */
    public Placement currentPlacement(Player player) {
        Session s = sessions.get(player.getUniqueId());
        return s == null ? null : s.placement;
    }

    public void rotate(Player player) {
        Session s = session(player);
        if (s == null) return;
        s.rotation = (s.rotation + 1) & 3;
        refresh(player, s);
    }

    /** 바라보는 블록 면 바로 앞을 기준점으로 고정. */
    public void setPosition(Player player) {
        Session s = session(player);
        if (s == null) return;
        RayTraceResult hit = player.rayTraceBlocks(maxDistance, FluidCollisionMode.NEVER);
        if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null) {
            flash(player, s, "no-target", Placeholder.unparsed("distance", String.valueOf(maxDistance)));
            return;
        }
        Block anchor = hit.getHitBlock().getRelative(hit.getHitBlockFace());
        s.world = anchor.getWorld();
        s.ax = anchor.getX();
        s.ay = anchor.getY();
        s.az = anchor.getZ();
        s.anchored = true;
        refresh(player, s);
    }

    private Session session(Player p) {
        update(p);
        return sessions.get(p.getUniqueId());
    }

    private void refresh(Player p, Session s) {
        despawn(s);
        s.nextBar = 0;
        s.holdBarUntil = 0;
        update(p);
    }

    private void update(Player p) {
        String id = plugin.vouchers().read(p.getInventory().getItemInMainHand());
        if (id == null || p.isDead() || !p.hasPermission(SchematicBuilderPlugin.PERM_USE)) {
            clear(p);
            return;
        }
        Session s = sessions.get(p.getUniqueId());
        if (s == null || !s.schematicId.equals(id)) {
            clear(p);
            s = new Session(id);
            sessions.put(p.getUniqueId(), s);
        }

        SchematicManager.Schematic sch = plugin.schematics().get(id);
        if (sch != s.schematic) { // 최초 또는 /sb reload 로 교체됨
            despawn(s);
            s.schematic = sch;
        }
        if (sch == null) {
            bar(p, s, "schematic-missing", Placeholder.unparsed("schematic", id));
            return;
        }
        if (!s.anchored) {
            bar(p, s, "hint-set-position", Placeholder.unparsed("distance", String.valueOf(maxDistance)));
            return;
        }
        if (s.placement == null) {
            Placement pl = Placement.at(sch, s.world, s.ax, s.ay, s.az, s.rotation);
            spawn(p, s, pl);
            s.placement = pl;
        }

        // 주변 블록·인벤토리 변화를 반영하기 위해 주기적으로 재검증
        if (s.result == null || ++s.sinceValidate >= REVALIDATE_EVERY) {
            s.sinceValidate = 0;
            RegionValidator.Result r = plugin.validator().validate(p, s.placement);
            if (s.result == null || s.result.ok() != r.ok()) recolor(s, r.ok() ? validColor : invalidColor);
            s.result = r;
        }

        if (s.result.ok()) {
            bar(p, s, "hint-valid", Placeholder.component("name", plugin.vouchers().displayName(id)),
                    Placeholder.unparsed("rotation", String.valueOf(s.rotation * 90)));
        } else {
            bar(p, s, s.result.reasonKey(), s.result.placeholders());
        }
    }

    private void spawn(Player p, Session s, Placement pl) {
        Location base = pl.baseLocation();
        SchematicManager.Schematic sch = pl.schematic();
        int r = pl.rotation();
        BlockState[] states = sch.surfaceStates();

        if (states.length <= maxEntities) {
            AffineTransform t = Placement.transform(r);
            Map<BlockState, BlockData> rotated = new HashMap<>();
            int[] pos = sch.surface();
            for (int i = 0; i < states.length; i++) {
                int x = pos[i * 3], y = pos[i * 3 + 1], z = pos[i * 3 + 2];
                BlockData data = rotated.computeIfAbsent(states[i],
                        st -> BukkitAdapter.adapt(BlockTransformExtent.transform(st, t)));
                // 0.98 로 살짝 줄여 기존 블록과의 z-fighting 방지
                addPart(p, s, base, data,
                        new Vector3f(Placement.rx(x, z, r) + 0.01f, y + 0.01f, Placement.rz(x, z, r) + 0.01f),
                        new Vector3f(0.98f));
            }
        } else {
            // 너무 큰 건물은 바운딩 박스 12개 모서리만 표시
            flash(p, s, "preview-outline-only", Placeholder.unparsed("count", String.valueOf(states.length)),
                    Placeholder.unparsed("max", String.valueOf(maxEntities)));
            int[] mn = pl.relMin(), mx = pl.relMax();
            float[] size = {mx[0] - mn[0] + 1, mx[1] - mn[1] + 1, mx[2] - mn[2] + 1};
            for (int axis = 0; axis < 3; axis++) {
                int o1 = (axis + 1) % 3, o2 = (axis + 2) % 3;
                for (int c = 0; c < 4; c++) {
                    float[] tr = {mn[0], mn[1], mn[2]};
                    float[] sc = {OUTLINE_THICKNESS, OUTLINE_THICKNESS, OUTLINE_THICKNESS};
                    sc[axis] = size[axis];
                    if ((c & 1) != 0) tr[o1] += size[o1] - OUTLINE_THICKNESS;
                    if ((c & 2) != 0) tr[o2] += size[o2] - OUTLINE_THICKNESS;
                    addPart(p, s, base, outlineBlock, new Vector3f(tr), new Vector3f(sc));
                }
            }
        }
    }

    private void addPart(Player p, Session s, Location base, BlockData data, Vector3f translation, Vector3f scale) {
        // 콜백 안에서 숨김 처리 → 월드에 추가되기 전이라 다른 플레이어에게 한 순간도 안 보임
        BlockDisplay d = base.getWorld().spawn(base, BlockDisplay.class, e -> {
            e.setPersistent(false);
            e.setVisibleByDefault(false);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setBlock(data);
            e.setGlowing(true);
            e.setTransformation(new Transformation(translation, new Quaternionf(), scale, new Quaternionf()));
        });
        p.showEntity(plugin, d);
        s.parts.add(d);
    }

    private static void recolor(Session s, Color color) {
        for (BlockDisplay d : s.parts) d.setGlowColorOverride(color);
    }

    private void despawn(Session s) {
        s.parts.forEach(Entity::remove);
        s.parts.clear();
        s.placement = null;
        s.result = null;
    }

    /** 액션바: 같은 메시지는 1초에 한 번만 재전송. */
    private void bar(Player p, Session s, String key, TagResolver... resolvers) {
        long now = System.currentTimeMillis();
        if (now < s.holdBarUntil || (key.equals(s.lastBarKey) && now < s.nextBar)) return;
        s.lastBarKey = key;
        s.nextBar = now + 1000;
        p.sendActionBar(plugin.message(key, resolvers));
    }

    /** 일회성 안내: 1.5초 동안 주기 메시지가 덮어쓰지 않음. */
    private void flash(Player p, Session s, String key, TagResolver... resolvers) {
        s.lastBarKey = null;
        s.holdBarUntil = System.currentTimeMillis() + 1500;
        p.sendActionBar(plugin.message(key, resolvers));
    }

    private static Color color(String hex, Color fallback) {
        TextColor c = hex == null ? null : TextColor.fromHexString(hex);
        return c == null ? fallback : Color.fromRGB(c.value());
    }
}
