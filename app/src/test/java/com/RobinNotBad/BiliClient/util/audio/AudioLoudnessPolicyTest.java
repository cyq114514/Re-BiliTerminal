package com.RobinNotBad.BiliClient.util.audio;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 响度增强纯策略单测。 */
public class AudioLoudnessPolicyTest {
    @Test
    public void basePercentDoesNotBoost() {
        assertEquals(0, AudioLoudnessPolicy.boostMillibels(0));
        assertEquals(0, AudioLoudnessPolicy.boostMillibels(100));
        assertEquals(100, AudioLoudnessPolicy.BASE_PERCENT);
    }

    @Test
    public void presetPercentagesMapToMillibels() {
        assertEquals(1750, AudioLoudnessPolicy.boostMillibels(125));
        assertEquals(3500, AudioLoudnessPolicy.boostMillibels(150));
        assertEquals(700, AudioLoudnessPolicy.boostMillibels(110));
    }

    @Test
    public void clampsAndNormalizesToSupportedPresets() {
        assertEquals(150, AudioLoudnessPolicy.clampPercent(999));
        assertEquals(0, AudioLoudnessPolicy.clampPercent(-5));
        assertEquals(3500, AudioLoudnessPolicy.boostMillibels(999));

        assertEquals(100, AudioLoudnessPolicy.normalizePercent(0));
        assertEquals(100, AudioLoudnessPolicy.normalizePercent(130));
        assertEquals(125, AudioLoudnessPolicy.normalizePercent(125));
        assertEquals(150, AudioLoudnessPolicy.normalizePercent(150));
        assertEquals(150, AudioLoudnessPolicy.normalizePercent(200));
    }
}