package com.arrivalalert;

import android.app.Activity;
import android.widget.LinearLayout;

import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

final class RouteDiagramCard {
    private RouteDiagramCard() {}

    static RouteMapView add(Activity activity, LinearLayout content, RouteMap map, RoutePath route) {
        if (map == null) return null;
        Ui.space(content, 12);
        LinearLayout card = Ui.card(activity);
        card.addView(Ui.text(activity, "线路图 · " + map.name(), 18, Ui.INK, true));
        Ui.space(card, 4);
        card.addView(Ui.text(activity, "自动放大到起终点之间的区域，保留周边线路。双指缩放，拖动查看。", 13, Ui.MUTED, false));
        RouteMapView view = new RouteMapView(activity, map);
        view.setRoute(route);
        card.addView(view, Ui.MATCH, Ui.dp(activity, 360));
        content.addView(card, Ui.MATCH, Ui.WRAP);
        return view;
    }
}
