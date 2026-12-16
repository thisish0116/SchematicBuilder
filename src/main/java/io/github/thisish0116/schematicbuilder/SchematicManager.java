package io.github.thisish0116.schematicbuilder;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.EmptyClipboardException;
import com.sk89q.worldedit.IncompleteRegionException;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardWriter;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.stream.IntStream;

/** plugins/SchematicBuilder/schematics/*.schem 를 Clipboard + 미리 계산한 블록 목록으로 캐싱. */
public final class SchematicManager {

    /**
     * 좌표는 모두 clipboard origin 기준 상대값(x,y,z 3개씩 평탄화).
     * solid = 공기가 아닌 모든 블록(충돌 검사용), surface = 6면이 불투명 블록으로 막히지 않은 외곽 블록(미리보기용).
     */
    public record Schematic(String id, Clipboard clipboard, int[] min, int[] max,
                            int[] solid, int[] surface, BlockState[] surfaceStates,
                            Map<Material, Integer> materials) {
        public int solidCount() { return solid.length / 3; }

        /** 가로x높이x세로 */
        public String sizeText() {
            return (max[0] - min[0] + 1) + "x" + (max[1] - min[1] + 1) + "x" + (max[2] - min[2] + 1);
        }
    }

    private static final int[][] NEIGHBORS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private final SchematicBuilderPlugin plugin;
    private final File dir;
    private volatile Map<String, Schematic> cache = Map.of();

