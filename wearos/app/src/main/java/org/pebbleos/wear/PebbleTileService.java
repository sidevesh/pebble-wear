package org.pebbleos.wear;

import androidx.wear.tiles.TileService;
import androidx.wear.tiles.TileBuilders;
import androidx.wear.tiles.RequestBuilders;
import androidx.wear.protolayout.*;
import com.google.common.util.concurrent.*;
import static androidx.wear.protolayout.DimensionBuilders.*;

/** A launch surface that never starts native firmware merely to render a tile. */
public final class PebbleTileService extends TileService {
    @Override protected ListenableFuture<TileBuilders.Tile> onTileRequest(RequestBuilders.TileRequest request) {
        var open = new ActionBuilders.LaunchAction.Builder().setAndroidActivity(
            new ActionBuilders.AndroidActivity.Builder().setPackageName(getPackageName()).setClassName(MainActivity.class.getName()).build()).build();
        var root = new LayoutElementBuilders.Box.Builder().setWidth(expand()).setHeight(expand())
            .setModifiers(new ModifiersBuilders.Modifiers.Builder().setClickable(new ModifiersBuilders.Clickable.Builder()
                .setId("open-pebble").setOnClick(open).build()).setSemantics(new ModifiersBuilders.Semantics.Builder()
                .setContentDescription("Open Pebble watch").build()).build())
            .addContent(new LayoutElementBuilders.Text.Builder().setText("Open Pebble")
                .setFontStyle(new LayoutElementBuilders.FontStyle.Builder().setSize(sp(24))
                .setColor(ColorBuilders.argb(0xffffffff)).build()).build()).build();
        var timeline = new androidx.wear.protolayout.TimelineBuilders.Timeline.Builder().addTimelineEntry(
            new androidx.wear.protolayout.TimelineBuilders.TimelineEntry.Builder().setLayout(
                new LayoutElementBuilders.Layout.Builder().setRoot(root).build()).build()).build();
        return Futures.immediateFuture(new TileBuilders.Tile.Builder().setResourcesVersion("1").setTileTimeline(timeline).build());
    }
    @Override protected ListenableFuture<androidx.wear.protolayout.ResourceBuilders.Resources> onTileResourcesRequest(RequestBuilders.ResourcesRequest request) {
        return Futures.immediateFuture(new androidx.wear.protolayout.ResourceBuilders.Resources.Builder().setVersion("1").build());
    }
}
