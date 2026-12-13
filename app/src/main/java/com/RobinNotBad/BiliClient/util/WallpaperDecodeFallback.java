package com.RobinNotBad.BiliClient.util;

/** Prefer the chosen library slot, but use the legacy wallpaper if real decoding fails. */
final class WallpaperDecodeFallback {
    interface Decoder<T> {
        T decode(int slot);
    }

    static final class Result<T> {
        final int slot;
        final T value;

        Result(int slot, T value) {
            this.slot = slot;
            this.value = value;
        }
    }

    private WallpaperDecodeFallback() {}

    static <T> Result<T> decode(int selectedSlot, Decoder<T> decoder) {
        if (selectedSlot != WallpaperRotation.ORIGINAL) {
            try {
                T selected = decoder.decode(selectedSlot);
                if (selected != null) return new Result<>(selectedSlot, selected);
            } catch (RuntimeException | OutOfMemoryError ignored) {
                // Unreadable library files must not prevent trying the original.
            }
        }
        return new Result<>(WallpaperRotation.ORIGINAL, decoder.decode(WallpaperRotation.ORIGINAL));
    }
}
