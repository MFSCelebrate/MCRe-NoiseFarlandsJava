package com.inf.otland.cc;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;

/**
 * 🔧 MCRe：奥历转换器（移植自 Materials/OtlandCalendarConverter-main——冒险家岐哥世界观的奥历）。
 *
 * <p><b>奥历历法</b>（与公历线性同流速，1 奥历秒 = 1 现实秒，只是单位制不同）：
 * <ul>
 *   <li>1 分 = 64 秒，1 时 = 64 分 = 4096 秒，1 天 = 32 时 = {@value #DAY_SECONDS} 秒（2^17）</li>
 *   <li>1 年 = 16 个月 = 512 天（月长 31~33 天），闰年（year % 8 == 0）= 513 天（每 8 年 +1 天）</li>
 *   <li>奥历一年 ≈ 2.13 现实年，奥历一天 ≈ 36.4 现实小时</li>
 * </ul>
 *
 * <p><b>与现实的映射</b>：Unix 秒 + {@link #UNIX_OFFSET} = 奥历内部秒（线性）——
 * Unix 纪元（1970-01-01 UTC）≈ 奥历 2170 年附近。公历侧用 java.time 对接（系统默认时区语义）。
 *
 * <p>算法逐行移植自原版 OtlandCalendar（recalculate / setInternal / 月长表 / 闰日补偿双向），
 * 并保持与原版 CSV 回归向量兼容。本类零 MC 依赖，可独立编译与测试（自带 main 自测）。
 */
public final class OtlandCalendarConverter {
    /** Unix 纪元到奥历元年的偏移（奥历内部秒）。 */
    public static final long UNIX_OFFSET = 145_580_888_032L;
    /** 奥历一天的秒数（32 时 × 64 分 × 64 秒 = 2^17）。 */
    public static final long DAY_SECONDS = 131_072L;

    private static final int SECONDS_PER_MINUTE = 64;
    private static final int MINUTES_PER_HOUR = 64;
    private static final int HOURS_PER_DAY = 32;
    private static final int DAYS_PER_COMMON_YEAR = 512;
    private static final int LEAP_CYCLE_YEARS = 8;
    private static final int MONTHS_PER_YEAR = 16;

    private static final int[] COMMON_MONTHS = {
        33, 32, 31, 32, 33, 32, 31, 32, 33, 32, 31, 32, 33, 32, 31, 32
    };
    private static final int[] LEAP_MONTHS = {
        33, 32, 31, 32, 33, 32, 31, 32, 33, 32, 31, 32, 33, 32, 31, 33
    };

    private OtlandCalendarConverter() {
    }

    /** 奥历日期时间（年 月 日 时 分 秒——奥历单位制）。⚠️ day 为 0 基（0 = 月的第一天，原版 setInternal 同款）；时 0~31、分/秒 0~63。 */
    public record OtlandDateTime(int year, int month, int day, int hour, int minute, int second) {
        public String format() {
            return String.format(Locale.ROOT, "%d-%02d-%02d %02d:%02d:%02d",
                year, month, day, hour, minute, second);
        }
    }

    /** 奥历月长（index 从 0 起；闰年 year % 8 == 0 时最后一个月 32 → 33）。 */
    public static int monthLength(final int year, final int index) {
        return (year % LEAP_CYCLE_YEARS == 0 ? LEAP_MONTHS : COMMON_MONTHS)[index];
    }

    /**
     * 奥历字段 → 奥历内部秒（原版 recalculate 逐行移植）。
     *
     * <p>日内部分是位权式编码（64/64/32 进制），月与年走天数累积，最后加闰日补偿
     * （每 8 年多一天：previousYear / 8 × DAY_SECONDS）。
     */
    public static long toInternal(final int year, final int month, final int day,
                                  final int hour, final int minute, final int second) {
        long internal = second
            + (long) minute * SECONDS_PER_MINUTE
            + (long) hour * SECONDS_PER_MINUTE * MINUTES_PER_HOUR
            + (long) day * DAY_SECONDS;
        final int limit = month - 1;
        if (limit > MONTHS_PER_YEAR) {
            throw new IllegalArgumentException("Month index exceeds the calendar table.");
        }
        for (int index = 0; index < limit; index++) {
            internal += (long) monthLength(year, index) * DAY_SECONDS;
        }
        final long previousYear = year - 1;
        internal += previousYear * DAYS_PER_COMMON_YEAR * DAY_SECONDS;
        internal += previousYear / LEAP_CYCLE_YEARS * DAY_SECONDS;
        return internal;
    }

