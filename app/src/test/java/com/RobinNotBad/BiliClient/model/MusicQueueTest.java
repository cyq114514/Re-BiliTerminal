package com.RobinNotBad.BiliClient.model;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class MusicQueueTest {

    private static AudioSong song(long sid) {
        AudioSong s = new AudioSong();
        s.sid = sid;
        s.title = "song" + sid;
        return s;
    }

    @Test
    public void moveWrapsAndIndexLookupWorks() {
        MusicQueue queue = MusicQueue.get();
        List<AudioSong> songs = new ArrayList<>();
        songs.add(song(1));
        songs.add(song(2));
        songs.add(song(3));
        queue.setQueue(songs, 1);
        assertEquals(3, queue.size());
        assertEquals(2L, queue.current().sid);
        assertEquals(2, queue.indexOfSid(3));
        assertEquals(-1, queue.indexOfSid(999));
        assertEquals(3L, queue.move(1).sid);
        assertEquals(1L, queue.move(1).sid);
        assertEquals(3L, queue.move(-1).sid);
    }

    @Test
    public void singleModeReplacesQueueAndEmptyQueueIsSafe() {
        MusicQueue queue = MusicQueue.get();
        queue.setSingle(song(99));
        assertEquals(1, queue.size());
        assertSame(queue.get(0), queue.current());
        assertEquals(99L, queue.move(5).sid);
        queue.setQueue(new ArrayList<AudioSong>(), 3);
        assertEquals(0, queue.size());
        assertNull(queue.current());
        assertNull(queue.move(1));
    }
}
