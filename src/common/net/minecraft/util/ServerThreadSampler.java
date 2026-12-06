package net.minecraft.util;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;

/**
 * 🔧 MCRe 诊断：服务端世界生成线程<b>栈采样器</b>。
 *
 * <p>用途：实机「服务端延迟特别大」时，直接定位热点方法（避免盲改）。
 * <p>用法：每 {@link #INTERVAL_MILLIS} 毫秒采样一次相关线程的栈，
 * 统计「最频繁的栈帧」并打印 Top-N；输出带明确的版本标记，便于确认 jar 是否为最新。
 *
 * <p>开销：采样频率低（默认 10 秒一次），仅在调试开关开启时工作。
 */
public final class ServerThreadSampler {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 🔧 版本标记：复测时先确认日志里出现这一行 ⇒ 说明 jar 是最新构建。 */
    public static final String BUILD_MARKER = "[MCRe][256bit-diag] StepA-grid-aligned + Mth.saturateToInt + LongBlockPos + gen-failure-counter";

    /** 采样间隔（毫秒）。 */
    public static final long INTERVAL_MILLIS = 10_000L;

    /** 统计输出的 Top-N 帧数。 */
    private static final int TOP_N = 12;

    /**
     * 线程名关键词：覆盖 worldgen / wgen / MCRe / Server thread / Render thread。
     *
     * <p>⭐ 盲区教训：此前只采样世界生成线程 ⇒ 「服务端延迟」若出在
     * <b>Server thread（区块下发序列化/玩家 tick）</b> 或 <b>Render thread</b>，采样器完全看不到
     * ⇒ 复测时全空闲却仍有延迟 ⇒ 误判为「无热点」。
     */
    private static final String[] THREAD_KEYWORDS = {
        "worldgen", "wgen", "mcre", "chunk", "forkjoin", "server thread", "render thread"
    };

    private static volatile boolean enabled = false;
    private static volatile Thread samplerThread;
    private static volatile int sampleCount = 0;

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
        LOGGER.info("[MCRe][256bit-diag] 服务端栈采样器已开启（每 {} 秒一次，Top-{} 帧）", INTERVAL_MILLIS / 1000L, TOP_N);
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

    private static void sample() {
        final Map<String, Integer> frameCounts = new HashMap<>();
        final Map<String, Integer> leafCounts = new HashMap<>();
        final Map<String, Integer> threadLeafCounts = new HashMap<>();
        int sampled = 0;

        for (final Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
            final Thread thread = entry.getKey();
            if (thread == Thread.currentThread()) {
                continue;
            }

            final String name = thread.getName().toLowerCase(java.util.Locale.ROOT);
            boolean relevant = false;
            for (final String keyword : THREAD_KEYWORDS) {
                if (name.contains(keyword)) {
                    relevant = true;
                    break;
                }
            }

            if (!relevant) {
                continue;
            }

            final StackTraceElement[] stack = entry.getValue();
            if (stack.length == 0) {
                continue;
            }

            sampled++;
            // 叶子帧（最热）
            final String leaf = stack[0].getClassName() + "." + stack[0].getMethodName();
            leafCounts.merge(leaf, 1, Integer::sum);
            threadLeafCounts.merge(thread.getName() + " → " + leaf, 1, Integer::sum);
            // 全栈帧（覆盖中间层热点）
            final java.util.Set<String> seen = new java.util.HashSet<>();
            for (final StackTraceElement element : stack) {
                final String key = element.getClassName() + "." + element.getMethodName();
                if (seen.add(key)) {
                    frameCounts.merge(key, 1, Integer::sum);
                }
            }
        }

        sampleCount++;
        if (sampled == 0) {
            LOGGER.info("[MCRe][256bit-diag] 采样 #{}：未发现相关线程（服务端可能在等待客户端请求）", sampleCount);
            return;
        }

        final List<Map.Entry<String, Integer>> topFrames = new ArrayList<>(frameCounts.entrySet());
        topFrames.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed());
        final List<Map.Entry<String, Integer>> topLeaves = new ArrayList<>(leafCounts.entrySet());
        topLeaves.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed());
        final List<Map.Entry<String, Integer>> topThreadLeaves = new ArrayList<>(threadLeafCounts.entrySet());
        topThreadLeaves.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed());

        final StringBuilder builder = new StringBuilder();
        builder.append("[MCRe][256bit-diag] 采样 #").append(sampleCount)
            .append("（相关线程数=").append(sampled).append("）");
        builder.append("\n  ── 线程 → 叶子帧 Top-").append(Math.min(TOP_N, topThreadLeaves.size()));
        for (int i = 0; i < Math.min(TOP_N, topThreadLeaves.size()); i++) {
            final Map.Entry<String, Integer> entry = topThreadLeaves.get(i);
            builder.append("\n    ").append(entry.getValue()).append("× ").append(entry.getKey());
        }

        builder.append("\n  ── 叶子帧 Top-").append(Math.min(TOP_N, topLeaves.size())).append("（真正在执行的代码）");
        for (int i = 0; i < Math.min(TOP_N, topLeaves.size()); i++) {
            final Map.Entry<String, Integer> entry = topLeaves.get(i);
            builder.append("\n    ").append(entry.getValue()).append("× ").append(entry.getKey());
        }

        builder.append("\n  ── 全栈帧 Top-").append(Math.min(TOP_N, topFrames.size())).append("（累计热点）");
        for (int i = 0; i < Math.min(TOP_N, topFrames.size()); i++) {
            final Map.Entry<String, Integer> entry = topFrames.get(i);
            builder.append("\n    ").append(entry.getValue()).append("× ").append(entry.getKey());
        }

        LOGGER.info(builder.toString());
    }
}
