package io.github.lengsukq.opaldesk.qa.phonepreview;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;

/** Disposable emulator fixture; refuses to draw on the main display. */
public final class PatternActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getDisplay() == null || getDisplay().getDisplayId() <= 0) { finish(); return; }
        setSecure(getIntent());
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        setContentView(new View(this) {
            final Paint paint = new Paint();
            int ticker;
            @Override protected void onDraw(Canvas canvas) {
                canvas.drawColor(Color.GREEN);
                paint.setColor(Color.MAGENTA);
                canvas.drawRect(getWidth() * .5f, 0, getWidth(), getHeight(), paint);
                if (getIntent().getBooleanExtra("animate", false)) {
                    paint.setColor(Color.BLUE);
                    int x = ticker++ * 5 % getWidth();
                    canvas.drawRect(x, 0, x + 30, 45, paint);
                    postInvalidateOnAnimation();
                }
            }
        });
    }

    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); setSecure(intent); }
    private void setSecure(Intent intent) {
        if (intent.getBooleanExtra("secure", false)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
}
