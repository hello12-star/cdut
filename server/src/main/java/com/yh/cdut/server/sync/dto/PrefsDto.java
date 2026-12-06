package com.yh.cdut.server.sync.dto;

public record PrefsDto(
        String themeMode,
        boolean showWeekend,
        boolean showOverdue,
        boolean webViewDark,
        String queryOrder,
        double courseAlpha,
        double courseTextScale,
        double courseLineScale,
        boolean infiniteWheel,
        boolean autoRefreshLogin,
        boolean colorfulCourses,
        String termStartMonday,
        boolean reminderEnabled,
        int reminderHour,
        int reminderMinute
) {

    public static PrefsDto defaults() {
        return new PrefsDto(
                "system", false, false, false, "", 1.0, 1.0, 1.0,
                true, false, true, null, false, 22, 0);
    }
}
