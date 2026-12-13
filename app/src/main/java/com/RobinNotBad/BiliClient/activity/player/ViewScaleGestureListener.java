package com.RobinNotBad.BiliClient.activity.player;

import android.view.View;

public class ViewScaleGestureListener extends com.RobinNotBad.BiliClient.activity.player.ScaleGestureDetector.SimpleOnScaleGestureListener {

    private final View view;
    private final Runnable onBoundary;
    private final ZoomBoundaryFeedback boundaryFeedback = new ZoomBoundaryFeedback();
    public boolean scaling;
    public boolean can_reset;

    public ViewScaleGestureListener(View view) {
        this(view, null);
    }

    public ViewScaleGestureListener(View view, Runnable onBoundary) {
        this.view = view;
        this.onBoundary = onBoundary;
    }

    @Override
    public boolean onScale(ScaleGestureDetector detector) {
        if (view == null || view.getVisibility() == View.GONE) {
            return false;
        }
        float scaleFactor = detector.getScaleFactor();

        float currentScale = view.getScaleX();
        float rawScale = currentScale * scaleFactor;
        float newScale = Math.max(1f, Math.min(5f, rawScale));
        view.setScaleX(newScale);
        view.setScaleY(newScale);

        can_reset = newScale != 1.0f;
        if (onBoundary != null && boundaryFeedback.shouldPulse(rawScale, 1f, 5f)) onBoundary.run();
        return true;
    }

    @Override
    public boolean onScaleBegin(ScaleGestureDetector detector) {
        scaling = true;
        boundaryFeedback.reset();
        return super.onScaleBegin(detector);
    }

    @Override
    public void onScaleEnd(ScaleGestureDetector detector) {
        scaling = false;
        super.onScaleEnd(detector);
    }
}

