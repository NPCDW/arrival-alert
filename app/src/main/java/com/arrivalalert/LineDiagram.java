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
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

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

    static void show(Activity activity, RouteMap map, RoutePath route) {
        RoutePath shownRoute = route != null && map.id().equals(route.mapId()) ? route : null;
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout content = Ui.column(activity);
        int padding = Ui.dp(activity, 16);
        content.setPadding(padding, Ui.dp(activity, 8), padding, Ui.dp(activity, 16));
        scroll.addView(content, Ui.MATCH, Ui.WRAP);

        RouteMapView diagram = new RouteMapView(activity, map);
        diagram.setRoute(shownRoute);
        String count = map.places().size() + " 个地点 · " + map.links().size() + " 条连接";
        content.addView(Ui.text(activity, count, 13, Ui.MUTED, false), Ui.MATCH, Ui.WRAP);
        Ui.space(content, 8);
        int height = Math.max(220, Math.min(380, (int) (activity.getResources().getDisplayMetrics().heightPixels
                / activity.getResources().getDisplayMetrics().density * .45f)));
        content.addView(diagram, Ui.MATCH, Ui.dp(activity, height));
        Ui.space(content, 10);
        content.addView(Ui.text(activity, "图例", 14, Ui.INK, true), Ui.MATCH, Ui.WRAP);
        String legend = BuiltInMaps.isBuiltIn(map)
                ? "高德地图 · 离线内置 · 保留各线路原色。描边突出所选线路，箭头表示站序方向；起点、终点与途经站在图上标注。"
                : "浅灰绿：完整线路图与分支；绿色：所选线路；箭头：线路站序方向。起点、终点与途经地点在图上标注。";
        content.addView(Ui.text(activity, legend, 13, Ui.MUTED, false));
        content.addView(Ui.text(activity, "双指缩放、单指平移，放大可看密集标签。位置仅为示意，站点进度为估算，非 GPS 定位。", 13, Ui.MUTED, false));
        Ui.space(content, 14);

        if (shownRoute == null) {
            content.addView(Ui.text(activity, "全部地点", 17, Ui.INK, true), Ui.MATCH, Ui.WRAP);
            content.addView(Ui.text(activity, "序号只用于区分同名地点，不代表行车顺序。", 13, Ui.MUTED, false));
            for (int i = 0; i < map.places().size(); i++) {
                String id = map.places().get(i).id();
                content.addView(placeLabel(activity, "第 " + (i + 1) + " 个 · " + map.placeLabel(id), ""), Ui.MATCH, Ui.WRAP);
            }
        } else {
            content.addView(Ui.text(activity, "线路站序 · " + shownRoute.placeIds().size() + " 个地点", 17, Ui.INK, true), Ui.MATCH, Ui.WRAP);
            for (int i = 0; i < shownRoute.placeIds().size(); i++) {
                String id = shownRoute.placeIds().get(i);
                boolean first = i == 0;
                boolean last = i == shownRoute.placeIds().size() - 1;
                LinearLayout row = Ui.row(activity);
                row.setMinimumHeight(Ui.dp(activity, 57));
                row.addView(new Marker(activity, first, last), Ui.dp(activity, 30), Ui.MATCH);
                String role = first ? "线路起点" : last ? "线路终点" : "";
                int via = shownRoute.viaIds().indexOf(id);
                if (via >= 0) role += (role.isEmpty() ? "" : " · ") + "途经 " + (via + 1);
                LinearLayout label = placeLabel(activity, "第 " + (i + 1) + " 站 · " + map.placeLabel(id), role);
                label.setPaddingRelative(Ui.dp(activity, 6), Ui.dp(activity, 6), 0, Ui.dp(activity, 6));
                row.addView(label, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
                content.addView(row, Ui.MATCH, Ui.WRAP);
            }
        }
        new AlertDialog.Builder(activity).setTitle(map.name() + " · 线路图图")
                .setView(scroll).setPositiveButton("关闭", null).show();
    }

    private static LinearLayout placeLabel(Activity activity, String name, String role) {
        LinearLayout label = Ui.column(activity);
        label.setPadding(0, Ui.dp(activity, 8), 0, Ui.dp(activity, 8));
        label.addView(Ui.text(activity, name, 15, Ui.INK, true), Ui.MATCH, Ui.WRAP);
        if (!role.isEmpty()) label.addView(Ui.text(activity, role, 13, Ui.MUTED, false), Ui.MATCH, Ui.WRAP);
        return label;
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
