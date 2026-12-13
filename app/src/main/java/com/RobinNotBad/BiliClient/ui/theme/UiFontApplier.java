package com.RobinNotBad.BiliClient.ui.theme;

import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.WeakHashMap;

/** Main-thread-only observer for opted-in native text; no traversal on the system-font path. */
public final class UiFontApplier {
    private static final WeakHashMap<TextView, Applied> ORIGINAL = new WeakHashMap<>();
    private static final WeakHashMap<RecyclerView, Boolean> BOUND = new WeakHashMap<>();

    private static final RecyclerView.OnChildAttachStateChangeListener ROW_ATTACH =
            new RecyclerView.OnChildAttachStateChangeListener() {
                @Override public void onChildViewAttachedToWindow(@NonNull View view) {
                    apply(view);
                }

                @Override public void onChildViewDetachedFromWindow(@NonNull View view) {}
            };

    private UiFontApplier() {}

    private static final class Applied {
        final Typeface original;
        final Typeface replacement;

        Applied(Typeface original, Typeface replacement) {
            this.original = original;
            this.replacement = replacement;
        }
    }

    public static void apply(View root) {
        Typeface[] faces = UiFontStore.getFaces();
        if (root == null || (faces == null && ORIGINAL.isEmpty())) return;
        visit(root, faces);
    }

    private static void visit(View view, Typeface[] faces) {
        if (view instanceof TextView && !(view instanceof EditText)) {
            TextView label = (TextView) view;
            Typeface current = label.getTypeface();
            Applied applied = ORIGINAL.get(label);
            if (faces == null) {
                if (applied != null) {
                    if (current == applied.replacement) label.setTypeface(applied.original);
                    ORIGINAL.remove(label);
                }
            } else {
                Typeface original = applied != null && current == applied.replacement
                        ? applied.original : current;
                // Keep deliberately distinct typefaces (icon font, monospace, etc.).
                int style = original == null ? Typeface.NORMAL : original.getStyle();
                if (original == null || Typeface.defaultFromStyle(style).equals(original)
                        || Typeface.create("sans-serif", style).equals(original)) {
                    Typeface replacement = faces[style & Typeface.BOLD_ITALIC];
                    if (current != replacement) {
                        ORIGINAL.put(label, new Applied(original, replacement));
                        label.setTypeface(replacement);
                    }
                }
            }
        }
        if (view instanceof RecyclerView && faces != null) {
            RecyclerView list = (RecyclerView) view;
            if (!BOUND.containsKey(list)) {
                BOUND.put(list, Boolean.TRUE);
                list.addOnChildAttachStateChangeListener(ROW_ATTACH);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) visit(group.getChildAt(i), faces);
        }
    }
}
