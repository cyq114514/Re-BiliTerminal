package com.RobinNotBad.BiliClient.activity.user;

import android.app.Activity;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.recyclerview.widget.RecyclerView;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

/** Layout corrections scoped to Watch Later, never to the shared list/card adapter. */
final class WatchLaterPageFit {
    private final Activity activity;
    private final RecyclerView list;
    private final TextView empty;
    private final LinearLayout filters;
    private final DisplayMetrics physical = new DisplayMetrics();
    private final Drawable[] emptyDecorations;
    private final int emptyDrawablePadding;
    private boolean fitted, compactRows, disposed, emptyTextScroll;
    private final RecyclerView.OnChildAttachStateChangeListener attachments =
            new RecyclerView.OnChildAttachStateChangeListener() {
                @Override public void onChildViewAttachedToWindow(@NonNull View child) {
                    child.post(() -> fitRow(child));
                }
                @Override public void onChildViewDetachedFromWindow(@NonNull View child) {}
            };
    private final RecyclerView.AdapterDataObserver changed = new RecyclerView.AdapterDataObserver() {
        @Override public void onChanged() { list.post(WatchLaterPageFit.this::fitRows); }
    };
    private final RecyclerView.Adapter<?> adapter;
    private final View.OnLayoutChangeListener initialLayout =
            (v,l,t,r,b,ol,ot,or,ob) -> v.post(this::fitPage);

    WatchLaterPageFit(Activity activity, RecyclerView list, TextView empty, LinearLayout filters) {
        this.activity = activity;
        this.list = list;
        this.empty = empty;
        this.filters = filters;
        activity.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
        emptyDecorations = empty.getCompoundDrawables();
        emptyDrawablePadding = empty.getCompoundDrawablePadding();
        adapter = list.getAdapter();
        if (adapter != null) adapter.registerAdapterDataObserver(changed);
        list.addOnChildAttachStateChangeListener(attachments);
        filters.addOnLayoutChangeListener(initialLayout);
        ((View)empty.getParent()).addOnLayoutChangeListener(initialLayout);
        list.post(this::fitPage);
    }

    private int px(int dp) { return Math.max(1, Math.round(dp * physical.density)); }

