package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class LegacyUgcMirrorTest {
    static final String A = "https://a.bilivideo.com/trial.mp4";
    static final String B = "https://b.bilivideo.com/file?sign=A%2Bb%2f%3D";
    @Test public void firstDistinctApprovedCandidateIsUsedOnlyOncePerSource() {
        LegacyUgcMirror m = new LegacyUgcMirror();
        List<String> routes = Arrays.asList(A,A,null,"https://outside.invalid/file",B);
        m.bind(A,routes);
        assertEquals(B, m.take(A)); assertTrue(m.isMirror(B)); assertFalse(m.isMirror(A));
        assertNull(m.take(A)); assertNull(m.take(B));
        m.bind(A,routes); assertFalse(m.isMirror(B)); assertEquals(B,m.take(A));
    }
    @Test public void rejectsNewRepresentationWithoutMatchingPrimaryAndUnsafeBackups() {
        LegacyUgcMirror m = new LegacyUgcMirror();
        m.bind(A,Arrays.asList(A,B));
        assertNull(m.take("https://another.bilivideo.com/new.mp4"));
        m.bind(B,Arrays.asList(A,B));
        assertNull(m.take(B));
        m.bind(A,Arrays.asList(A,"http://b.bilivideo.com/file","https://user@b.bilivideo.com/f",
                "https://b.bilivideo.com.untrusted.invalid/f","https://b.bilivideo.com/f#frag")); assertNull(m.take(A));
        m.bind(A,Collections.singletonList(A)); assertNull(m.take(A)); m.bind(A,null); assertNull(m.take(A));
    }
}
