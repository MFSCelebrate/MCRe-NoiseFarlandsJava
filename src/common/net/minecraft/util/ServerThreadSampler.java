package net.minecraft.util;

import com.mojang.logging.LogUtils;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;

/**
 * 🔧 MCRe 诊断：服务端世界生成线程<b>栈采样器 + 死锁检测</b>。
 *
 * <p>用途：实机「服务端卡死」时，直接定位①死锁线程与持锁链 ②热点方法（避免盲改）。
 * <p>用法：每 {@link #INTERVAL_MILLIS} 毫秒采样一次相关线程的栈 + 做 JVM 死锁检测，
 * 输出带明确的版本标记，便于确认 jar 是否为最新。
 *
 * <p>开销：采样频率低（默认 10 秒一次），仅在调试开关开启时工作。
 */
public final class ServerThreadSampler {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 🔧 版本标记：复测时先确认日志里出现这一行 ⇒ 说明 jar 是最新构建。 */
    public static final String BUILD_MARKER = "[MCRe][256bit-diag] v14: exact-also-phase(cell-domain-unified) + wrap-layer-offset(all-nodes+blended-skip) + aquifer-phase-chunk + phase-sampling + unpack-offset-wide + comprehensive-wide + mojang-free";

    /** 采样间隔（毫秒）。 */
    public static final long INTERVAL_MILLIS = 10_000L;

    /** 统计输出的 Top-N 帧数。 */
    private static final int TOP_N = 12;

    /** 完整栈输出的前 N 帧（加深到 16 ⇒ 看清 `Level.getChunk` 的上层调用者）。 */
    private static final int FULL_STACK_FRAMES = 16;

    /** 死锁连续检出次数（连续 N 次 ⇒ 打详细报告）。 */
    private static final int DEADLOCK_CONFIRM_COUNT = 2;

    /**
     * 线程名关键词：覆盖 worldgen / wgen / MCRe / Server thread / Render thread。
     *
     * <p>⭐ 盲区教训：此前只采样世界生成线程 ⇒ 「服务端延迟」若出在
     * <b>Server thread（区块下发序列化/玩家 tick）</b> 或 <b>Render thread</b>，采样器完全看不到。
     */
    private static final String[] THREAD_KEYWORDS = {
        "worldgen", "wgen", "mcre", "chunk", "forkjoin", "server thread", "render thread"
    };

    private static volatile boolean enabled = false;
    private static volatile Thread samplerThread;
    private static volatile int sampleCount = 0;
    private static volatile int deadlockStreak = 0;

    private ServerThreadSampler() {
    }

    /** 开启采样（诊断用）。 */
    public static synchronized void enable() {
        if (enabled) {
            return;
        }

        enabled = true;
        LOGGER.info("{}", BUILD_MARKER);
        final Thread thread = new Thread(ServerThreadSampler::loop, "MCRe-diag-sampler");
        thread.setDaemon(true);
        samplerThread = thread;
        thread.start();
        LOGGER.info("[MCRe][256bit-diag] 服务端栈采样器已开启（每 {} 秒一次，Top-{} 帧 + 死锁检测）", INTERVAL_MILLIS / 1000L, TOP_N);
    }

    /** 关闭采样。 */
    public static synchronized void disable() {
        enabled = false;
        final Thread thread = samplerThread;
        samplerThread = null;
        if (thread != null) {
            thread.interrupt();
        }
    }

    /** 采样是否开启。 */
    public static boolean isEnabled() {
        return enabled;
    }

    private static void loop() {
        while (enabled) {
            try {
                Thread.sleep(INTERVAL_MILLIS);
            } catch (final InterruptedException e) {
                return;
            }

            if (!enabled) {
                return;
            }

            try {
                sample();
            } catch (final Throwable t) {
                LOGGER.error("[MCRe][256bit-diag] 栈采样失败", t);
            }
        }
    }

