package org.pebbleos.wear;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.GestureDetector;

final class PebbleView extends View {
    private final Bitmap frame = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888);
    private final Paint paint = new Paint();
    private final RectF display = new RectF();
    private boolean ambient;
    private boolean lowBit;
    void lowBit(boolean value) { lowBit=value; }
    private long frameGeneration=-1;
    private final RectF ambientTarget=new RectF();
    private Bitmap lowBitFrame;
    private int[] lowBitPixels;
    private long lowBitGeneration=-1;
    private Bitmap ambientFrame() {
        if(!lowBit)return frame;
        if(lowBitFrame==null) {lowBitFrame=Bitmap.createBitmap(260,260,Bitmap.Config.ARGB_8888);lowBitPixels=new int[260*260];}
        if(lowBitGeneration!=frameGeneration) {
            frame.getPixels(lowBitPixels,0,260,0,0,260,260);
            for(int y=0;y<260;y++)for(int x=0;x<260;x++)lowBitPixels[y*260+x]=org.pebbleos.bridge.AmbientPixels.lowBit(lowBitPixels[y*260+x],x,y);
            lowBitFrame.setPixels(lowBitPixels,0,260,0,0,260,260);lowBitGeneration=frameGeneration;
        }
        return lowBitFrame;
    }
    private final android.graphics.ColorMatrixColorFilter colorDimFilter=new android.graphics.ColorMatrixColorFilter(new float[]{
        .16f,0,0,0,0, 0,.16f,0,0,0, 0,0,.16f,0,0, 0,0,0,1,0});
    private final android.text.TextPaint statusPaint=new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
    private android.text.StaticLayout statusLayout;
    private String lastStatus;
    private int statusWidth;
    private final android.util.SparseIntArray keys = new android.util.SparseIntArray();
    private int touchPointer = -1;
    private boolean touching;
    private int touchX, touchY;
    private long ambientMinute = Long.MIN_VALUE;
    private final GestureDetector gestures;

    PebbleView(Context context) {
        super(context); setFocusable(true);
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public void onLongPress(MotionEvent event) {
                if (event.getY() < getHeight() * .15f) { releaseInput(); performLongClick(); }
            }
        });
    }

    boolean faceAmbient() { return true; }
    void newFrame() {
        frameGeneration=RuntimeBridge.INSTANCE.copyFrame(frame,frameGeneration);
        invalidate();
    }
    void ambient(boolean value) {
        ambient=value;
        if(!value) { ambientMinute=Long.MIN_VALUE;RuntimeBridge.INSTANCE.cancelAmbient(); }
        invalidate();
    }
    void refreshAmbient() {
        if(!ambient)return;
        long minute=Math.floorDiv(System.currentTimeMillis(),60000);
        if(minute!=ambientMinute) { ambientMinute=minute;RuntimeBridge.INSTANCE.captureAmbient(); }
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(Color.BLACK);
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        if (!ambient && !RuntimeBridge.INSTANCE.nativeReady()) {
            statusPaint.setColor(Color.WHITE);
            statusPaint.setTextSize(Math.min(getWidth(), getHeight()) * .055f);
            String status = RuntimeBridge.INSTANCE.status();
            int width = Math.max(1, (int)(Math.min(getWidth(), getHeight()) * .76f));
            if(statusLayout==null || !status.equals(lastStatus) || width!=statusWidth) {
                statusLayout=android.text.StaticLayout.Builder.obtain(status,0,status.length(),statusPaint,width)
                    .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build();
                lastStatus=status;statusWidth=width;
            }
            var text=statusLayout;
            canvas.save();
            canvas.translate((getWidth()-width)/2f, (getHeight()-text.getHeight())/2f);
            text.draw(canvas);
            canvas.restore();
            return;
        }
        if (ambient) {
            int shift = (int)((System.currentTimeMillis() / 60000) % 7) - 3;
            float size = Math.min(getWidth(), getHeight()) * .78f;
            ambientTarget.set((getWidth()-size)/2 + shift, (getHeight()-size)/2 + shift,
                (getWidth()+size)/2 + shift, (getHeight()+size)/2 + shift);
            // Retain the actual Pebble image. Firmware sleeps between bounded captures.
            paint.setColorFilter(lowBit ? null : colorDimFilter);
            paint.setFilterBitmap(!lowBit); canvas.drawBitmap(ambientFrame(), null, ambientTarget, paint); paint.setColorFilter(null);
            return;
        }
        float size = Math.min(getWidth(), getHeight()) * .82f;
        display.set((getWidth() - size) / 2, (getHeight() - size) / 2,
                    (getWidth() + size) / 2, (getHeight() + size) / 2);
        // The guest image is scaled fractionally on most Wear displays.
        paint.setFilterBitmap(true);
        canvas.drawBitmap(frame, null, display, paint);
        paint.setAntiAlias(true);
        control(canvas,getWidth()*.045f,getHeight()*.52f,0);
        control(canvas,getWidth()*.84f,getHeight()*.23f,1);
        control(canvas,getWidth()*.955f,getHeight()*.52f,2);
        control(canvas,getWidth()*.84f,getHeight()*.80f,3);
    }
    private void control(Canvas canvas,float x,float y,int key) {
        boolean pressed=keys.indexOfValue(key)>=0;
        float radius=getWidth()*.033f,mark=radius*.34f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(pressed ? org.pebbleos.bridge.ui.Ui.ACCENT : org.pebbleos.bridge.ui.Ui.SURFACE);
        canvas.drawCircle(x,y,radius,paint);
        paint.setColor(pressed ? org.pebbleos.bridge.ui.Ui.BG : org.pebbleos.bridge.ui.Ui.ACCENT);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1,getWidth()*.004f));paint.setStrokeCap(Paint.Cap.ROUND);
        if(key==2)canvas.drawCircle(x,y,mark,paint);
        else if(key==0) {canvas.drawLine(x+mark*.5f,y-mark,x-mark*.5f,y,paint);canvas.drawLine(x-mark*.5f,y,x+mark*.5f,y+mark,paint);}
        else {float direction=key==1 ? -1 : 1;canvas.drawLine(x-mark,y-direction*mark*.5f,x,y+direction*mark*.5f,paint);canvas.drawLine(x,y+direction*mark*.5f,x+mark,y-direction*mark*.5f,paint);}
        paint.setStyle(Paint.Style.FILL);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (ambient) return false;
        gestures.onTouchEvent(event);
        if (display.isEmpty() || !RuntimeBridge.INSTANCE.nativeReady()) return true;
        invalidate();
        int index = event.getActionIndex(), pointer = event.getPointerId(index);
        float x = event.getX(index), y = event.getY(index);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                float dx = x - display.centerX(), dy = y - display.centerY();
                boolean outside = dx * dx + dy * dy > display.width() * display.width() / 4;
                int key = -1;
                if (outside && x < getWidth() * .20f) key = 0;
                else if (outside && x > getWidth() * .70f)
                    key = y < getHeight() * .36f ? 1 : y > getHeight() * .64f ? 3 : 2;
                if (key >= 0) {
                    if (keys.indexOfValue(key) < 0) RuntimeBridge.INSTANCE.key(key, true);
                    keys.put(pointer, key);
                } else if (!outside && touchPointer < 0) { touchPointer = pointer; touching = true; touchX = touchY = -1; }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                int released = keys.get(pointer, -1);
                keys.delete(pointer);
                if (released >= 0 && keys.indexOfValue(released) < 0) RuntimeBridge.INSTANCE.key(released, false);
                if (pointer == touchPointer) {
                    RuntimeBridge.INSTANCE.touch(false, touchX, touchY); touchPointer = -1; touching = false;
                }
                if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                return true;
            case MotionEvent.ACTION_CANCEL: releaseInput(); return true;
            default: break;
        }
        int touchIndex = event.findPointerIndex(touchPointer);
        if (touching && touchIndex >= 0) {
            int nextX = Math.max(0, Math.min(259, (int)((event.getX(touchIndex) - display.left) * 260 / display.width())));
            int nextY = Math.max(0, Math.min(259, (int)((event.getY(touchIndex) - display.top) * 260 / display.height())));
            if (nextX != touchX || nextY != touchY) {
                touchX = nextX;
                touchY = nextY;
                RuntimeBridge.INSTANCE.touch(true, touchX, touchY);
            }
        }
        return true;
    }

    @Override public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setContentDescription("Pebble display. Use actions for watch buttons or options.");
        String[] labels = {"Back", "Up", "Select", "Down", "Pebble options"};
        for (int i = 0; i < labels.length; i++) info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(0x01020000 + i, labels[i]));
    }
    @Override public boolean performAccessibilityAction(int action, android.os.Bundle arguments) {
        int key = action - 0x01020000;
        if (key >= 0 && key <= 4 && !ambient) {
            if (key == 4) performLongClick();
            else { RuntimeBridge.INSTANCE.key(key, true); RuntimeBridge.INSTANCE.key(key, false); }
            return true;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    void releaseInput() {
        for (int i = 0; i < keys.size(); i++) RuntimeBridge.INSTANCE.key(keys.valueAt(i), false);
        keys.clear(); touchPointer = -1;
        if (touching) { RuntimeBridge.INSTANCE.touch(false, touchX, touchY); touching = false; }
    }
}
