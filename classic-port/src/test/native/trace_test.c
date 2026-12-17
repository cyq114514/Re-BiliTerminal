/* SPDX-License-Identifier: LGPL-2.1-or-later */
#include "ff_classic_trace.h"
#include <assert.h>
#include <stdio.h>
static BcTrace t;
static void *write_trace(void *unused) {
    int i;
    (void)unused;
    for (i = 1; i < 200000; ++i) bc_packet(&t, 1, i, -i);
    return NULL;
}
int main(void) {
    pthread_t worker;
    int i;
    bc_init(&t);
    assert(bc_property(&t, BC_MAGIC, -1) == 0x42434331);
    bc_packet(&t, 1, 345, 765);
    assert(bc_property(&t, BC_LATCH, -1) == -1);
    bc_enable(&t, 1);
    assert(bc_property(&t, BC_LATCH, -1) == 1);
    assert(bc_property(&t, BC_VPTS, 0) == INT64_MIN);
    assert(bc_property(&t, BC_PACKETS, -1) == 0);
    bc_packet(&t, 0, 0, INT64_MIN);
    {
        uint64_t bits = UINT64_C(0x7ff8000000000001);
        double missing;
        memcpy(&missing, &bits, sizeof(missing));
        assert(bc_us(missing) == INT64_MIN);
        bits = UINT64_C(0xfff0000000000000);
        memcpy(&missing, &bits, sizeof(missing));
        assert(bc_us(missing) == INT64_MIN);
        assert(bc_us(1e300) == INT64_MIN);
    }
    bc_display(&t, 1, 0.25, INT64_MIN, bc_us(-0.25));
    bc_error(&t, -110);
    assert(bc_property(&t, BC_LATCH, -1) == 1);
    assert(bc_property(&t, BC_APTS, -1) == 0);
    assert(bc_property(&t, BC_ADTS, -1) == INT64_MIN);
    assert(bc_property(&t, BC_RENDERED, -1) == 250000);
    assert(bc_property(&t, BC_ACLOCK, -1) == INT64_MIN);
    assert(bc_property(&t, BC_VCLOCK, -1) == -250000);
    assert(bc_property(&t, BC_ERROR, -1) == -110);
    bc_seek(&t, 2);
    bc_display(&t, 1, 0.5, 400000, 500000);
    assert(bc_property(&t, BC_LATCH, -1) == 1);
    assert(bc_property(&t, BC_EPOCH, -1) == 1);
    assert(bc_property(&t, BC_RENDERED, -1) == INT64_MIN);
    assert(bc_property(&t, BC_APTS, -1) == INT64_MIN);
    assert(bc_property(&t, BC_ERROR, -1) == INT64_MIN);
    assert(pthread_create(&worker, NULL, write_trace, NULL) == 0);
    for (i = 0; i < 50000; ++i) {
        int64_t p;
        assert(bc_property(&t, BC_LATCH, -1) == 1);
        p = bc_property(&t, BC_VPTS, 0);
        assert(p == INT64_MIN || p == -bc_property(&t, BC_VDTS, 0));
    }
    assert(pthread_join(worker, NULL) == 0);
    bc_enable(&t, 0);
    assert(bc_property(&t, BC_APTS, -1) == -1);
    bc_destroy(&t);
    puts("PASS: native trace opt-in, missing timestamps, clock units, seek generation and concurrent latch");
}
