package net.minecraft.world.level.storage;

import java.util.Locale;
import net.minecraft.CrashReportCategory;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelHeightAccessor;

public interface ServerLevelData extends WritableLevelData {
    String getLevelName();

    @Override
    default void fillCrashReportCategory(final CrashReportCategory category, final LevelHeightAccessor levelHeightAccessor) {
        WritableLevelData.super.fillCrashReportCategory(category, levelHeightAccessor);
        category.setDetail("Level name", this::getLevelName);
        category.setDetail(
            "Level game mode",
            () -> String.format(
                Locale.ROOT,
                "Game mode: %s (ID %d). Hardcore: %b. Commands: %b",
                this.getGameType().getName(),
                this.getGameType().getId(),
                this.isHardcore(),
                this.isAllowCommands()
            )
        );
    }

    GameType getGameType();

    boolean isInitialized();

    void setInitialized(boolean initialized);

    boolean isAllowCommands();

    void setAllowCommands(boolean allowCommands);

    void setGameType(GameType gameType);

    void setGameTime(final long time);

    /**
     * 🔧 MCRe「256bit 坐标」：坐标窗口锚点 X（十进制字符串；null = 无窗口 ⇒ 恒等窗口）。
     *
     * <p>default 实现 ⇒ 派生世界（{@code DerivedLevelData}）与旧存档零破坏。
     */
    default String coordinateWindowAnchorX() {
        return null;
    }

    /** 🔧 MCRe「256bit 坐标」：坐标窗口锚点 Z（十进制字符串；null = 无窗口）。 */
    default String coordinateWindowAnchorZ() {
        return null;
    }

    /** 🔧 MCRe「256bit 坐标」：写入坐标窗口锚点（十进制字符串；null = 清除窗口）。 */
    default void setCoordinateWindowAnchor(final String x, final String z) {
    }
}