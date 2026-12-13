package com.RobinNotBad.BiliClient.activity.video;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MovieSearchPolicyTest {
    @Test
    public void trustsNumericTypeWhenPresent() {
        assertTrue(MovieSearchPolicy.isMovie(2, ""));
        assertFalse(MovieSearchPolicy.isMovie(5, "电影"));
        assertFalse(MovieSearchPolicy.isMovie(1, ""));
    }

    @Test
    public void requiresExactLabelWhenTypeIsAbsent() {
        assertTrue(MovieSearchPolicy.isMovie(null, "电影"));
        assertFalse(MovieSearchPolicy.isMovie(null, "纪录片"));
        assertFalse(MovieSearchPolicy.isMovie(null, null));
    }
}
