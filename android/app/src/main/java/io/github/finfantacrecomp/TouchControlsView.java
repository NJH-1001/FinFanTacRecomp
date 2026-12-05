package io.github.finfantacrecomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import org.libsdl.app.SDLActivity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * On-screen PlayStation pad drawn over the game surface.
 *
 * Presses are delivered to SDL as the keyboard keys of the shipped
 * keybinds.ini player-1 layout (W/A/S/D, J/K/U/I, Q/E, 1/3, Return,
 * Backspace), so the runtime's normal keyboard binding path handles them.
 * A physical controller or keyboard keeps working alongside it.
 */
final class TouchControlsView extends View {
    private static final int UP = KeyEvent.KEYCODE_W;
    private static final int DOWN = KeyEvent.KEYCODE_S;
    private static final int LEFT = KeyEvent.KEYCODE_A;
    private static final int RIGHT = KeyEvent.KEYCODE_D;
    private static final int CROSS = KeyEvent.KEYCODE_J;
    private static final int CIRCLE = KeyEvent.KEYCODE_K;
    private static final int SQUARE = KeyEvent.KEYCODE_U;
    private static final int TRIANGLE = KeyEvent.KEYCODE_I;
    private static final int L1 = KeyEvent.KEYCODE_Q;
    private static final int R1 = KeyEvent.KEYCODE_E;
    private static final int L2 = KeyEvent.KEYCODE_1;
    private static final int R2 = KeyEvent.KEYCODE_3;
    private static final int START = KeyEvent.KEYCODE_ENTER;
    private static final int SELECT = KeyEvent.KEYCODE_DEL;

    private enum Shape { CROSS, CIRCLE, SQUARE, TRIANGLE, LABEL }

    private static final class Button {
        final int key;
        final Shape shape;
        final String label;
        final RectF bounds = new RectF();
        final boolean round;

        Button(int key, Shape shape, String label, boolean round) {
            this.key = key;
            this.shape = shape;
            this.label = label;
            this.round = round;
        }

        boolean hit(float x, float y, float slop) {
            if (round) {
                float cx = bounds.centerX();
                float cy = bounds.centerY();
                float r = bounds.width() / 2f + slop;
                float dx = x - cx;
                float dy = y - cy;
                return dx * dx + dy * dy <= r * r;
            }
            return x >= bounds.left - slop && x <= bounds.right + slop
                    && y >= bounds.top - slop && y <= bounds.bottom + slop;
        }
    }

    private final List<Button> buttons = new ArrayList<>();
    private final Set<Integer> held = new HashSet<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressedFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float padCx;
    private float padCy;
    private float padR;

    TouchControlsView(Context context) {
        super(context);
        setFocusable(false);
        fill.setColor(0x40FFFFFF);
        pressedFill.setColor(0x90FFFFFF);
        stroke.setColor(0xB0FFFFFF);
        stroke.setStyle(Paint.Style.STROKE);
        text.setColor(0xD0FFFFFF);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);

        buttons.add(new Button(TRIANGLE, Shape.TRIANGLE, null, true));
        buttons.add(new Button(CIRCLE, Shape.CIRCLE, null, true));
        buttons.add(new Button(CROSS, Shape.CROSS, null, true));
        buttons.add(new Button(SQUARE, Shape.SQUARE, null, true));
        buttons.add(new Button(L1, Shape.LABEL, "L1", false));
        buttons.add(new Button(L2, Shape.LABEL, "L2", false));
        buttons.add(new Button(R1, Shape.LABEL, "R1", false));
        buttons.add(new Button(R2, Shape.LABEL, "R2", false));
        buttons.add(new Button(SELECT, Shape.LABEL, "SELECT", false));
        buttons.add(new Button(START, Shape.LABEL, "START", false));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float unit = Math.min(w, h) / 10f;
        float edge = unit * 0.5f;
        stroke.setStrokeWidth(Math.max(2f, unit * 0.06f));
        text.setTextSize(unit * 0.34f);

        padR = unit * 1.7f;
        padCx = edge + padR;
        padCy = h - edge - padR;

        float faceR = unit * 0.62f;
        float faceSpread = unit * 1.15f;
        float faceCx = w - edge - faceSpread - faceR;
        float faceCy = h - edge - faceSpread - faceR;
        place(TRIANGLE, faceCx, faceCy - faceSpread, faceR);
        place(CROSS, faceCx, faceCy + faceSpread, faceR);
        place(SQUARE, faceCx - faceSpread, faceCy, faceR);
        place(CIRCLE, faceCx + faceSpread, faceCy, faceR);

        float sw = unit * 1.5f;
        float sh = unit * 0.7f;
        rect(L2, edge, edge, sw, sh);
        rect(L1, edge, edge + sh + unit * 0.25f, sw, sh);
        rect(R2, w - edge - sw, edge, sw, sh);
        rect(R1, w - edge - sw, edge + sh + unit * 0.25f, sw, sh);