    /**
     * 奥历内部秒 → 奥历字段（原版 setInternal 逐行移植）。
     *
     * <p>年先用平均年长 513（8 年 4097 天）近似，再做闰日补偿逆运算（internal += year - year / 8）
     * 与循环修正；月循环扣减，第 17 月溢出进位下一年（month >= 15 → month = 1, year++）。
     * ⚠️ internal 为负时（Unix 秒早于奥历元年）行为未定义——原版同款。
     */
    public static OtlandDateTime fromInternal(long internal) {
        final int second = (int) (internal % SECONDS_PER_MINUTE);
        internal /= SECONDS_PER_MINUTE;
        final int minute = (int) (internal % SECONDS_PER_MINUTE);
        internal /= SECONDS_PER_MINUTE;
        final int hour = (int) (internal % HOURS_PER_DAY);
        internal /= HOURS_PER_DAY;

        int year = (int) (internal / (DAYS_PER_COMMON_YEAR + 1));
        internal %= DAYS_PER_COMMON_YEAR + 1;
        internal += year - year / LEAP_CYCLE_YEARS;
        year++;
        while (internal >= DAYS_PER_COMMON_YEAR + 1) {
            internal -= year % LEAP_CYCLE_YEARS == 0 ? DAYS_PER_COMMON_YEAR + 1 : DAYS_PER_COMMON_YEAR;
            year++;
        }

        int month = 0;
        while (internal > monthLength(year, month)) {
            internal -= monthLength(year, month);
            if (month >= MONTHS_PER_YEAR - 1) {
                month = 1;
                year++;
            } else {
                month++;
            }
        }
        month++;
        final int day = (int) internal;
        return new OtlandDateTime(year, month, day, hour, minute, second);
    }

    /** Unix 秒 → 奥历（线性映射：奥历内部秒 = Unix 秒 + UNIX_OFFSET）。 */
    public static OtlandDateTime fromUnixSeconds(final long unixSeconds) {
        return fromInternal(unixSeconds + UNIX_OFFSET);
    }

    /** 公历字段（系统默认时区语义，同原版 CLI）→ 奥历。 */
    public static OtlandDateTime fromGregorian(final int year, final int month, final int day,
                                               final int hour, final int minute, final int second) {
        final long unixSeconds = LocalDateTime.of(year, month, day, hour, minute, second)
            .atZone(ZoneId.systemDefault())
            .toEpochSecond();
        return fromUnixSeconds(unixSeconds);
    }

    /** 当前时刻 → 奥历。 */
    public static OtlandDateTime now() {
        return fromUnixSeconds(Instant.now().getEpochSecond());
    }

    /** 奥历字段 → Unix 秒（逆向：内部秒 − UNIX_OFFSET）。 */
    public static long toUnixSeconds(final OtlandDateTime otland) {
        return toInternal(otland.year(), otland.month(), otland.day(),
            otland.hour(), otland.minute(), otland.second()) - UNIX_OFFSET;
    }

    /** 奥历 → 公历字段（系统默认时区语义；返回 {year, month, day, hour, minute, second}）。 */
    public static int[] toGregorianFields(final OtlandDateTime otland) {
        final long unixSeconds = toUnixSeconds(otland);
        final LocalDateTime local = LocalDateTime.ofInstant(Instant.ofEpochSecond(unixSeconds), ZoneId.systemDefault());
        return new int[] {
            local.getYear(), local.getMonthValue(), local.getDayOfMonth(),
            local.getHour(), local.getMinute(), local.getSecond()
        };
    }

