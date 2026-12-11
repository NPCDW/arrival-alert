package com.arrivalalert;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.arrivalalert.core.MetroLine;

final class LineDiagram {
    private LineDiagram() {}

    static void show(Activity activity, MetroLine line) {
        ScrollView scroll = new ScrollView(activity);
        LinearLayout stops = Ui.column(activity);
        int horizontalPadding = Ui.dp(activity, 16);
        stops.setPadding(horizontalPadding, Ui.dp(activity, 8), horizontalPadding, Ui.dp(activity, 12));
        scroll.addView(stops, Ui.MATCH, Ui.WRAP);
        for (int i = 0; i < line.stationCount(); i++) {
            boolean first = i == 0;
            boolean last = i == line.stationCount() - 1;
            LinearLayout row = Ui.row(activity);
            row.setMinimumHeight(Ui.dp(activity, 57));
            row.addView(new Marker(activity, first, last), Ui.dp(activity, 30), Ui.MATCH);
            LinearLayout label = Ui.column(activity);
            label.setPaddingRelative(Ui.dp(activity, 6), Ui.dp(activity, 6), 0, Ui.dp(activity, 6));
            label.addView(Ui.text(activity, RideText.indexedStation(line, i), 16, Ui.INK, true));
            if (first || last) {
                label.addView(Ui.text(activity, first ? "线路起点" : "线路终点", 13, Ui.MUTED, false));
            }
            row.addView(label, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
            stops.addView(row, Ui.MATCH, Ui.WRAP);
        }
        new AlertDialog.Builder(activity).setTitle(line.name() + " · 线路图")
                .setView(scroll).setPositiveButton("关闭", null).show();
    }

    private static final class Marker extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean first;
        private final boolean last;
        private final float radius;
        private final float stroke;

        Marker(Context context, boolean first, boolean last) {
            super(context);
            this.first = first;
            this.last = last;
            radius = Ui.dp(context, 5);
            stroke = Ui.dp(context, 2);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float x = getWidth() / 2f;
            float y = getHeight() / 2f;
            paint.setColor(Ui.ACCENT);
            paint.setStrokeWidth(stroke);
            canvas.drawLine(x, first ? y : 0, x, last ? y : getHeight(), paint);
            canvas.drawCircle(x, y, radius + stroke, paint);
            paint.setColor(first || last ? Ui.MINT : Ui.WHITE);
            canvas.drawCircle(x, y, radius, paint);
        }
    }
}
