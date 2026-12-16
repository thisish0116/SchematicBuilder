package io.github.thisish0116.schematicbuilder;

/** 바깥 공기 판정. 의존성 없는 순수 로직이라 단독으로 검사할 수 있다 (main). */
final class Shell {
    private static final int[][] NEIGHBORS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private Shell() {}

    /**
     * 1칸 여백을 두른 pw×ph×pl 격자(index = x + pw*(y + ph*z))에서,
     * 여백(맨 아래층 제외)부터 passable 칸을 따라 퍼져 닿는 칸을 true 로.
     * 맨 아래 여백을 빼는 이유: 건물 밑면은 땅에 가려 보이지 않음.
     */
    static boolean[] outside(int pw, int ph, int pl, boolean[] passable) {
        int n = pw * ph * pl;
        boolean[] out = new boolean[n];
        int[] queue = new int[n];
        int head = 0, tail = 0;
        for (int z = 0; z < pl; z++) for (int y = 1; y < ph; y++) for (int x = 0; x < pw; x++) {
            if (x == 0 || x == pw - 1 || y == ph - 1 || z == 0 || z == pl - 1) {
                int i = x + pw * (y + ph * z);
                out[i] = true;
                queue[tail++] = i;
            }
        }
        while (head < tail) {
            int i = queue[head++];
            int x = i % pw, y = (i / pw) % ph, z = i / (pw * ph);
            for (int[] d : NEIGHBORS) {
                int nx = x + d[0], ny = y + d[1], nz = z + d[2];
                if (nx < 1 || ny < 1 || nz < 1 || nx > pw - 2 || ny > ph - 2 || nz > pl - 2) continue;
                int j = nx + pw * (ny + ph * nz);
                if (!out[j] && passable[j]) {
                    out[j] = true;
                    queue[tail++] = j;
                }
            }
        }
        return out;
    }

    /** 검사: 5×5×5 속 빈 상자 + 창문 1개(비고체 아님=막힘) / 문 구멍 1개(공기=뚫림). */
    public static void main(String[] args) {
        int pw = 7, ph = 7, pl = 7;
        boolean[] passable = new boolean[pw * ph * pl];
        java.util.Arrays.fill(passable, true);
        for (int z = 1; z <= 5; z++) for (int y = 1; y <= 5; y++) for (int x = 1; x <= 5; x++) {
            boolean wall = x == 1 || x == 5 || y == 1 || y == 5 || z == 1 || z == 5;
            if (wall) passable[x + pw * (y + ph * z)] = false;
        }
        int inside = 3 + pw * (3 + ph * 3);
        int belowFloor = 3 + pw * (0 + ph * 3);
        boolean[] o = outside(pw, ph, pl, passable);
        check(!o[inside], "닫힌 실내는 바깥이 아님");
        check(!o[belowFloor], "건물 밑 여백은 바깥이 아님");
        check(o[3 + pw * (6 + ph * 3)], "위쪽 여백은 바깥");

        passable[1 + pw * (3 + ph * 3)] = true; // 서쪽 벽에 구멍
        o = outside(pw, ph, pl, passable);
        check(o[inside], "구멍이 나면 실내까지 바깥");
        System.out.println("Shell OK");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
