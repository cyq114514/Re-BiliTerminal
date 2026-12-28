package com.RobinNotBad.BiliClient.service;

import java.util.HashMap;
import java.util.Map;

/**
 * Process-wide ownership for audio_cache_v2 CIDs. No disk, network or waiting on
 * another operation inside this monitor. Pins may be closed on a different thread
 * after native retirement; transient use leases cover actual file/response IO.
 */
final class AudioCacheOwnership {
    private final Map<Long, Entry> entries = new HashMap<>();
    private int totalPins;
    private boolean quarantined;

    private static final class Entry {
        final long cid;
        final Object writeLock = new Object();
        int pins, users;
        boolean reserved;
        Entry(long cid) { this.cid = cid; }
    }

    final class Lease implements AutoCloseable {
        private final Entry entry;
        private final boolean pin;
        private boolean closed;
        private Lease(Entry entry, boolean pin) {
            this.entry = entry;
            this.pin = pin;
        }

        /** Claim an in-flight operation from an actual, still-issued playback source. */
        Lease relatedUse() {
            synchronized (AudioCacheOwnership.this) {
                if (quarantined || !pin || closed || entries.get(entry.cid) != entry || entry.reserved) return null;
                entry.users++;
                return new Lease(entry, false);
            }
        }

        Object writeLock() { return entry.writeLock; }

        @Override public void close() {
            synchronized (AudioCacheOwnership.this) {
                if (closed) return;
                closed = true;
                if (entries.get(entry.cid) != entry) return;
                if (pin) {
                    entry.pins--;
                    totalPins--;
                } else entry.users--;
                discardEmpty(entry);
            }
        }
    }

    final class Reservation implements AutoCloseable {
        private final Entry entry;
        private boolean closed;
        private Reservation(Entry entry) { this.entry = entry; }
        @Override public void close() {
            synchronized (AudioCacheOwnership.this) {
                if (closed) return;
                closed = true;
                if (entries.get(entry.cid) == entry) {
                    entry.reserved = false;
                    discardEmpty(entry);
                }
            }
        }
    }

    synchronized Lease tryPin(long cid) { return acquire(cid, true); }

    synchronized Lease tryUse(long cid) { return acquire(cid, false); }

    private Lease acquire(long cid, boolean pin) {
        if (cid <= 0 || quarantined) return null;
        Entry e = entry(cid);
        if (e.reserved) return null;
        if (pin) {
            e.pins++;
            totalPins++;
        } else e.users++;
        return new Lease(e, pin);
    }

    /** Reserve only an unused CID; new claims either fall back or skip while reserved. */
    synchronized Reservation tryReserve(long cid) {
        if (cid <= 0 || quarantined) return null;
        Entry e = entry(cid);
        if (e.reserved || e.pins != 0 || e.users != 0) return null;
        e.reserved = true;
        return new Reservation(e);
    }

    synchronized boolean hasPins() { return totalPins != 0; }

    synchronized boolean isQuarantined() { return quarantined; }

    /**
     * If JNI retirement cannot be proven, no new cache claim/eviction is
     * authorized for this process. Existing claims may finish; new playback falls
     * back to the original direct path. Do not retain failed Source objects forever.
     */
    synchronized void quarantine() { quarantined = true; }

    private Entry entry(long cid) {
        Entry e = entries.get(cid);
        if (e == null) {
            e = new Entry(cid);
            entries.put(cid, e);
        }
        return e;
    }

    private void discardEmpty(Entry e) {
        if (!e.reserved && e.pins == 0 && e.users == 0 && entries.get(e.cid) == e)
            entries.remove(e.cid);
    }
}
