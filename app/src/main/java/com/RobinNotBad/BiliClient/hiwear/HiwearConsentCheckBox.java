package com.RobinNotBad.BiliClient.hiwear;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import com.google.android.material.checkbox.MaterialCheckBox;

/** Only the two HiWear consent rows. Keep the ordinary Material checkbox when
 * the measured label column has room. On a very narrow scaled watch, preserve
 * native checked state, label font, theme tint and the whole row's touch target;
 * make the redundant indicator column compact rather than wrapping two CJK
 * characters per line past the actual viewport. */
public final class HiwearConsentCheckBox extends MaterialCheckBox {
    private Drawable ordinaryButton,ordinaryIcon;
    private boolean captured,compact;
    private int oldLeft,oldTop,oldRight,oldBottom,ordinaryHorizontal,compactSize;
    public HiwearConsentCheckBox(Context context,AttributeSet attrs){super(context,attrs);}

    // BEGIN HIWEAR CONSENT WIDTH (host-tested exact source)
    static boolean compactNeeded(int rowWidth,int ordinaryHorizontal,float fourGlyphs){
        return rowWidth>0&&ordinaryHorizontal>=0&&!Float.isNaN(fourGlyphs)&&!Float.isInfinite(fourGlyphs)&&fourGlyphs>0&&
                rowWidth-ordinaryHorizontal<fourGlyphs;
    }
    static int compactIndicatorWidth(int rowWidth,int minimumPhysical){
        if(rowWidth<=0||minimumPhysical<=0)return 0;
        // Keep a legible icon and cap its footprint so the full row remains
        // the native accessible touch target, not a tiny icon hit target.
        int cap=Math.max(1,rowWidth/5);
        return Math.min(cap,Math.max(minimumPhysical,rowWidth/6));
    }
    // END HIWEAR CONSENT WIDTH

    @Override protected void onMeasure(int widthSpec,int heightSpec){
        if(!captured){
            ordinaryButton=getButtonDrawable();ordinaryIcon=getButtonIconDrawable();
            oldLeft=getPaddingLeft();oldTop=getPaddingTop();oldRight=getPaddingRight();oldBottom=getPaddingBottom();
            ordinaryHorizontal=getCompoundPaddingLeft()+getCompoundPaddingRight();
            captured=true;
        }
        int row=MeasureSpec.getMode(widthSpec)==MeasureSpec.UNSPECIFIED?0:MeasureSpec.getSize(widthSpec);
        // The labels are Chinese; compare actual font advance, not model/density
        // or a guessed text size. Four ideographs allow normal wrapping.
        float minimumLabel=getPaint().measureText("本机登录");
        boolean useCompact=compactNeeded(row,ordinaryHorizontal,minimumLabel);
        if(useCompact){
            DisplayMetrics physical=new DisplayMetrics();
            WindowManager wm=(WindowManager)getContext().getSystemService(Context.WINDOW_SERVICE);
            if(wm!=null)wm.getDefaultDisplay().getRealMetrics(physical);
            int minimum=Math.max(12,Math.round(12f*physical.density));
            int size=compactIndicatorWidth(row,minimum);
            if(!compact||size!=compactSize){
                // Material 1.9 can split its square and tick into separate drawables.
                // Keep them intact for restoration; the compact native button
                // draws an explicit tick using the very same CompoundButton state.
                compact=true;compactSize=size;
                setButtonIconDrawable(null);
                setButtonDrawable(new CompactIndicator(this,size));
                setPadding(0,oldTop,0,oldBottom);
            }
        }else if(compact){
            compact=false;compactSize=0;
            setButtonDrawable(ordinaryButton);setButtonIconDrawable(ordinaryIcon);
            setPadding(oldLeft,oldTop,oldRight,oldBottom);
        }
        super.onMeasure(widthSpec,heightSpec);
    }

    @Override public void setButtonTintList(ColorStateList tint){
        super.setButtonTintList(tint);if(compact)invalidate();
    }
    public boolean usesCompactIndicator(){return compact;}

    /** A single native stateful checkbox icon; text and checked accessibility
     * remain on MaterialCheckBox. Material's existing buttonTint applies to
     * this drawable, including disabled and checked colors. */
    private static final class CompactIndicator extends Drawable {
        private final int size;
        private final HiwearConsentCheckBox owner;
        private int alpha=255;
        private boolean filtered;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box=new RectF();
        private boolean checked;
        CompactIndicator(HiwearConsentCheckBox owner,int size){this.owner=owner;this.size=size;}
        @Override public int getIntrinsicWidth(){return size;}
        @Override public int getIntrinsicHeight(){return size;}
        @Override public boolean isStateful(){return true;}
        @Override protected boolean onStateChange(int[] state){
            boolean next=false;for(int item:state)if(item==android.R.attr.state_checked)next=true;
            checked=next;invalidateSelf();return true;
        }
        @Override public void draw(Canvas canvas){
            Rect b=getBounds();float side=Math.min(b.width(),b.height());
            if(side<=0)return;
            float margin=side*.16f,x=b.exactCenterX(),y=b.exactCenterY(),half=side/2-margin;
            box.set(x-half,y-half,x+half,y+half);
            ColorStateList tint=owner.getButtonTintList();
            // On KitKat AppCompat may tint through a color filter. Avoid
            // multiplying that same state tint alpha twice.
            int color=filtered?Color.WHITE:tint==null?owner.getCurrentTextColor():
                    tint.getColorForState(getState(),owner.getCurrentTextColor());
            paint.setColor(color);paint.setAlpha(Color.alpha(color)*alpha/255);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1f,side*.085f));
            paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
            canvas.drawRoundRect(box,side*.08f,side*.08f,paint);
            if(checked){
                // An interior tick, not a color-only consent distinction.
                canvas.drawLine(x-half*.58f,y,x-half*.16f,y+half*.42f,paint);
                canvas.drawLine(x-half*.16f,y+half*.42f,x+half*.60f,y-half*.49f,paint);
            }
        }
        @Override public void setAlpha(int alpha){this.alpha=alpha;invalidateSelf();}
        @Override public void setColorFilter(ColorFilter filter){filtered=filter!=null;paint.setColorFilter(filter);invalidateSelf();}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
}