    private static boolean isRelevant(final Thread thread) {
        final String name = thread.getName().toLowerCase(java.util.Locale.ROOT);
        for (final String keyword : THREAD_KEYWORDS) {
            if (name.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    /** 单次采样：热点统计 + 死锁检测 + 完整栈。 */
    private static void sample() {
        final Map<Thread, StackTraceElement[]> all = Thread.getAllStackTraces();
        final Map<String, Integer> frameCounts = new HashMap<>();
        final Map<String, Integer> leafCounts = new HashMap<>();
        final Map<String, Integer> threadLeafCounts = new HashMap<>();
        final List<Map.Entry<Thread, StackTraceElement[]>> relevant = new ArrayList<>();
        int sampled = 0;

        for (final Map.Entry<Thread, StackTraceElement[]> entry : all.entrySet()) {
            final Thread thread = entry.getKey();
            if (thread == Thread.currentThread() || !isRelevant(thread)) {
                continue;
            }

            final StackTraceElement[] stack = entry.getValue();
            if (stack.length == 0) {
                continue;
            }

            sampled++;
            relevant.add(entry);

            final String leaf = stack[0].getClassName() + "." + stack[0].getMethodName();
            leafCounts.merge(leaf, 1, Integer::sum);
            threadLeafCounts.merge(thread.getName() + " → " + leaf, 1, Integer::sum);

            final java.util.Set<String> seen = new java.util.HashSet<>();
            for (final StackTraceElement element : stack) {
                final String key = element.getClassName() + "." + element.getMethodName();
                if (seen.add(key)) {
                    frameCounts.merge(key, 1, Integer::sum);
                }
            }
        }

        sampleCount++;

        final StringBuilder builder = new StringBuilder();
        builder.append("[MCRe][256bit-diag] 采样 #").append(sampleCount)
            .append("（相关线程数=").append(sampled).append("）");

        // ── 死锁检测（JVM monitor 级）──
        final String deadlockReport = detectDeadlock(all);
        if (deadlockReport != null) {
            deadlockStreak++;
            builder.append("\n  ═══ ⚠⚠ 检测到死锁（连续第 ").append(deadlockStreak).append(" 次）═══");
            builder.append("\n").append(deadlockReport);
        } else {
            if (deadlockStreak > 0) {
                builder.append("\n  （本轮未检出 monitor 死锁；若服务端仍卡 ⇒ 属任务依赖死等，非锁死锁）");
            }
            deadlockStreak = 0;
        }

        // ── 线程 → 叶子帧 ──
        final List<Map.Entry<String, Integer>> topThreadLeaves = new ArrayList<>(threadLeafCounts.entrySet());
        topThreadLeaves.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed());
        builder.append("\n  ── 线程 → 叶子帧 Top-").append(Math.min(TOP_N, topThreadLeaves.size()));
        for (int i = 0; i < Math.min(TOP_N, topThreadLeaves.size()); i++) {
            final Map.Entry<String, Integer> entry = topThreadLeaves.get(i);
            builder.append("\n    ").append(entry.getValue()).append("× ").append(entry.getKey());
        }

        // ── 叶子帧 ──
        final List<Map.Entry<String, Integer>> topLeaves = new ArrayList<>(leafCounts.entrySet());
        topLeaves.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed());
        builder.append("\n  ── 叶子帧 Top-").append(Math.min(TOP_N, topLeaves.size())).append("（真正在执行的代码）");
        for (int i = 0; i < Math.min(TOP_N, topLeaves.size()); i++) {
            final Map.Entry<String, Integer> entry = topLeaves.get(i);
            builder.append("\n    ").append(entry.getValue()).append("× ").append(entry.getKey());
        }

        // ── 全栈帧 ──
        final List<Map.Entry<String, Integer>> topFrames = new ArrayList<>(frameCounts.entrySet());
        topFrames.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed());
        builder.append("\n  ── 全栈帧 Top-").append(Math.min(TOP_N, topFrames.size())).append("（累计热点）");
        for (int i = 0; i < Math.min(TOP_N, topFrames.size()); i++) {
            final Map.Entry<String, Integer> entry = topFrames.get(i);
            builder.append("\n    ").append(entry.getValue()).append("× ").append(entry.getKey());
        }

        // ── 卡死现场：相关线程的完整栈（仅当疑似卡死时输出，避免刷屏）──
        if (deadlockReport != null || deadlockStreak > 0 || sampleCount % 3 == 0) {
            relevant.sort(Comparator.comparing(e -> e.getKey().getName()));
            for (final Map.Entry<Thread, StackTraceElement[]> entry : relevant) {
                builder.append("\n  ── [").append(entry.getKey().getName()).append("] 完整栈（前 ")
                    .append(FULL_STACK_FRAMES).append(" 帧）");
                final StackTraceElement[] stack = entry.getValue();
                for (int i = 0; i < Math.min(FULL_STACK_FRAMES, stack.length); i++) {
                    builder.append("\n    ").append(stack[i]);
                }
            }
        }

        LOGGER.info(builder.toString());
    }

    /**
     * 🔧 JVM 死锁检测：返回死锁报告（含持锁链），无死锁返回 {@code null}。
     */
    private static String detectDeadlock(final Map<Thread, StackTraceElement[]> all) {
        try {
            final ThreadMXBean mx = ManagementFactory.getThreadMXBean();
            final long[] ids = mx.findDeadlockedThreads();
            if (ids == null || ids.length == 0) {
                return null;
            }

            final StringBuilder builder = new StringBuilder();
            for (final long id : ids) {
                final ThreadInfo info = mx.getThreadInfo(id, FULL_STACK_FRAMES);
                if (info == null) {
                    continue;
                }

                builder.append("\n  【死锁线程】").append(info.getThreadName())
                    .append("（等待: ").append(info.getLockName()).append("）");
                final Thread owner = findThread(all, info.getLockOwnerName());
                if (owner != null) {
                    builder.append(" ← 持有者: ").append(owner.getName())
                        .append("（当前在: ").append(firstFrame(owner)).append("）");
                }

                final StackTraceElement[] stack = info.getStackTrace();
                for (int i = 0; i < Math.min(FULL_STACK_FRAMES, stack.length); i++) {
                    builder.append("\n      at ").append(stack[i]);
                }
            }

            return builder.toString();
        } catch (final Throwable t) {
            return "（死锁检测失败: " + t + "）";
        }
    }

    private static Thread findThread(final Map<Thread, StackTraceElement[]> all, final String name) {
        if (name == null) {
            return null;
        }
        for (final Thread thread : all.keySet()) {
            if (thread.getName().equals(name)) {
                return thread;
            }
        }
        return null;
    }

    private static String firstFrame(final Thread thread) {
        final StackTraceElement[] stack = thread.getStackTrace();
        return stack.length > 0 ? stack[0].getClassName() + "." + stack[0].getMethodName() : "（无栈）";
    }
}
