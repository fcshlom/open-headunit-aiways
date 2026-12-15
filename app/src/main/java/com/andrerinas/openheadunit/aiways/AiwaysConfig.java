package com.andrerinas.openheadunit.aiways;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Backend settings handed over by the Aiways launcher (its HeadunitLink broadcast, see
 * {@link AiwaysConfigReceiver}): server URL, API key and the T-Box clock correction. Nothing is
 * entered on this app; until the launcher has sent them, updates and log uploads wait.
 */
public final class AiwaysConfig {
    public static final String DEFAULT_URL = "https://aiways.fcshlom.com";
    private static final String PREFS = "aiways_backend";

    private static volatile long clockOffsetMs;

    private AiwaysConfig() {
    }

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * Frame rate this unit asks the phone for. The decoder and the screen never showed more than
     * about 30 fps anyway (29-30 fps decoded, 22 fps displayed), so 60 only doubled the phone's
     * encoder and Wi-Fi load. On 9, 13 and 15 December the phone fell to 13-16 fps with frames
     * 3-8 s late, which made map taps answer about 5 s late.
     */
    static final int FRAME_RATE = 30;

    /** Bump to apply {@link #FRAME_RATE} once more over a value the user picked in Settings. */
    private static final int FRAME_RATE_MIGRATION = 1;

    /** Called once from App.onCreate: the last offset the launcher sent, until it sends again. */
    public static void load(Context context) {
        clockOffsetMs = prefs(context).getLong("clock_offset_ms", 0L);
    }

    /**
     * Writes {@link #FRAME_RATE} into the regular video setting once, so Settings still shows it
     * and can still change it afterwards. Called from App.onCreate after the day log is up, so the
     * line reaches the day file.
     */
    public static void applyFrameRateOnce(Context context) {
        SharedPreferences p = prefs(context);
        if (p.getInt("frame_rate_migration", 0) >= FRAME_RATE_MIGRATION) return;
        try {
            com.andrerinas.openheadunit.utils.Settings settings =
                    new com.andrerinas.openheadunit.utils.Settings(context.getApplicationContext());
            int before = settings.getFpsLimit();
            settings.setFpsLimit(FRAME_RATE);
            p.edit().putInt("frame_rate_migration", FRAME_RATE_MIGRATION).apply();
            com.andrerinas.openheadunit.utils.AppLog.i(
                    "AiwaysConfig: video frame rate set to %d fps (was %d)", FRAME_RATE, before);
        } catch (Exception e) {
            com.andrerinas.openheadunit.utils.AppLog.w(
                    "AiwaysConfig: could not set the video frame rate: %s", String.valueOf(e.getMessage()));
        }
    }

    static void store(Context context, String url, String key, boolean clockCorrected, long offsetMs) {
        SharedPreferences.Editor e = prefs(context).edit()
                .putString("url", url == null || url.trim().length() == 0 ? DEFAULT_URL : url.trim())
                .putString("key", key == null ? "" : key.trim());
        if (clockCorrected) {
            e.putLong("clock_offset_ms", offsetMs);
            clockOffsetMs = offsetMs;
        }
        e.apply();
    }

    static String url(Context context) {
        return prefs(context).getString("url", DEFAULT_URL).replaceAll("/+$", "");
    }

    static String key(Context context) {
        return prefs(context).getString("key", "");
    }

    static boolean configured(Context context) {
        return key(context).length() > 0;
    }

    /** Whether the launcher has sent a T-Box clock correction (TLS needs the real date). */
    static boolean clockKnown(Context context) {
        return prefs(context).contains("clock_offset_ms");
    }

    /** Real time: the head unit's clock is often years off (seen: 2019-01-01). */
    public static long now() {
        return System.currentTimeMillis() + clockOffsetMs;
    }
}
