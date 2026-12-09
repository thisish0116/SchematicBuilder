package io.github.thisish0116.schematicbuilder;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.Vector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.List;

/**
 * 스키매틱 1회 배치의 기하 정보. 블록 p 의 월드 좌표 = to + R(p - origin)
 * (WorldEdit 붙여넣기와 같은 공식이라 미리보기/검증/실제 설치 위치가 정확히 일치).
 */
public record Placement(SchematicManager.Schematic schematic, World world, BlockVector3 to, int rotation) {

    /** WorldEdit 의 rotateY 부호를 추측하지 않고, 동쪽(+X)이 남쪽(+Z)으로 가는 쪽을 "시계 방향"으로 채택. */
    private static final double CLOCKWISE =
            new AffineTransform().rotateY(90).apply(Vector3.at(1, 0, 0)).z() > 0.5 ? 90 : -90;

    /** 회전별 정수 행렬 {x→x', x→z', z→x', z→z'}: AffineTransform 에서 그대로 뽑아 오차/불일치 없음. */
    private static final int[][] MATRIX = new int[4][];

    static {
        for (int r = 0; r < 4; r++) {
            AffineTransform t = transform(r);
            Vector3 ex = t.apply(Vector3.at(1, 0, 0)), ez = t.apply(Vector3.at(0, 0, 1));
            MATRIX[r] = new int[]{(int) Math.round(ex.x()), (int) Math.round(ex.z()),
                    (int) Math.round(ez.x()), (int) Math.round(ez.z())};
        }
    }

    public static AffineTransform transform(int rotation) {
        return new AffineTransform().rotateY(CLOCKWISE * (rotation & 3));
    }

    public static int rx(int x, int z, int rotation) {
        int[] m = MATRIX[rotation & 3];
        return m[0] * x + m[2] * z;
    }

    public static int rz(int x, int z, int rotation) {
        int[] m = MATRIX[rotation & 3];
        return m[1] * x + m[3] * z;
    }

    /** 바라본 블록(anchor)에 건물 바닥 중앙이 오도록 배치. */
    public static Placement at(SchematicManager.Schematic s, World world, int ax, int ay, int az, int rotation) {
        int[] mn = box(s, rotation, true), mx = box(s, rotation, false);
        BlockVector3 to = BlockVector3.at(
                ax - Math.floorDiv(mn[0] + mx[0], 2),
                ay - mn[1],
                az - Math.floorDiv(mn[2] + mx[2], 2));
        return new Placement(s, world, to, rotation);
    }

    /** 회전이 적용된 상대 바운딩 박스 (origin 기준). */
    private static int[] box(SchematicManager.Schematic s, int r, boolean min) {
        int[] a = s.min(), b = s.max();
        int ax = rx(a[0], a[2], r), az = rz(a[0], a[2], r);
        int bx = rx(b[0], b[2], r), bz = rz(b[0], b[2], r);
        return min ? new int[]{Math.min(ax, bx), a[1], Math.min(az, bz)}
                   : new int[]{Math.max(ax, bx), b[1], Math.max(az, bz)};
    }

    public int[] relMin() { return box(schematic, rotation, true); }
    public int[] relMax() { return box(schematic, rotation, false); }

    public BlockVector3 min() {
        int[] m = relMin();
        return to.add(m[0], m[1], m[2]);
    }

    public BlockVector3 max() {
        int[] m = relMax();
        return to.add(m[0], m[1], m[2]);
    }

    /** 회전 적용된 월드 바운딩 박스의 8개 꼭짓점. */
    public List<BlockVector3> corners() {
        BlockVector3 a = min(), b = max();
        List<BlockVector3> list = new ArrayList<>(8);
        for (int x : new int[]{a.x(), b.x()})
            for (int y : new int[]{a.y(), b.y()})
                for (int z : new int[]{a.z(), b.z()})
                    list.add(BlockVector3.at(x, y, z));
        return list;
    }

    public Location baseLocation() {
        return new Location(world, to.x(), to.y(), to.z());
    }
}