    private void fitPage() {
        if (disposed || fitted || filters.getWidth() <= 0 || !(empty.getParent() instanceof View)) return;
        int viewport = ((View)empty.getParent()).getHeight();
        if (viewport <= 0) return;
        fitted = true;
        // Use the original measured viewport once, not a threshold that flips back
        // and forth when compacting the filter increases the viewport.
        filters.removeOnLayoutChangeListener(initialLayout);
        if(empty.getParent() instanceof View)((View)empty.getParent()).removeOnLayoutChangeListener(initialLayout);
        int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        int largestLine = 0, totalText = 0;
        boolean horizontal = false;
        for (int i = 0; i < filters.getChildCount(); i++) {
            View view = filters.getChildAt(i);
            if (!(view instanceof TextView) || view.getVisibility() != View.VISIBLE) continue;
            TextView label = (TextView) view;
            largestLine = Math.max(largestLine, (int) Math.ceil(label.getPaint().getFontSpacing()));
            int need = (int) Math.ceil(Layout.getDesiredWidth(label.getText(), label.getPaint()));
            totalText += Math.max(px(36),need+2*px(6));
            if (need > label.getWidth() - label.getCompoundPaddingLeft()
                    - label.getCompoundPaddingRight()) horizontal = true;
        }
        compactRows = WatchLaterLayoutGeometry.needsCompactBand(viewport,slop,largestLine);
        if (compactRows) {
            // Retain the original 36dp physical touch floor and real font, but do
            // not multiply decorative vertical padding/minimum by UI zoom again.
            filters.setPadding(filters.getPaddingLeft(), px(2), filters.getPaddingRight(), px(2));
            for (int i = 0; i < filters.getChildCount(); i++) {
                View view = filters.getChildAt(i);
                if (!(view instanceof TextView)) continue;
                TextView label = (TextView) view;
                label.setMinHeight(px(36));
                label.setMinimumHeight(px(36));
                label.setPadding(label.getPaddingLeft(), px(2), label.getPaddingRight(), px(2));
            }
        }
        int left=filters.getPaddingLeft(),right=filters.getPaddingRight();
        if(ScreenProfile.isRoundScreen(activity)||ScreenProfile.isRoundUi(activity)){
            int[] xy=new int[2];filters.getLocationOnScreen(xy);
            int radius=RoundGeometry.radius(physical.widthPixels,physical.heightPixels)-1;
            int cy=physical.heightPixels/2,cx=physical.widthPixels/2;
            int dy=Math.max(Math.abs(xy[1]-cy),Math.abs(xy[1]+filters.getHeight()-cy));
            if(dy<radius){
                int half=(int)Math.floor(Math.sqrt((double)radius*radius-(double)dy*dy));
                int safeLeft=Math.max(left,cx-half-xy[0]);
                int safeRight=Math.max(right,xy[0]+filters.getWidth()-cx-half);
                // A too-short old layout must not shrink the new horizontal strip
                // below one actual translated label. Keep the existing inset and
                // let the text be moved to the safe center instead in that case.
                if(filters.getWidth()-safeLeft-safeRight>=Math.ceil(largestLine*3)){
                    left=safeLeft;right=safeRight;
                }
            }
            horizontal|=totalText>filters.getWidth()-left-right;
        }
        if(!horizontal)filters.setPadding(left,filters.getPaddingTop(),right,filters.getPaddingBottom());
        if (horizontal) {
            // Same filters/callbacks, but no marquee-truncated hit areas: expose
            // complete labels through a horizontal gesture instead.
            ViewGroup parent = (ViewGroup) filters.getParent();
            int index = parent.indexOfChild(filters);
            ViewGroup.LayoutParams outer = filters.getLayoutParams();
            parent.removeViewAt(index);
            HorizontalScrollView strip = new HorizontalScrollView(activity);
            strip.setHorizontalScrollBarEnabled(false);
            strip.setFillViewport(true);
            strip.setClipToPadding(true);
            strip.setPadding(left,0,right,0);
            filters.setPadding(0,filters.getPaddingTop(),0,filters.getPaddingBottom());
            parent.addView(strip, index, outer);
            filters.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            for (int i = 0; i < filters.getChildCount(); i++) {
                View view = filters.getChildAt(i);
                if (!(view instanceof TextView)) continue;
                TextView label = (TextView) view;
                label.setSingleLine(true);
                label.setEllipsize(null);
                label.setMinWidth(px(36));
                label.setPadding(px(6), label.getPaddingTop(), px(6), label.getPaddingBottom());
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) label.getLayoutParams();
                lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.weight = 0;
                label.setLayoutParams(lp);
            }
            strip.addView(filters);
        }
        fitRows();
        if (empty.isShown()) fitEmpty();
    }

    private void fitRows() {
        if (disposed || !compactRows) return;
        for (int i = 0; i < list.getChildCount(); i++) fitRow(list.getChildAt(i));
    }

    private void fitRow(View row) {
        if (disposed || !compactRows || row.getParent() != list
                || list.getChildViewHolder(row).getItemViewType() != 0) return;
        View cover = row.findViewById(R.id.img_cover);
        TextView title = row.findViewById(R.id.text_title);
        TextView duration = row.findViewById(R.id.text_duration);
        if (cover == null || title == null || !(cover.getLayoutParams() instanceof ConstraintLayout.LayoutParams)
                || !(cover.getParent() instanceof ConstraintLayout)) return;
        View constraint = (View)cover.getParent();
        if (!(constraint.getParent() instanceof LinearLayout)) return;
        View interior=(View)constraint.getParent();
        // Preserve the existing padding at physical density. Extra decorative
        // padding must not multiply again while the text itself remains scaled.
        if (interior.getPaddingLeft()!=px(10) || interior.getPaddingTop()!=px(8)) {
            interior.setPadding(px(10),px(8),px(10),px(8));
            row.post(() -> fitRow(row));
            return;
        }
        int width = constraint.getWidth();
        if (width <= 0) return;
        ConstraintLayout.LayoutParams lp = (ConstraintLayout.LayoutParams) cover.getLayoutParams();
        if (lp.width != 0 || lp.matchConstraintPercentWidth <= 0f) return;
        // Only give some cover width to a title that needs it. Keep the cover
        // ratio, duration badge, metadata, original title line cap and row owner.
        ViewGroup.MarginLayoutParams titleLp = (ViewGroup.MarginLayoutParams) title.getLayoutParams();
        if (titleLp.leftMargin != px(4)) { titleLp.leftMargin = px(4); title.setLayoutParams(titleLp); }
        boolean marginChanged=lp.rightMargin != px(4);
        if (marginChanged) lp.rightMargin = px(4);
        int gap = Math.max(0, titleLp.leftMargin) + Math.max(0, lp.rightMargin);
        int text = (int) Math.ceil(Layout.getDesiredWidth(title.getText(), title.getPaint()));
        int minCover = px(36);
        if (duration != null && duration.getVisibility() == View.VISIBLE) {
            minCover = Math.max(minCover, (int) Math.ceil(
                    Layout.getDesiredWidth(duration.getText(), duration.getPaint())) + px(4));
        }
        float fraction = WatchLaterLayoutGeometry.coverFraction(width,gap,text,
                title.getTextSize(),minCover);
        if (marginChanged || Math.abs(lp.matchConstraintPercentWidth - fraction) > .01f) {
            lp.matchConstraintPercentWidth = fraction;
            cover.setLayoutParams(lp);
        }
    }

    void fitEmpty() {
        empty.post(() -> {
            if (disposed || !empty.isShown() || !(empty.getParent() instanceof FrameLayout)) return;
            FrameLayout parent = (FrameLayout) empty.getParent();
            if (parent.getHeight() <= 0 || parent.getWidth() <= 0) return;
            if(emptyTextScroll){
                emptyTextScroll=false;
                empty.setMovementMethod(null);
                empty.setVerticalScrollBarEnabled(false);
                empty.setGravity(Gravity.CENTER);
            }
            empty.setCompoundDrawables(emptyDecorations[0], emptyDecorations[1],
                    emptyDecorations[2], emptyDecorations[3]);
            empty.setCompoundDrawablePadding(emptyDrawablePadding);
            if (placeEmpty(parent)) return;
            // Only the decorative icon is optional. The text, font and full
            // message never change because a small watch runs out of room.
            empty.setCompoundDrawables(null, null, null, null);
            empty.setCompoundDrawablePadding(0);
            if(!placeEmpty(parent)) enableEmptyScroll(parent);
        });
    }

    private boolean placeEmpty(FrameLayout parent) {
        int[] xy = new int[2];
        parent.getLocationOnScreen(xy);
        Rect frame = new Rect(xy[0], xy[1], xy[0]+parent.getWidth(), xy[1]+parent.getHeight());
        if (!frame.intersect(0, 0, physical.widthPixels, physical.heightPixels)) return false;
        Rect window = new Rect();
        parent.getWindowVisibleDisplayFrame(window);
        if (!frame.intersect(window)) return false;
        boolean round = ScreenProfile.isRoundScreen(activity) || ScreenProfile.isRoundUi(activity);
        int cx = physical.widthPixels / 2, cy = physical.heightPixels / 2;
        int radius = RoundGeometry.radius(physical.widthPixels, physical.heightPixels) - 1;
        int center = xy[0] + parent.getWidth()/2;
        int maxWidth = Math.min(2 * Math.min(center-frame.left, frame.right-center), parent.getWidth());
        int step = px(4), minWidth = Math.max(1, (int)Math.ceil(empty.getTextSize()));
        for (int width = maxWidth; width >= minWidth; width -= step) {
            empty.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int height = empty.getMeasuredHeight();
            if (height <= 0 || height > frame.height()) continue;
            int top=WatchLaterLayoutGeometry.emptyTop(frame.top,frame.bottom,center,width,height,
                    cx,cy,radius,round);
            if(top<0)continue;
            Rect box = new Rect(center-width/2, top, center-width/2+width, top+height);
            if (!frame.contains(box) || (round && RoundGeometry.maxCornerDepth(box,cx,cy,radius)>0)) continue;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams)empty.getLayoutParams();
            lp.width = width;
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.topMargin = top - xy[1];
            lp.bottomMargin = 0;
            empty.setLayoutParams(lp);
            return true;
        }
        return false;
    }

    private void enableEmptyScroll(FrameLayout parent) {
        int[] xy=new int[2];parent.getLocationOnScreen(xy);
        Rect frame=new Rect(xy[0],xy[1],xy[0]+parent.getWidth(),xy[1]+parent.getHeight());
        Rect window=new Rect();parent.getWindowVisibleDisplayFrame(window);
        if(!frame.intersect(window)||!frame.intersect(0,0,physical.widthPixels,physical.heightPixels))return;
        boolean round=ScreenProfile.isRoundScreen(activity)||ScreenProfile.isRoundUi(activity);
        int cx=physical.widthPixels/2,cy=physical.heightPixels/2,center=xy[0]+parent.getWidth()/2;
        int radius=RoundGeometry.radius(physical.widthPixels,physical.heightPixels)-1;
        int minimumLine=(int)Math.ceil(empty.getPaint().getFontSpacing());
        int best=0,bestWidth=0,bestTop=0,bestHeight=0;
        int maxWidth=2*Math.min(center-frame.left,frame.right-center);
        for(int width=maxWidth;width>=Math.ceil(empty.getTextSize());width-=px(4)){
            int top=frame.top,bottom=frame.bottom;
            if(round){
                int left=center-width/2;
                int dx=Math.max(Math.abs(left-cx),Math.abs(left+width-cx));
                if(dx>=radius)continue;
                int dy=(int)Math.floor(Math.sqrt((double)radius*radius-(double)dx*dx));
                top=Math.max(top,cy-dy);bottom=Math.min(bottom,cy+dy);
            }
            int height=bottom-top;
            if(height>=minimumLine && width*height>best){
                best=width*height;bestWidth=width;bestTop=top;bestHeight=height;
            }
        }
        if(best<=0)return;
        emptyTextScroll=true;
        empty.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        empty.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
        empty.setVerticalScrollBarEnabled(true);
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)empty.getLayoutParams();
        lp.width=bestWidth;lp.height=bestHeight;lp.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL;
        lp.topMargin=bestTop-xy[1];lp.bottomMargin=0;
        empty.setLayoutParams(lp);
    }

    void dispose() {
        disposed = true;
        filters.removeOnLayoutChangeListener(initialLayout);
        if(empty.getParent() instanceof View)((View)empty.getParent()).removeOnLayoutChangeListener(initialLayout);
        list.removeOnChildAttachStateChangeListener(attachments);
        if (adapter != null) adapter.unregisterAdapterDataObserver(changed);
    }
}
