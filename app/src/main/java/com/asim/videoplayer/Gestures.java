package com.asim.videoplayer;

import android.annotation.SuppressLint;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;

/** Turns touches on the video into player actions. One touch does one thing only, decided by its first move. */
final class Gestures implements View.OnTouchListener {
    interface Actions {
        void tap();
        void doubleTap(float xPart); // 0 = left edge, 1 = right edge
        boolean holdStart();
        void holdEnd();
        void brightness(float delta); // parts of the screen height, up is positive
        void volume(float delta);
        boolean seekStart();
        void seekMove(float part); // part of the screen width since the start
        void seekEnd(boolean cancelled);
        void zoom(float factor, float dx, float dy);
    }

    private enum Mode { NONE, IGNORE, SEEK, BRIGHT, VOLUME, HOLD, ZOOM }

    private final Actions act;
    private final GestureDetector taps;
    private final ScaleGestureDetector pinch;
    private final int slop, edge;
    boolean locked;
    private Mode mode = Mode.NONE;
    private float x0, y0, lastY, focusX, focusY;
    private View view;

    Gestures(View v, Actions act) {
        this.act = act;
        view = v;
        slop = ViewConfiguration.get(v.getContext()).getScaledTouchSlop() * 2;
        edge = (int) (24 * v.getResources().getDisplayMetrics().density);
        taps = new GestureDetector(v.getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                act.tap();
                return true;
            }

            @Override public boolean onDoubleTap(MotionEvent e) {
                if (!locked) act.doubleTap(e.getX() / Math.max(1, view.getWidth()));
                return true;
            }

            @Override public void onLongPress(MotionEvent e) {
                if (!locked && mode == Mode.NONE && act.holdStart()) mode = Mode.HOLD;
            }
        });
        pinch = new ScaleGestureDetector(v.getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                if (locked || (mode != Mode.NONE && mode != Mode.ZOOM)) return false;
                mode = Mode.ZOOM;
                focusX = d.getFocusX();
                focusY = d.getFocusY();
                return true;
            }

            @Override public boolean onScale(ScaleGestureDetector d) {
                act.zoom(d.getScaleFactor(), d.getFocusX() - focusX, d.getFocusY() - focusY);
                focusX = d.getFocusX();
                focusY = d.getFocusY();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false); // double tap and drag must stay a double tap
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouch(View v, MotionEvent e) {
        view = v;
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            x0 = e.getX();
            y0 = lastY = e.getY();
            // Swipes from the screen edge belong to the system (status bar, back).
            boolean fromEdge = y0 < edge || y0 > v.getHeight() - edge || x0 < edge / 2f || x0 > v.getWidth() - edge / 2f;
            mode = fromEdge ? Mode.IGNORE : Mode.NONE;
        }
        pinch.onTouchEvent(e);
        taps.onTouchEvent(e);
        if (a == MotionEvent.ACTION_POINTER_DOWN && mode == Mode.NONE) mode = Mode.ZOOM;
        if (a == MotionEvent.ACTION_POINTER_UP && e.getActionIndex() == 0) {
            // The first finger left: go on with the second from here, without a jump.
            x0 += e.getX(1) - e.getX(0);
            y0 += e.getY(1) - e.getY(0);
            lastY = e.getY(1);
        }
        if (a == MotionEvent.ACTION_MOVE && !locked) move(e);
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            Mode m = mode;
            mode = Mode.NONE;
            if (m == Mode.SEEK) act.seekEnd(a == MotionEvent.ACTION_CANCEL);
            if (m == Mode.HOLD) act.holdEnd();
        }
        return true;
    }

    private void move(MotionEvent e) {
        float dx = e.getX() - x0, dy = e.getY() - y0;
        if (mode == Mode.NONE && Math.max(Math.abs(dx), Math.abs(dy)) > slop) {
            if (Math.abs(dx) > Math.abs(dy)) mode = act.seekStart() ? Mode.SEEK : Mode.IGNORE;
            else mode = x0 < view.getWidth() / 2f ? Mode.BRIGHT : Mode.VOLUME;
            x0 = e.getX(); // start from here, so the value does not jump by the slop
            lastY = e.getY();
            return;
        }
        float up = (lastY - e.getY()) / Math.max(1, view.getHeight());
        lastY = e.getY();
        if (mode == Mode.SEEK) act.seekMove((e.getX() - x0) / Math.max(1, view.getWidth()));
        else if (mode == Mode.BRIGHT) act.brightness(up);
        else if (mode == Mode.VOLUME) act.volume(up);
    }
}
