package com.RobinNotBad.BiliClient.ui;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;

/** Bounded, failure-only observations of the existing first audio settings label reads.
 * No authority for input, timing, test result, or a replacement glyph. */
final class SortEntryTrace {
    enum Missing { NOT_READ, UNAVAILABLE, NO_VIEW, FOCUS_LOST, NO_VISIBLE_BOUNDS, GLYPH_REJECTED, PRESENT }
    enum Outcome { BEFORE_MISSING, FRAME_MISSING, WINDOW_CHANGED, AFTER_MISSING, GEOMETRY_CHANGED,
        MASK_CHANGED, SCORE_REJECTED, MATCH, STABLE }
    enum FrameSource { NONE, RETAINED_SAMPLE, UNBOUND_RETAINED, UNBOUND_FALLBACK, UNBOUND_SAVE_FAILED }
    // Only this trace's fixed, bounded serialization; never a frame or View.
    static final class Observation {
        private final String row;
        private Observation(String row){this.row=row;}
    }
    static final class Sample {
        final Missing reason;
        final Object view;
        final int[] geometry;
        Sample(Missing reason,Object view,int... geometry) {
            this.reason=reason;this.view=view;this.geometry=geometry;
        }
        String fields() {
            StringBuilder s=new StringBuilder(reason.name());
            for(int i=0;i<Math.min(16,geometry.length);i++) {
                int n=geometry[i];
                s.append(',').append(n>=-2048&&n<=2048?Integer.toString(n):"NA");
            }
            return s.toString();
        }
    }
    static final Sample NOT_READ=new Sample(Missing.NOT_READ,null);
    static final Sample UNAVAILABLE=new Sample(Missing.UNAVAILABLE,null);
    static boolean admitted(int api,boolean watch,boolean round,int w,int h,int dpi,float scale,boolean legacy) {
        return api==30&&watch&&round&&w==384&&h==384&&dpi==320&&scale==1f&&!legacy;
    }
    static Outcome outcome(boolean before,boolean frame,boolean sameWindow,boolean after,
            boolean sameGeometry,boolean sameGlyph,boolean match,boolean stable) {
        if(!before)return Outcome.BEFORE_MISSING;
        if(!frame)return Outcome.FRAME_MISSING;
        if(!sameWindow)return Outcome.WINDOW_CHANGED;
        if(!after)return Outcome.AFTER_MISSING;
        if(!sameGeometry)return Outcome.GEOMETRY_CHANGED;
        if(!sameGlyph)return Outcome.MASK_CHANGED;
        if(!match)return Outcome.SCORE_REJECTED;
        return stable?Outcome.STABLE:Outcome.MATCH;
    }
    private final List<String> first=new ArrayList<>(8);
    private final ArrayDeque<String> last=new ArrayDeque<>(8);
    private final int[] counts=new int[Outcome.values().length];
    private int total;
    private boolean lost;
    void unavailable(){lost=true;}
    Observation observe(Outcome outcome,int window,int after,Sample before,Sample later) {
        total++;counts[outcome.ordinal()]++;
        String identity=before.view==null||later.view==null?"NA":before.view==later.view?"SAME":"CHANGED";
        String record="n="+total+" result="+outcome.name()+" window="+bounded(window)
                +" after="+bounded(after)+" identity="+identity+" before="+before.fields()+" afterSample="+later.fields();
        if(first.size()<8)first.add(record);
        else {if(last.size()==8)last.removeFirst();last.addLast(record);}
        return new Observation(record);
    }
    private static String bounded(int n){return n>=-1&&n<=1000000?Integer.toString(n):"NA";}
    List<String> report(){return report(FrameSource.NONE,null);}
    List<String> report(FrameSource source,Observation retained) {
        StringBuilder header=new StringBuilder("SORT_ENTRY_V1 audio100 main round384 dpi320 diagnostic_only=true post_glyph_observation=true total=")
                .append(total).append(" omitted=").append(total-first.size()-last.size()).append(" lost=").append(lost);
        for(Outcome o:Outcome.values())header.append(' ').append(o.name()).append('=').append(counts[o.ordinal()]);
        if(source==FrameSource.RETAINED_SAMPLE&&retained==null)source=FrameSource.UNBOUND_RETAINED;
        header.append(" frame_source=").append(source.name());
        // Preserve the exact retained row even if the first/last bounded ring
        // omitted that iteration. Never attach an observation to fallback or failed saves.
        if(source==FrameSource.RETAINED_SAMPLE)header.append(" frame_observation={").append(retained.row).append('}');
        List<String> lines=new ArrayList<>(17);lines.add(header.toString());lines.addAll(first);lines.addAll(last);return lines;
    }
}
