package net.minecraft.util.thread;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import test.DebugAssertions.OwnerThreadAssertion;

/**
 * 🔧 MCRe（C2ME A2 简化版移植）：世界生成写入半径锁。
 * 同一 chunk 区域（±LOCK_RADIUS）互斥、不同区域并行；锁按坐标排序获取 → 无循环等待 → 无死锁。
 * 覆盖两类竞争：① 并行化后同一 chunk 的跨批任务互斥 ② 结构 piece 跨 chunk 写入邻域 ProtoChunk 防竞争。
 * 锁不回收（每 chunk 一把 ≈ 数十字节，活跃区块数万 = 几 MB，换取简单正确）。
 */
public class WorldGenLocks {
    private static final int LOCK_RADIUS = 2;

    /**
     * 🔧 锁键修复（2027-01-01）：旧键 (chunkX << 32) | (chunkZ & 0xFFFFFFFFL) 在 |chunkX| >= 2^31 区块
     * （宽坐标 ≥ 2^35 格）时高位截断 → 不同 chunk 撞同一把锁 → 各线程按「逻辑坐标排序」拿锁但实际锁对象
     * 被碰撞重排 → 锁顺序不再全局一致 → 偶发死锁（worldgen 线程全卡 → 主线程等区块 managedBlock 永久等待
     * → 服务端线程停摆）。改用值语义 record 键（long 全精度），碰撞根除。
     */
    private record Coord(long x, long z) {
    }

    private static final ConcurrentMap<Coord, ReentrantLock> LOCKS = new ConcurrentHashMap<>();

    private WorldGenLocks() {
    }

    private static ReentrantLock lockFor(final long chunkX, final long chunkZ) {
        return LOCKS.computeIfAbsent(new Coord(chunkX, chunkZ), key -> new ReentrantLock());
    }

    public static void runLocked(final long centerX, final long centerZ, final Runnable task) {
        final List<ReentrantLock> held = new ArrayList<>();
        // 🔧 MCRe「断言调试」：锁单元清单提到 try 外 → finally 里能逐单元释放互斥归属登记
        final List<long[]> coords = new ArrayList<>();
        try {
            // 固定顺序获取（先 chunkX 后 chunkZ 排序）→ 无循环等待 → 无死锁
            for (long dx = -LOCK_RADIUS; dx <= LOCK_RADIUS; dx++) {
                for (long dz = -LOCK_RADIUS; dz <= LOCK_RADIUS; dz++) {
                    coords.add(new long[]{centerX + dx, centerZ + dz});
                }
            }

            coords.sort(Comparator.<long[]>comparingLong(c -> c[0]).thenComparingLong(c -> c[1]));
            for (long[] coord : coords) {
                final ReentrantLock lock = lockFor(coord[0], coord[1]);
                lock.lock();
                held.add(lock);
                // 🔧 MCRe「断言调试」：同一锁单元（逻辑坐标）不得被两个线程同时持有 ——
                // 刻意用「chunkX,chunkZ」字符串做 key（不复用锁的打包 long key），
                // 这样「锁 key 算错 → 同一逻辑单元用了两把锁」的 bug 也会被当场抓住。
                OwnerThreadAssertion.assertExclusiveCell(coord[0], coord[1], "WorldGenLocks.runLocked 单元");
            }

            task.run();
        } finally {
            // 🔧 MCRe「断言调试」修正：**先撤销归属登记，再放锁**（逐单元、逆序，与解锁顺序一致）。
            //   旧写法是「先把 25 把锁全放掉、再统一清登记表」→ 中间存在窗口：
            //   锁已释放但登记还在 → 下一个线程拿到该锁后调 assertExclusiveCell 会看到**陈旧登记**
            //   → 误报「同一锁单元同时被两个线程持有」（真机日志里全是这种假阳性，
            //     而独立的持有计数实测**真实互斥违规 = 0**，锁本身没问题）。
            //   新写法保证不变量：「登记表里有我」⟺「这把锁还握在我手里」。
            for (int i = held.size() - 1; i >= 0; i--) {
                final long[] coord = coords.get(i);
                OwnerThreadAssertion.releaseExclusiveCell(coord[0], coord[1]);
                held.get(i).unlock();
            }
        }
    }
}