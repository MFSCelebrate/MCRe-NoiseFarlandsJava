package net.minecraft.util;

import com.mojang.logging.LogUtils;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.CrashReport;
import net.minecraft.CrashReportCategory;
import net.minecraft.ReportedException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

public class ThreadingDetector {
    private static final Logger LOGGER = LogUtils.getLogger();
    private final String name;
    private final Semaphore lock = new Semaphore(1);
    private final Lock stackTraceLock = new ReentrantLock();
    private volatile @Nullable Thread threadThatFailedToAcquire;
    private volatile @Nullable ReportedException fullException;

    public ThreadingDetector(final String name) {
        this.name = name;
    }

    public void checkAndLock() {
        boolean released = false;

        try {
            this.stackTraceLock.lock();
            if (!this.lock.tryAcquire()) {
                this.threadThatFailedToAcquire = Thread.currentThread();
                released = true;
                this.stackTraceLock.unlock();

                try {
                    // 🔧 256bit 坐标链：多线程 worldgen 下，相邻区块的矿脉（OreFeature 的 BulkSectionAccess）
                    //    会跨界读同一 section ⇒ 触发本检测器 ⇒ 原实现的阻塞 acquire 会**永久死等**
                    //    （持有者若卡在别的锁上 ⇒ 全链死锁 ⇒ 服务端卡死）。
                    //    改为限时等待：超时抛明确异常 ⇒ 任务失败但不拖垮整片。
                    if (!this.lock.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw makeThreadingException(
                            this.name + "（acquire 超时 10s，疑似跨线程死锁）",
                            this.threadThatFailedToAcquire
                        );
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }

                throw this.fullException;
            }
        } finally {
            if (!released) {
                this.stackTraceLock.unlock();
            }
        }
    }

    public void checkAndUnlock() {
        try {
            this.stackTraceLock.lock();
            Thread threadThatFailedToAcquire = this.threadThatFailedToAcquire;
            if (threadThatFailedToAcquire != null) {
                ReportedException fullException = makeThreadingException(this.name, threadThatFailedToAcquire);
                this.fullException = fullException;
                this.lock.release();
                throw fullException;
            }

            this.lock.release();
        } finally {
            this.stackTraceLock.unlock();
        }
    }

    public static ReportedException makeThreadingException(final String name, final @Nullable Thread threadThatFailedToAcquire) {
        String threads = Stream.of(Thread.currentThread(), threadThatFailedToAcquire)
            .filter(Objects::nonNull)
            .map(ThreadingDetector::stackTrace)
            .collect(Collectors.joining("\n"));
        String error = "Accessing " + name + " from multiple threads";
        CrashReport report = new CrashReport(error, new IllegalStateException(error));
        CrashReportCategory category = report.addCategory("Thread dumps");
        category.setDetail("Thread dumps", threads);
        LOGGER.error("Thread dumps: \n{}", threads);
        return new ReportedException(report);
    }

    private static String stackTrace(final Thread thread) {
        return thread.getName() + ": \n\tat " + Arrays.stream(thread.getStackTrace()).map(Object::toString).collect(Collectors.joining("\n\tat "));
    }
}