    /** 自测：锚点 / 往返一致性 / 闰年 / 公历对接（main 直跑）。 */
    public static void main(final String[] args) {
        int failures = 0;

        // 1. 往返一致性：fromInternal(toInternal(x)) == x（原版算法的互逆性）
        final long[] samples = {0L, 1L, DAY_SECONDS, 512 * DAY_SECONDS, 8 * 513 * DAY_SECONDS,
            UNIX_OFFSET, UNIX_OFFSET + 1_777_000_000L, 0x224C16A000L};
        for (final long sample : samples) {
            final OtlandDateTime parsed = fromInternal(sample);
            final long roundTrip = toInternal(parsed.year(), parsed.month(), parsed.day(),
                parsed.hour(), parsed.minute(), parsed.second());
            final boolean ok = roundTrip == sample;
            failures += ok ? 0 : 1;
            System.out.println((ok ? "PASS" : "FAIL") + " 往返 internal=" + sample + " → " + parsed.format()
                + (ok ? "" : " → 回程 " + roundTrip));
        }

        // 2. Unix 纪元锚点：Unix 0 = 奥历 fromInternal(UNIX_OFFSET)
        final OtlandDateTime epoch = fromUnixSeconds(0L);
        System.out.println("INFO Unix 纪元（1970-01-01 UTC）= 奥历 " + epoch.format());

        // 3. 闰年锚点（原版 otland-encode.csv）：year 8（闰）16 月 33 天 31:63:63 → internal = 537133055
        final int leapYear = 8;
        final long leapInternal = toInternal(leapYear, 16, 33, 31, 63, 63);
        final boolean leapOk = leapInternal == 537_133_055L;
        failures += leapOk ? 0 : 1;
        System.out.println((leapOk ? "PASS" : "FAIL") + " 闰年（" + leapYear + "）16-33 31:63:63 → internal=" + leapInternal
            + "（原版锚点 537133055）");
        // decode 方向：闰年最后一天（16-33）进位成下一年 day 0——原版算法固有行为（encode 接受 day 33、decode 进位，
        // 与原版 decode CSV value=0 → 1-01-00 同款），两方向非对称
        final OtlandDateTime leapBoundary = fromInternal(537_133_055L);
        final boolean leapBoundaryOk = leapBoundary.year() == 9 && leapBoundary.month() == 1 && leapBoundary.day() == 0;
        failures += leapBoundaryOk ? 0 : 1;
        System.out.println((leapBoundaryOk ? "PASS" : "FAIL") + " 闰年最后一天 decode 进位（原版语义）→ " + leapBoundary.format());

        // 4. 闰日补偿：前 9 年 = year 1~7（7×512）+ year 8（闰 513）+ year 9（512）= 4609 天
        final long nineYears = toInternal(10, 1, 1, 0, 0, 0) - toInternal(1, 1, 1, 0, 0, 0);
        final long expectedDays = 7L * DAYS_PER_COMMON_YEAR + (DAYS_PER_COMMON_YEAR + 1) + DAYS_PER_COMMON_YEAR;
        final boolean daysOk = nineYears == expectedDays * DAY_SECONDS;
        failures += daysOk ? 0 : 1;
        System.out.println((daysOk ? "PASS" : "FAIL") + " 前 9 年总天数 = " + nineYears / DAY_SECONDS
            + "（期望 " + expectedDays + "）");

        // 5. 公历对接：现实 2026-01-01 00:00（本地时区）→ 奥历
        final OtlandDateTime gregorianSample = fromGregorian(2026, 1, 1, 0, 0, 0);
        System.out.println("INFO 现实 2026-01-01 00:00（本地时区）= 奥历 " + gregorianSample.format());

        // 6. 当前时刻
        System.out.println("INFO 现在 = 奥历 " + now().format());

        System.out.println(failures == 0 ? "== 全部 PASS ==" : "== FAILURES: " + failures + " ==");
        if (failures != 0) {
            System.exit(1);
        }
    }
}