// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/** A UI-thread presenter for frames produced by the guest worker. */
final class GuestSurface extends SurfaceView implements SurfaceHolder.Callback {
    private Bitmap frame;

    GuestSurface(Context context) {
        super(context);
        setContentDescription("客体程序画面");
        getHolder().addCallback(this);
    }

    void showFrame(Bitmap image) {
        frame = image;
        setVisibility(VISIBLE);
        drawFrame();
    }

    void clearFrame() {
        frame = null;
        setVisibility(GONE);
    }

    @Override public void surfaceCreated(SurfaceHolder holder) { drawFrame(); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { drawFrame(); }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { }

    private void drawFrame() {
        if (frame == null || !getHolder().getSurface().isValid()) return;
        Canvas canvas = getHolder().lockCanvas();
        if (canvas == null) return;
        try {
            canvas.drawColor(Color.BLACK);
            final float scale = Math.min((float) canvas.getWidth() / frame.getWidth(),
                (float) canvas.getHeight() / frame.getHeight());
            final float width = frame.getWidth() * scale;
            final float height = frame.getHeight() * scale;
            final float left = (canvas.getWidth() - width) / 2;
            final float top = (canvas.getHeight() - height) / 2;
            canvas.drawBitmap(frame, null, new RectF(left, top, left + width, top + height), null);
        } finally {
            getHolder().unlockCanvasAndPost(canvas);
        }
    }
}