        float mw = unit * 1.6f;
        float mh = unit * 0.55f;
        rect(SELECT, w / 2f - mw - unit * 0.2f, h - edge - mh, mw, mh);
        rect(START, w / 2f + unit * 0.2f, h - edge - mh, mw, mh);
    }

    private Button find(int key) {
        for (Button b : buttons) if (b.key == key) return b;
        throw new IllegalArgumentException("no button " + key);
    }

    private void place(int key, float cx, float cy, float r) {
        find(key).bounds.set(cx - r, cy - r, cx + r, cy + r);
    }

    private void rect(int key, float x, float y, float w, float h) {
        find(key).bounds.set(x, y, x + w, y + h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        // D-pad: four arms around a hub.
        float arm = padR * 0.36f;
        for (int dir = 0; dir < 4; dir++) {
            int key = dir == 0 ? UP : dir == 1 ? RIGHT : dir == 2 ? DOWN : LEFT;
            RectF r = new RectF();
            switch (dir) {
                case 0: r.set(padCx - arm, padCy - padR, padCx + arm, padCy - arm); break;
                case 1: r.set(padCx + arm, padCy - arm, padCx + padR, padCy + arm); break;
                case 2: r.set(padCx - arm, padCy + arm, padCx + arm, padCy + padR); break;
                default: r.set(padCx - padR, padCy - arm, padCx - arm, padCy + arm); break;
            }
            canvas.drawRoundRect(r, arm * 0.3f, arm * 0.3f, held.contains(key) ? pressedFill : fill);
            canvas.drawRoundRect(r, arm * 0.3f, arm * 0.3f, stroke);
        }
        canvas.drawRect(padCx - arm, padCy - arm, padCx + arm, padCy + arm, fill);

        for (Button b : buttons) {
            Paint bg = held.contains(b.key) ? pressedFill : fill;
            if (b.round) {
                float r = b.bounds.width() / 2f;
                canvas.drawCircle(b.bounds.centerX(), b.bounds.centerY(), r, bg);
                canvas.drawCircle(b.bounds.centerX(), b.bounds.centerY(), r, stroke);
                drawSymbol(canvas, b.shape, b.bounds.centerX(), b.bounds.centerY(), r * 0.45f);
            } else {
                float corner = b.bounds.height() / 2f;
                canvas.drawRoundRect(b.bounds, corner, corner, bg);
                canvas.drawRoundRect(b.bounds, corner, corner, stroke);
                float baseline = b.bounds.centerY() - (text.descent() + text.ascent()) / 2f;
                canvas.drawText(b.label, b.bounds.centerX(), baseline, text);
            }
        }
    }

    private void drawSymbol(Canvas canvas, Shape shape, float cx, float cy, float s) {
        switch (shape) {
            case CROSS:
                canvas.drawLine(cx - s, cy - s, cx + s, cy + s, stroke);
                canvas.drawLine(cx - s, cy + s, cx + s, cy - s, stroke);
                break;
            case CIRCLE:
                canvas.drawCircle(cx, cy, s, stroke);
                break;
            case SQUARE:
                canvas.drawRect(cx - s * 0.85f, cy - s * 0.85f, cx + s * 0.85f, cy + s * 0.85f, stroke);
                break;
            case TRIANGLE:
                path.reset();
                path.moveTo(cx, cy - s);
                path.lineTo(cx + s, cy + s * 0.75f);
                path.lineTo(cx - s, cy + s * 0.75f);
                path.close();
                canvas.drawPath(path, stroke);
                break;
            default:
                break;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        Set<Integer> now = new HashSet<>();
        int action = event.getActionMasked();
        int lifted = (action == MotionEvent.ACTION_POINTER_UP) ? event.getActionIndex() : -1;
        boolean allUp = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
        if (!allUp) {
            float slop = padR * 0.08f;
            for (int i = 0; i < event.getPointerCount(); i++) {
                if (i == lifted) continue;
                collect(event.getX(i), event.getY(i), slop, now);
            }
        }
        boolean pressedNew = false;
        for (Integer key : held) {
            if (!now.contains(key)) SDLActivity.onNativeKeyUp(key);
        }
        for (Integer key : now) {
            if (!held.contains(key)) {
                SDLActivity.onNativeKeyDown(key);
                pressedNew = true;
            }
        }
        if (!now.equals(held)) {
            held.clear();
            held.addAll(now);
            invalidate();
        }
        if (pressedNew) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        return true;
    }

    private void collect(float x, float y, float slop, Set<Integer> out) {
        float dx = x - padCx;
        float dy = y - padCy;
        float dist2 = dx * dx + dy * dy;
        float reach = padR * 1.25f;
        if (dist2 <= reach * reach) {
            if (dist2 >= (padR * 0.2f) * (padR * 0.2f)) {
                // 8-way: each axis engages within +/-67.5 degrees of it.
                double angle = Math.toDegrees(Math.atan2(dy, dx));   // 0 = right, 90 = down
                if (angle > -67.5 && angle < 67.5) out.add(RIGHT);
                if (angle > 22.5 && angle < 157.5) out.add(DOWN);
                if (angle > 112.5 || angle < -112.5) out.add(LEFT);
                if (angle > -157.5 && angle < -22.5) out.add(UP);
            }
            return;
        }
        for (Button b : buttons) {
            if (b.hit(x, y, slop)) {
                out.add(b.key);
                return;
            }
        }
    }

    /** Release everything, e.g. when the activity loses focus. */
    void releaseAll() {
        for (Integer key : held) SDLActivity.onNativeKeyUp(key);
        held.clear();
        invalidate();
    }
}