    public SchematicManager(SchematicBuilderPlugin plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "schematics");
    }

    public Schematic get(String id) { return id == null ? null : cache.get(id.toLowerCase(Locale.ROOT)); }

    public Set<String> ids() { return cache.keySet(); }

    /** 파일 읽기/분석은 비동기, 완료 후 캐시를 통째로 교체. */
    public void reload(Runnable done) {
        dir.mkdirs();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Map<String, Schematic> loaded = new HashMap<>();
            File[] files = dir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".schem"));
            if (files != null) {
                for (File f : files) {
                    String id = f.getName().substring(0, f.getName().length() - 6).toLowerCase(Locale.ROOT);
                    try {
                        loaded.put(id, analyze(id, read(f)));
                    } catch (Exception e) {
                        plugin.getLogger().log(Level.WARNING, "스키매틱 로드 실패: " + f.getName(), e);
                    }
                }
            }
            cache = Map.copyOf(loaded);
            plugin.getLogger().info("스키매틱 " + loaded.size() + "개 로드됨");
            if (done != null && plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, done);
        });
    }

    /**
     * 플레이어의 WorldEdit 선택 영역(없으면 클립보드)을 name.schem 으로 저장하고 캐시에 등록.
     * name 은 호출 측에서 [a-z0-9_-] 로 검증됨(경로 조작 방지).
     * @return 저장된 블록 수
     */
    public int save(Player player, String name) throws Exception {
        LocalSession session = WorldEdit.getInstance().getSessionManager().get(BukkitAdapter.adapt(player));
        World world = BukkitAdapter.adapt(player.getWorld());
        Region selection = null;
        try {
            selection = session.getSelection(world);
        } catch (IncompleteRegionException ignored) {
        }

        Clipboard clipboard;
        if (selection != null) {
            BlockArrayClipboard copy = new BlockArrayClipboard(selection);
            copy.setOrigin(selection.getMinimumPoint());
            // ponytail: 메인 스레드에서 복사. 수십만 블록 이상을 자주 저장한다면 비동기로 옮길 것
            try (EditSession es = WorldEdit.getInstance().newEditSession(world)) {
                ForwardExtentCopy op = new ForwardExtentCopy(es, selection, copy, selection.getMinimumPoint());
                op.setCopyingEntities(false);
                Operations.complete(op);
            }
            clipboard = copy;
        } else {
            clipboard = session.getClipboard().getClipboard(); // 없으면 EmptyClipboardException
        }

        dir.mkdirs();
        File out = new File(dir, name + ".schem");
        try (ClipboardWriter writer = writeFormat().getWriter(new FileOutputStream(out))) {
            writer.write(clipboard);
        }
        Schematic s = analyze(name, clipboard);
        Map<String, Schematic> next = new HashMap<>(cache);
        next.put(name, s);
        cache = Map.copyOf(next);
        return s.solidCount();
    }

    private static Clipboard read(File f) throws IOException {
        ClipboardFormat format = ClipboardFormats.findByFile(f);
        if (format == null) throw new IOException("알 수 없는 스키매틱 형식");
        try (ClipboardReader reader = format.getReader(new FileInputStream(f))) {
            return reader.read();
        }
    }

    /** WorldEdit / FAWE 모두에서 .schem(Sponge v3) 쓰기 포맷 찾기. */
    private static ClipboardFormat writeFormat() throws IOException {
        for (String alias : new String[]{"sponge.3", "fast.3", "sponge", "schem"}) {
            ClipboardFormat f = ClipboardFormats.findByAlias(alias);
            if (f != null) return f;
        }
        throw new IOException("쓰기 가능한 .schem 포맷이 없습니다");
    }

    /**
     * 미리보기용 외곽 블록 = 바깥 공기와 맞닿은 블록.
     * 바운딩 박스를 1칸 넓혀 가장자리부터 공기(와 횃불·꽃 같은 비고체 블록)를 따라 채워 나가므로,
     * 창문·문으로 막힌 실내 벽과 바닥, 건물 밑면은 제외된다.
     */
    // ponytail: 박스 부피만큼 배열 2개를 잡음. 수천만 블록짜리 스키매틱을 쓴다면 비트셋으로 바꿀 것
    private static Schematic analyze(String id, Clipboard cb) {
        BlockVector3 o = cb.getOrigin();
        BlockVector3 min = cb.getRegion().getMinimumPoint(), max = cb.getRegion().getMaximumPoint();
        int pw = max.x() - min.x() + 3, ph = max.y() - min.y() + 3, pl = max.z() - min.z() + 3;
        int n = pw * ph * pl;
        BlockState[] cells = new BlockState[n];          // null = 공기 또는 박스 밖 여백
        boolean[] passable = new boolean[n];
        Map<BlockType, Boolean> solidType = new HashMap<>();
        Map<BlockState, Integer> stateCounts = new HashMap<>();
        IntStream.Builder solid = IntStream.builder();

        for (int z = 1; z < pl - 1; z++) for (int y = 1; y < ph - 1; y++) for (int x = 1; x < pw - 1; x++) {
            int i = x + pw * (y + ph * z);
            BlockState state = cb.getBlock(BlockVector3.at(min.x() + x - 1, min.y() + y - 1, min.z() + z - 1));
            if (state.getBlockType().getMaterial().isAir()) {
                passable[i] = true;
                continue;
            }
            cells[i] = state;
            passable[i] = !solidType.computeIfAbsent(state.getBlockType(), t -> {
                Material m = BukkitAdapter.adapt(t);
                return m != null && m.isSolid();
            });
            solid.add(min.x() + x - 1 - o.x()).add(min.y() + y - 1 - o.y()).add(min.z() + z - 1 - o.z());
            stateCounts.merge(state, 1, Integer::sum);
        }

        boolean[] outside = Shell.outside(pw, ph, pl, passable);

        IntStream.Builder surface = IntStream.builder();
        List<BlockState> states = new ArrayList<>();
        for (int z = 1; z < pl - 1; z++) for (int y = 1; y < ph - 1; y++) for (int x = 1; x < pw - 1; x++) {
            int i = x + pw * (y + ph * z);
            if (cells[i] == null) continue;
            for (int[] d : NEIGHBORS) {
                if (outside[(x + d[0]) + pw * ((y + d[1]) + ph * (z + d[2]))]) {
                    surface.add(min.x() + x - 1 - o.x()).add(min.y() + y - 1 - o.y()).add(min.z() + z - 1 - o.z());
                    states.add(cells[i]);
                    break;
                }
            }
        }
        return new Schematic(id, cb,
                new int[]{min.x() - o.x(), min.y() - o.y(), min.z() - o.z()},
                new int[]{max.x() - o.x(), max.y() - o.y(), max.z() - o.z()},
                solid.build().toArray(), surface.build().toArray(), states.toArray(new BlockState[0]),
                materials(stateCounts));
    }

    /** 블록 구성 → 설치에 필요한 아이템 수 (많은 순). */
    private static Map<Material, Integer> materials(Map<BlockState, Integer> stateCounts) {
        Map<Material, Integer> counts = new HashMap<>();
        stateCounts.forEach((state, n) -> {
            BlockData data = BukkitAdapter.adapt(state);
            int per = itemsPerBlock(data);
            Material item = data.getPlacementMaterial();
            if (per > 0 && item.isItem() && !item.isAir()) counts.merge(item, n * per, Integer::sum);
        });
        Map<Material, Integer> sorted = new LinkedHashMap<>();
        counts.entrySet().stream()
                .sorted(Map.Entry.<Material, Integer>comparingByValue().reversed())
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return Collections.unmodifiableMap(sorted);
    }

    // ponytail: 문·침대·큰 식물(2칸)과 겹반블록만 보정. 양초 개수·바다피클 등 다중 개체 블록은 1개로 계산
    private static int itemsPerBlock(BlockData data) {
        if (data instanceof Bed bed && bed.getPart() == Bed.Part.HEAD) return 0;
        if (data instanceof Bisected b && b.getHalf() == Bisected.Half.TOP
                && !(data instanceof Stairs) && !(data instanceof TrapDoor)) return 0;
        if (data instanceof Slab slab && slab.getType() == Slab.Type.DOUBLE) return 2;
        return 1;
    }
}
