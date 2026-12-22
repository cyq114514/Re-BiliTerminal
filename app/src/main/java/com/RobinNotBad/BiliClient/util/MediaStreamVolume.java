package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.media.AudioManager;

/** A validated STREAM_MUSIC reading. Null means the system service is unavailable, not mute. */
public final class MediaStreamVolume {
    private final AudioManager service;
    public final int level;
    public final int max;

    private MediaStreamVolume(AudioManager service, int level, int max) {
        this.service = service;
        this.level = level;
        this.max = max;
    }

    public int percent() {
        return Math.round(level * 100f / max);
    }

    public static MediaStreamVolume read(Context context) {
        if (context == null) return null;
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return null;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if (max <= 0) return null;
            int current = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (current < 0 || current > max) return null;
            return new MediaStreamVolume(am, current, max);
        } catch (RuntimeException unavailable) {
            // AudioService can return an exception in its Binder reply, including an OEM NPE.
            return null;
        }
    }

    /** Never calculate a write from a guessed level. Fixed-volume policies may ignore a setter. */
    public static MediaStreamVolume step(Context context, int steps) {
        MediaStreamVolume from = read(context);
        if (from == null) return null;
        return from.apply((int) Math.max(0L, Math.min(from.max, (long) from.level + steps)));
    }

    /** Apply against this reading; report success only if the requested level is confirmed. */
    public MediaStreamVolume apply(int target) {
        target = Math.max(0, Math.min(max, target));
        if (target == level) return this;
        try {
            service.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
            int actual = service.getStreamVolume(AudioManager.STREAM_MUSIC);
            return actual == target ? new MediaStreamVolume(service, actual, max) : null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }
}
